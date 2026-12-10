"""反向回流：云端人工校验与审批结果 → 数仓交换目录（之后由 Hive 载入 ODS 当批分区，再进 DIM / DWD）。

两种来源：
  --cnf <review.cnf>   经 SSH 隧道直连云端业务库（只读账号），按 sql/mariadb/review_pull_contract.sql 的契约查询
  --from-dir <目录>     S7「导出校验结果」降级包：review_record.jsonl / gov_alias.jsonl / gov_skill.jsonl（缺哪个就写空文件）

输出（整体覆盖）：stg/pull/review_record/part-00000.jsonl、stg/pull/gov_alias/part-00000.jsonl、stg/pull/gov_skill/part-00000.jsonl，
字段名与 jobinsight_ods.ods_review_record / ods_gov_alias / ods_gov_skill 的列一致（不含 dt）。
表很小（千行级），所以用 pymysql 而不是 DataX。

用法：python -m jiwh.tools.pull_review --dt 2026-12-14 --cnf ~/.jobinsight/review.cnf
"""

from __future__ import annotations

import argparse
import datetime as _dt
import decimal
import json
from pathlib import Path

import pymysql

from jiwh.tools.gen_export import read_cnf
from jiwh.tools.load_mariadb import report
from jiwh.whio import write_jsonl

# 交换文件名 → (ODS 列, 整数列, 云端查询)
PULLS = {
    "review_record": (
        ["review_id", "round_id", "job_id", "skill_id", "verdict", "corrected_skill_id", "level", "evidence", "reviewer", "reviewed_at"],
        {"review_id"},
        "SELECT id AS review_id, round_id, job_id, skill_id, verdict, corrected_skill_id, level, evidence, reviewer, reviewed_at "
        "FROM llm_review_record ORDER BY id",
    ),
    "gov_alias": (
        ["change_id", "norm_key", "skill_id", "action", "reason", "approved_by", "approved_at"],
        {"change_id"},
        "SELECT id AS change_id, norm_key, skill_id, action, reason, approved_by, approved_at "
        "FROM skill_alias_pending WHERE status = 'approved' ORDER BY id",
    ),
    "gov_skill": (
        ["skill_id", "skill_name", "skill_type", "category_l1", "category_l2", "emerging_group", "learn_cost", "approved_by", "approved_at"],
        {"learn_cost"},
        "SELECT skill_id, skill_name, skill_type, category_l1, category_l2, emerging_group, learn_cost, approved_by, approved_at "
        "FROM skill_candidate_online WHERE status = 'approved' ORDER BY id",
    ),
}
# 每张表不可为空的列：缺了这行无法入 DIM，跳过并计数
REQUIRED = {"review_record": ("review_id", "job_id", "verdict"), "gov_alias": ("change_id", "norm_key", "action"),
            "gov_skill": ("skill_id", "skill_name")}


def normalize(name: str, raw: dict) -> dict | None:
    cols, ints, _ = PULLS[name]
    row = {}
    for c in cols:
        v = raw.get(c)
        if isinstance(v, (_dt.datetime, _dt.date)):
            v = v.strftime("%Y-%m-%d %H:%M:%S") if isinstance(v, _dt.datetime) else v.isoformat()
        elif isinstance(v, decimal.Decimal):
            v = int(v) if c in ints else float(v)
        elif isinstance(v, str) and c in ints:
            v = int(v) if v.strip() else None
        elif v is not None and not isinstance(v, (str, int, float)):
            v = str(v)
        if v is not None and c not in ints and not isinstance(v, str):
            v = str(v)
        row[c] = v
    if any(row[c] in (None, "") for c in REQUIRED[name]):
        return None
    return row


def from_db(cnf: Path) -> dict[str, list[dict]]:
    c = read_cnf(cnf)
    conn = pymysql.connect(host=c["host"] or "127.0.0.1", port=int(c["port"] or 3306), user=c["user"], password=c["password"],
                           database=c["database"] or None, charset="utf8mb4", connect_timeout=10,
                           cursorclass=pymysql.cursors.DictCursor)
    out = {}
    with conn.cursor() as cur:
        for name, (_, _, sql) in PULLS.items():
            cur.execute(sql)
            out[name] = list(cur.fetchall())
    conn.close()
    return out


def from_dir(d: Path) -> tuple[dict[str, list[dict]], list[str]]:
    out, missing = {}, []
    for name in PULLS:
        f = d / f"{name}.jsonl"
        if not f.is_file():
            missing.append(f.name)
            out[name] = []
            continue
        with f.open(encoding="utf-8") as fh:
            out[name] = [json.loads(line) for line in fh if line.strip()]
    return out, missing


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--dt", required=True)
    src = ap.add_mutually_exclusive_group(required=True)
    src.add_argument("--cnf", type=Path)
    src.add_argument("--from-dir", type=Path)
    a = ap.parse_args()
    missing: list[str] = []
    if a.cnf:
        data, mode = from_db(a.cnf), "db"
    else:
        if not a.from_dir.is_dir():
            raise SystemExit(f"目录不存在：{a.from_dir}")
        data, missing = from_dir(a.from_dir)
        mode = "dir"
    rows = []
    for name in PULLS:
        good = [r for r in (normalize(name, raw) for raw in data[name]) if r is not None]
        n = write_jsonl(f"stg/pull/{name}/part-00000.jsonl", good)
        rows.append([name, len(data[name]), n, len(data[name]) - n, "缺文件，写空" if f"{name}.jsonl" in missing else ""])
    report(f"pull_review dt={a.dt} mode={mode}", ["exchange", "source_rows", "written", "skipped_incomplete", "note"], rows)


if __name__ == "__main__":
    main()
