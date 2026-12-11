"""一次性入源库：jobclaw SQLite（job_records 表）→ master 本机 MariaDB job_raw_db.job_raw。

复用旧仓库 jobclean.io.read_sqlite（默认只取 is_latest = 1 的版本），只保留 RAW 25 字段，值一律转字符串（NULL 保持 NULL）。
先执行 sql/mariadb/job_raw_db.sql 确保库表存在，再在一个事务里「清空 + 分批插入」做全量刷新（失败回滚，表保持原样）。
数据只有岗位信息，不含求职者个人信息。

用法：python -m jiwh.tools.sqlite_to_mariadb --sqlite jobs_20000.sqlite --cnf ~/.jobinsight/job_raw_db.cnf [--batch 名称] [--all-versions]
"""

from __future__ import annotations

import argparse
import os
import time
from pathlib import Path

import pymysql
from jobclean.io import JOBCLAW_EXPORT_FIELDS, read_sqlite

from jiwh.tools.gen_export import read_cnf
from jiwh.tools.load_mariadb import report

RAW_FIELDS = (*JOBCLAW_EXPORT_FIELDS[:14], "responsibility_text", "requirement_text", *JOBCLAW_EXPORT_FIELDS[14:])
DB = "job_raw_db"
BATCH_ROWS = 500


def default_repo() -> Path:
    return Path(os.environ.get("JI_HOME") or Path(__file__).resolve().parents[4])


def ddl_statements(path: Path) -> list[str]:
    text = "\n".join(line for line in path.read_text(encoding="utf-8").splitlines() if not line.lstrip().startswith("--"))
    return [s.strip() for s in text.split(";") if s.strip()]


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--sqlite", type=Path, required=True)
    ap.add_argument("--cnf", type=Path, required=True)
    ap.add_argument("--batch", default="")
    ap.add_argument("--all-versions", action="store_true", help="不按 is_latest 过滤")
    ap.add_argument("--repo", type=Path, default=default_repo())
    a = ap.parse_args()
    assert len(RAW_FIELDS) == 25 and len(set(RAW_FIELDS)) == 25
    if not a.sqlite.is_file():
        raise SystemExit(f"找不到 SQLite 文件 {a.sqlite}")
    batch = a.batch or f"{a.sqlite.name}@{time.strftime('%Y%m%d%H%M%S')}"
    if len(batch) > 80:
        raise SystemExit("--batch 不能超过 80 个字符")
    records = read_sqlite(a.sqlite, latest_only=not a.all_versions)
    rows = [tuple(None if r.get(f) is None else str(r.get(f)) for f in RAW_FIELDS) + (batch,) for r in records]

    c = read_cnf(a.cnf)
    conn = pymysql.connect(host=c["host"] or "127.0.0.1", port=int(c["port"] or 3306), user=c["user"], password=c["password"],
                           charset="utf8mb4", autocommit=True, connect_timeout=10)
    with conn.cursor() as cur:
        cur.execute("SHOW DATABASES LIKE %s", (DB,))
        db_exists = cur.fetchone() is not None
        for stmt in ddl_statements(a.repo / "sql/mariadb/job_raw_db.sql"):
            if db_exists and stmt.upper().startswith("CREATE DATABASE"):
                continue  # 库已存在：业务账号不一定有建库权限
            cur.execute(stmt)
        cols = ", ".join(f"`{f}`" for f in (*RAW_FIELDS, "ingest_batch"))
        sql = f"INSERT INTO job_raw ({cols}) VALUES ({', '.join(['%s'] * (len(RAW_FIELDS) + 1))})"
        conn.begin()
        try:
            cur.execute("DELETE FROM job_raw")
            for i in range(0, len(rows), BATCH_ROWS):
                cur.executemany(sql, rows[i:i + BATCH_ROWS])
            conn.commit()
        except Exception:
            conn.rollback()
            raise
        cur.execute("SELECT source, COUNT(*), MIN(posted_at_date), MAX(posted_at_date) FROM job_raw GROUP BY source ORDER BY source")
        by_source = [list(r) for r in cur.fetchall()]
        cur.execute("SELECT COUNT(*) FROM job_raw")
        total = cur.fetchone()[0]
    conn.close()
    if total != len(rows):
        raise SystemExit(f"写入后行数 {total} 与读取的 {len(rows)} 不一致")
    report(f"sqlite_to_mariadb batch={batch} sqlite_rows={len(rows)} db_rows={total}",
           ["source", "rows", "posted_min", "posted_max"], by_source)


if __name__ == "__main__":
    main()
