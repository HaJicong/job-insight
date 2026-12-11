"""ADS 回流到云端 MariaDB（ji_ads）：解析分区、打包、导入影子表、核对行数、原子切换、记批次与运行日志。

子命令（bin/export_mariadb.sh 与 bin/report_and_refresh.sh 按此调用）：
  plan     列出各回流表 <= dt 的最新分区，生成 plan.tsv、行数查询 count.sql、JSON 降级导出 export.sql
  swap     DataX 已写好 <表>__stg：核对行数 → 一条 RENAME 原子切换全部表 → 写 ads_sync_batch
  package  JSON 降级：读 stg/exp/<表>/ → 打成 tar.gz（每表一个 .jsonl + manifest.json）
  load     在任何能连 MariaDB 的机器上导入 package：TRUNCATE 影子表 → 分批插入 → 核对 → 原子切换 → 写批次
  ping     测试连接（0 = 可连）
  runlog   把 logs/pipeline_run_log.tsv 去重写入 ji_ads.pipeline_run_log

连接参数只来自 --cnf 指向的 my.cnf 风格文件（[client] host/port/user/password/database），不接受命令行口令，也不打印口令。
切换语义：RENAME TABLE t TO t__old, t__stg TO t, t__old TO t__stg（全部表在一条语句里），页面不会读到半套数据；
上一版数据留在 t__stg，下次导入前清空。
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import math
import os
import re
import socket
import sys
import tarfile
import tempfile
import time
from pathlib import Path

import pymysql

from jiwh import whio
from jiwh.tools.gen_export import Table, load_tables, read_cnf

OPTIONAL_TABLES = {"ads_llm_eval", "skill_candidate"}  # 可能尚无分区（评测未跑、无候选），缺分区时跳过
LOCK_NAME = "ji_ads_load"
BATCH_ROWS = 500
IDENT = re.compile(r"^[a-z][a-z0-9_]{0,60}$")


def report(title: str, header: list[str], rows: list[list]) -> None:
    print(f"===== JI-REPORT BEGIN {title} {time.strftime('%F %T')} =====")
    print("\t".join(header))
    for r in rows:
        print("\t".join("" if v is None else str(v) for v in r))
    print(f"===== JI-REPORT END {title.split()[0]} =====")


def die(msg: str) -> None:
    print(f"[load_mariadb] 失败：{msg}", file=sys.stderr)
    raise SystemExit(1)


def connect(cnf: Path, database: str | None = "ji_ads") -> pymysql.connections.Connection:
    c = read_cnf(cnf)
    return pymysql.connect(host=c["host"] or "127.0.0.1", port=int(c["port"] or 3306), user=c["user"],
                           password=c["password"], database=(c["database"] or database), charset="utf8mb4",
                           autocommit=True, connect_timeout=10, read_timeout=600, write_timeout=600)


def default_repo() -> Path:
    return Path(os.environ.get("JI_HOME") or Path(__file__).resolve().parents[4])


def read_plan(path: Path) -> list[tuple[str, str, str, str]]:
    rows = []
    for line in path.read_text(encoding="utf-8").splitlines():
        if line.strip():
            mysql, hive, rel, part = line.split("\t")
            rows.append((mysql, hive, rel, part))
    if not rows:
        die(f"{path} 为空")
    return rows


def read_counts(path: Path) -> dict[str, int]:
    """beeline tsv2 输出：表名\t行数；跳过表头与非数字行。"""
    counts = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        parts = line.strip().split("\t")
        if len(parts) == 2 and parts[1].isdigit():
            counts[parts[0]] = int(parts[1])
    return counts


def acquire_lock(cur) -> None:
    cur.execute("SELECT GET_LOCK(%s, 0)", (LOCK_NAME,))
    if cur.fetchone()[0] != 1:
        die("另一个回流任务正在进行（GET_LOCK ji_ads_load 未拿到）")


def swap_tables(cur, names: list[str]) -> None:
    cur.execute("SHOW TABLES")
    existing = {r[0] for r in cur.fetchall()}
    for m in names:
        if m not in existing or f"{m}__stg" not in existing:
            die(f"缺少 {m} 或 {m}__stg：先执行 sql/mariadb/ji_ads_mirror.sql")
        if f"{m}__old" in existing:
            die(f"存在残留表 {m}__old，人工确认后删除再重试")
    parts = []
    for m in names:
        parts += [f"`{m}` TO `{m}__old`", f"`{m}__stg` TO `{m}`", f"`{m}__old` TO `{m}__stg`"]
    cur.execute("RENAME TABLE " + ", ".join(parts))


def write_batch(cur, batch: str, dt: str, counts: dict[str, int], mode: str) -> None:
    cur.executemany("INSERT INTO ads_sync_batch (batch_id, dt, table_name, row_count, export_mode) VALUES (%s, %s, %s, %s, %s)",
                    [(batch, dt, m, n, mode) for m, n in counts.items()])


def stg_count(cur, m: str) -> int:
    cur.execute(f"SELECT COUNT(*) FROM `{m}__stg`")
    return int(cur.fetchone()[0])


# ---------------------------------------------------------------- plan
def cmd_plan(a: argparse.Namespace) -> None:
    tables = load_tables(Path(a.repo))
    want = [t for t in a.tables.split(",") if t] if a.tables else None
    if want:
        unknown = set(want) - {t.mysql for t in tables}
        if unknown:
            die(f"不是回流表：{','.join(sorted(unknown))}")
    chosen: list[tuple[Table, str]] = []
    for t in tables:
        if want and t.mysql not in want:
            continue
        parts = [d[3:] for d in whio.list_dirs(t.path) if d.startswith("dt=") and d[3:] <= a.dt]
        if not parts:
            if t.mysql in OPTIONAL_TABLES:
                print(f"[load_mariadb] 跳过 {t.mysql}：{t.path} 下没有 <= {a.dt} 的分区", file=sys.stderr)
                continue
            die(f"{t.db}.{t.name} 在 {t.path} 下没有 <= {a.dt} 的分区")
        chosen.append((t, max(parts)))
    if not chosen:
        die("没有可回流的表")
    Path(a.out).write_text("".join(f"{t.mysql}\t{t.db}.{t.name}\t{t.path}\t{p}\n" for t, p in chosen), encoding="utf-8")
    union = "\nUNION ALL ".join(f"SELECT '{t.mysql}' AS tbl, count(1) AS n FROM {t.db}.{t.name} WHERE dt = '{p}'" for t, p in chosen)
    Path(a.count_sql).write_text(
        "-- 由 jiwh.tools.load_mariadb plan 生成。不用元数据统计，逐分区实数。\n"
        "SET hive.compute.query.using.stats=false;\n"
        f"SELECT tbl, n FROM (\n{union}\n) u;\n", encoding="utf-8")
    Path(a.export_sql).write_text(
        "-- 由 jiwh.tools.load_mariadb plan 生成：JSON 降级导出（EXPORT_MODE=json），表定义见 warehouse/ddl/70_export_json.sql。\n"
        + "".join(f"INSERT OVERWRITE TABLE jobinsight_stg.exp_{t.mysql}\nSELECT {', '.join(c for c, _, _ in t.cols)}\n"
                  f"FROM {t.db}.{t.name} WHERE dt = '{p}';\n" for t, p in chosen), encoding="utf-8")
    report(f"plan dt={a.dt}", ["mysql_table", "hive_table", "part_dt"], [[t.mysql, f"{t.db}.{t.name}", p] for t, p in chosen])


# ---------------------------------------------------------------- swap (DataX 模式)
def cmd_swap(a: argparse.Namespace) -> None:
    plan = read_plan(Path(a.plan))
    counts = read_counts(Path(a.counts))
    conn = connect(Path(a.cnf))
    rows, bad = [], []
    with conn.cursor() as cur:
        acquire_lock(cur)
        for m, hive, _, part in plan:
            if m not in counts:
                die(f"{a.counts} 中没有 {m} 的 Hive 行数")
            got = stg_count(cur, m)
            rows.append([m, part, counts[m], got, "OK" if got == counts[m] else "MISMATCH"])
            if got != counts[m]:
                bad.append(m)
        if bad:
            report(f"swap batch={a.batch} 未切换", ["mysql_table", "part_dt", "hive_rows", "stg_rows", "check"], rows)
            die(f"行数不一致，未切换：{','.join(bad)}")
        names = [m for m, *_ in plan]
        swap_tables(cur, names)
        write_batch(cur, a.batch, a.dt, {m: counts[m] for m in names}, a.mode)
    conn.close()
    report(f"swap batch={a.batch} mode={a.mode} 已切换 {len(rows)} 张表", ["mysql_table", "part_dt", "hive_rows", "stg_rows", "check"], rows)


# ---------------------------------------------------------------- package (JSON 降级)
def _clean(v):
    if isinstance(v, float) and (math.isnan(v) or math.isinf(v)):
        return None
    return v


def cmd_package(a: argparse.Namespace) -> None:
    plan = read_plan(Path(a.plan))
    counts = read_counts(Path(a.counts))
    defs = {t.mysql: t for t in load_tables(Path(a.repo))}
    manifest = {"format": 1, "batch": a.batch, "dt": a.dt, "created_at": time.strftime("%F %T"), "tables": []}
    rows_out, bad = [], []
    out = Path(a.out)
    out.parent.mkdir(parents=True, exist_ok=True)
    tmp_out = out.with_name(f".{out.name}.tmp")
    with tarfile.open(tmp_out, "w:gz") as tar:
        for m, hive, _, part in plan:
            if m not in defs:
                die(f"{m} 不在回流表定义中")
            cols = [c for c, _, _ in defs[m].cols]
            n = nan = 0
            with tempfile.TemporaryFile("w+b") as buf:
                for row in whio.read_jsonl(f"stg/exp/{m}"):
                    vals = []
                    for c in cols:
                        v = row.get(c)
                        cv = _clean(v)
                        nan += cv is None and v is not None
                        vals.append(cv)
                    buf.write((json.dumps(vals, ensure_ascii=False) + "\n").encode("utf-8"))
                    n += 1
                expect = counts.get(m)
                rows_out.append([m, part, expect, n, nan, "OK" if expect == n else "MISMATCH"])
                if expect != n:
                    bad.append(m)
                    continue
                info = tarfile.TarInfo(f"{m}.jsonl")
                info.size = buf.tell()
                info.mtime = int(time.time())
                buf.seek(0)
                tar.addfile(info, buf)
            manifest["tables"].append({"mysql": m, "hive": hive, "part_dt": part, "rows": n, "columns": cols, "file": f"{m}.jsonl"})
        if not bad:
            data = json.dumps(manifest, ensure_ascii=False, indent=1).encode("utf-8")
            info = tarfile.TarInfo("manifest.json")
            info.size = len(data)
            info.mtime = int(time.time())
            tar.addfile(info, io.BytesIO(data))
    header = ["mysql_table", "part_dt", "hive_rows", "json_rows", "nan_to_null", "check"]
    if bad:
        tmp_out.unlink(missing_ok=True)
        report(f"package batch={a.batch} 未生成", header, rows_out)
        die(f"导出行数与 Hive 不一致：{','.join(bad)}")
    os.replace(tmp_out, out)
    report(f"package batch={a.batch} file={out} size={out.stat().st_size}", header, rows_out)


# ---------------------------------------------------------------- load
def cmd_load(a: argparse.Namespace) -> None:
    with tarfile.open(a.package, "r:gz") as tar:
        try:
            manifest = json.load(tar.extractfile("manifest.json"))
        except KeyError:
            die("包里没有 manifest.json")
        if manifest.get("format") != 1:
            die(f"不认识的包格式：{manifest.get('format')}")
        conn = connect(Path(a.cnf))
        rows, counts = [], {}
        with conn.cursor() as cur:
            acquire_lock(cur)
            for t in manifest["tables"]:
                m, cols = t["mysql"], t["columns"]
                if not IDENT.match(m) or not all(IDENT.match(c) for c in cols):
                    die(f"包内表名或列名不合法：{m}")
                cur.execute(f"SHOW COLUMNS FROM `{m}__stg`")
                have = {r[0] for r in cur.fetchall()}
                missing = [c for c in cols if c not in have]
                if missing:
                    die(f"{m}__stg 缺少列 {','.join(missing)}：表结构过期，按 ji_ads_mirror.sql 头部说明重建")
                cur.execute(f"TRUNCATE TABLE `{m}__stg`")
                sql = f"INSERT INTO `{m}__stg` ({', '.join(f'`{c}`' for c in cols)}) VALUES ({', '.join(['%s'] * len(cols))})"
                f = tar.extractfile(t["file"])
                if f is None:
                    die(f"包里没有 {t['file']}")
                conn.begin()
                batch: list = []
                for line in io.TextIOWrapper(f, encoding="utf-8"):
                    if line.strip():
                        batch.append(json.loads(line))
                    if len(batch) >= BATCH_ROWS:
                        cur.executemany(sql, batch)
                        batch = []
                if batch:
                    cur.executemany(sql, batch)
                conn.commit()
                got = stg_count(cur, m)
                rows.append([m, t["part_dt"], t["rows"], got, "OK" if got == t["rows"] else "MISMATCH"])
                if got != t["rows"]:
                    report(f"load batch={manifest['batch']} 未切换", ["mysql_table", "part_dt", "pkg_rows", "stg_rows", "check"], rows)
                    die(f"{m} 导入后行数 {got} 与包内 {t['rows']} 不一致，未切换")
                counts[m] = got
            swap_tables(cur, list(counts))
            write_batch(cur, manifest["batch"], manifest["dt"], counts, "json")
        conn.close()
    report(f"load batch={manifest['batch']} dt={manifest['dt']} 已切换 {len(rows)} 张表",
           ["mysql_table", "part_dt", "pkg_rows", "stg_rows", "check"], rows)


# ---------------------------------------------------------------- ping / runlog
def cmd_ping(a: argparse.Namespace) -> None:
    c = read_cnf(Path(a.cnf))
    try:
        conn = connect(Path(a.cnf))
        with conn.cursor() as cur:
            cur.execute("SELECT VERSION(), DATABASE()")
            ver, db = cur.fetchone()
        conn.close()
    except pymysql.MySQLError as e:
        report("ping", ["host", "port", "user", "result"], [[c["host"], c["port"], c["user"], f"FAIL {e.args[0]}"]])
        raise SystemExit(1)
    report("ping", ["host", "port", "user", "database", "version", "result"], [[c["host"], c["port"], c["user"], db, ver, "OK"]])


def cmd_runlog(a: argparse.Namespace) -> None:
    host = socket.gethostname()[:64]
    rows, bad = [], 0
    for line in Path(a.file).read_text(encoding="utf-8").splitlines():
        parts = line.split("\t")
        if len(parts) != 5 or not parts[0].strip():
            bad += 1
            continue
        logged_at, dt, node, event, detail = parts
        h = hashlib.sha1(f"{host}\n{line}".encode("utf-8")).hexdigest()
        rows.append((host, logged_at, dt or None, node[:64], event[:16], detail[:1000], h))
    conn = connect(Path(a.cnf))
    inserted = 0
    with conn.cursor() as cur:
        for i in range(0, len(rows), BATCH_ROWS):
            inserted += cur.executemany(
                "INSERT IGNORE INTO pipeline_run_log (host, logged_at, dt, node, event, detail, line_hash) "
                "VALUES (%s, %s, %s, %s, %s, %s, %s)", rows[i:i + BATCH_ROWS]) or 0
    conn.close()
    report("runlog", ["host", "lines", "inserted", "already_there", "malformed"], [[host, len(rows), inserted, len(rows) - inserted, bad]])


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("plan")
    p.add_argument("--repo", type=Path, default=default_repo())
    p.add_argument("--dt", required=True)
    p.add_argument("--tables", default="")
    p.add_argument("--out", required=True)
    p.add_argument("--count-sql", required=True)
    p.add_argument("--export-sql", required=True)
    p = sub.add_parser("swap")
    p.add_argument("--plan", required=True)
    p.add_argument("--counts", required=True)
    p.add_argument("--cnf", required=True)
    p.add_argument("--mode", default="datax")
    p.add_argument("--batch", required=True)
    p.add_argument("--dt", required=True)
    p = sub.add_parser("package")
    p.add_argument("--repo", type=Path, default=default_repo())
    p.add_argument("--plan", required=True)
    p.add_argument("--counts", required=True)
    p.add_argument("--dt", required=True)
    p.add_argument("--batch", required=True)
    p.add_argument("--out", required=True)
    p = sub.add_parser("load")
    p.add_argument("--package", required=True)
    p.add_argument("--cnf", required=True)
    p = sub.add_parser("ping")
    p.add_argument("--cnf", required=True)
    p = sub.add_parser("runlog")
    p.add_argument("--file", required=True)
    p.add_argument("--cnf", required=True)
    a = ap.parse_args()
    {"plan": cmd_plan, "swap": cmd_swap, "package": cmd_package, "load": cmd_load, "ping": cmd_ping, "runlog": cmd_runlog}[a.cmd](a)


if __name__ == "__main__":
    main()
