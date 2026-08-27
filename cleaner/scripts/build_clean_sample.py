"""Build a small clean-schema sample from the mixed raw SQLite database."""

from __future__ import annotations

import argparse
import json
import sqlite3
import sys
from collections import Counter
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src"
if str(SRC) not in sys.path:
    sys.path.insert(0, str(SRC))

from jobclean.exporters import build_clean_schema, write_clean_schema  # noqa: E402
from jobclean.pipeline import clean_records  # noqa: E402

OUT_DIR = ROOT / "output"
CSV_PATH = OUT_DIR / "clean_jobs_sample.csv"
JSONL_PATH = OUT_DIR / "clean_jobs_sample.jsonl"
PROFILE_PATH = OUT_DIR / "clean_jobs_sample_profile.json"

PER_CATEGORY = 25
TENCENT_PER_CATEGORY = 8


def open_readonly(path: Path) -> sqlite3.Connection:
    conn = sqlite3.connect(f"file:{path.as_posix()}?mode=ro", uri=True)
    conn.row_factory = sqlite3.Row
    return conn


def fetch_rows(conn: sqlite3.Connection) -> list[dict[str, Any]]:
    categories = [
        row["sample_category"]
        for row in conn.execute(
            "SELECT sample_category FROM category_counts ORDER BY sample_category"
        ).fetchall()
    ]
    rows: list[dict[str, Any]] = []
    for category in categories:
        tencent_rows = conn.execute(
            """
            SELECT * FROM job_records
            WHERE sample_category = ? AND source = 'tencent'
            ORDER BY sample_id
            LIMIT ?
            """,
            (category, TENCENT_PER_CATEGORY),
        ).fetchall()
        rows.extend(dict(row) for row in tencent_rows)
        remaining = PER_CATEGORY - len(tencent_rows)
        if remaining <= 0:
            continue
        zhilian_rows = conn.execute(
            """
            SELECT * FROM job_records
            WHERE sample_category = ? AND source = 'zhilian'
            ORDER BY sample_id
            LIMIT ?
            """,
            (category, remaining),
        ).fetchall()
        rows.extend(dict(row) for row in zhilian_rows)
    return rows


def write_profile(
    records: list[dict[str, Any]], raw_rows: list[dict[str, Any]], db_path: Path
) -> None:
    profile = {
        "input_db": str(db_path),
        "output_csv": str(CSV_PATH),
        "output_jsonl": str(JSONL_PATH),
        "row_count": len(records),
        "selected_source_counts": Counter(row["source"] for row in raw_rows),
        "selected_sample_category_counts": Counter(row["sample_category"] for row in raw_rows),
        "clean_job_category_counts": Counter(row["job_category"] for row in records),
        "clean_source_counts": Counter(row["source"] for row in records),
        "flag_counts": {
            "is_tech_related": sum(row["is_tech_related"] for row in records),
            "is_ai_related": sum(row["is_ai_related"] for row in records),
            "is_llm_related": sum(row["is_llm_related"] for row in records),
            "is_fresh_graduate_friendly": sum(
                row["is_fresh_graduate_friendly"] for row in records
            ),
        },
    }
    PROFILE_PATH.parent.mkdir(parents=True, exist_ok=True)
    with PROFILE_PATH.open("w", encoding="utf-8") as handle:
        json.dump(profile, handle, ensure_ascii=False, indent=2)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--db",
        type=Path,
        required=True,
        help="Path to the mixed raw SQLite database (job_records table).",
    )
    args = parser.parse_args()
    db_path = args.db

    conn = open_readonly(db_path)
    try:
        raw_rows = fetch_rows(conn)
    finally:
        conn.close()
    enriched = clean_records(raw_rows)
    records = build_clean_schema(enriched)
    write_clean_schema(records, CSV_PATH)
    write_clean_schema(records, JSONL_PATH)
    write_profile(records, raw_rows, db_path)
    print(f"wrote {len(records)} records")
    print(CSV_PATH)
    print(JSONL_PATH)
    print(PROFILE_PATH)


if __name__ == "__main__":
    main()
