"""Tests for jobclaw export/SQLite readers."""

from __future__ import annotations

import csv
import json
import sqlite3

from jobclean.io import (
    JOBCLAW_EXPORT_FIELDS,
    read_export_csv,
    read_export_file,
    read_export_json,
    read_export_jsonl,
    read_sqlite,
)

# The 6 columns jobclaw added in its 23-column contract upgrade.
_NEW_COLUMNS = (
    "district",
    "company_url",
    "company_size",
    "industry_name",
    "skill_tags",
    "welfare_tags",
)


def test_export_fields_cover_23_columns():
    assert len(JOBCLAW_EXPORT_FIELDS) == 23
    for col in _NEW_COLUMNS:
        assert col in JOBCLAW_EXPORT_FIELDS


def _make_db(path):
    conn = sqlite3.connect(str(path))
    cols = ", ".join(f"{c} TEXT" for c in JOBCLAW_EXPORT_FIELDS)
    conn.execute(f"CREATE TABLE job_records (id INTEGER PRIMARY KEY, {cols}, is_latest INTEGER)")
    row = {c: f"v_{c}" for c in JOBCLAW_EXPORT_FIELDS}
    row.update(
        source="zhilian",
        district="静安",
        skill_tags="Python;SQL",
        company_size="10000人以上",
        industry_name="医药制造",
    )
    placeholders = ", ".join("?" for _ in JOBCLAW_EXPORT_FIELDS)
    conn.execute(
        f"INSERT INTO job_records ({', '.join(JOBCLAW_EXPORT_FIELDS)}, is_latest) "
        f"VALUES ({placeholders}, 1)",
        [row[c] for c in JOBCLAW_EXPORT_FIELDS],
    )
    conn.commit()
    conn.close()


def test_read_sqlite_pulls_new_columns(tmp_path):
    db = tmp_path / "jobs.sqlite3"
    _make_db(db)
    rows = read_sqlite(db)
    assert len(rows) == 1
    rec = rows[0]
    assert rec["district"] == "静安"
    assert rec["skill_tags"] == "Python;SQL"
    assert rec["company_size"] == "10000人以上"
    assert rec["industry_name"] == "医药制造"


def test_read_sqlite_source_filter(tmp_path):
    db = tmp_path / "jobs.sqlite3"
    _make_db(db)
    assert read_sqlite(db, source="zhilian")
    assert read_sqlite(db, source="tencent") == []


def test_read_sqlite_preserves_mixed_sample_fields(tmp_path):
    db = tmp_path / "mixed.sqlite3"
    conn = sqlite3.connect(str(db))
    cols = ", ".join(f"{c} TEXT" for c in JOBCLAW_EXPORT_FIELDS)
    extra_cols = """
        sample_id INTEGER PRIMARY KEY,
        source_dataset TEXT,
        sample_category TEXT,
        is_tech_related_seed INTEGER,
        is_ai_related_seed INTEGER,
        is_llm_related_seed INTEGER,
        is_fresh_graduate_friendly_seed INTEGER,
        responsibility_text TEXT,
        requirement_text TEXT,
        is_latest TEXT
    """
    conn.execute(f"CREATE TABLE job_records ({extra_cols}, {cols})")
    row = {c: f"v_{c}" for c in JOBCLAW_EXPORT_FIELDS}
    row.update(source="zhilian", source_job_id="z1", title="大模型算法工程师")
    fields = [
        "sample_id",
        "source_dataset",
        "sample_category",
        "is_tech_related_seed",
        "is_ai_related_seed",
        "is_llm_related_seed",
        "is_fresh_graduate_friendly_seed",
        "responsibility_text",
        "requirement_text",
        "is_latest",
        *JOBCLAW_EXPORT_FIELDS,
    ]
    values = [
        1,
        "zhilian-full",
        "llm_aigc",
        1,
        1,
        1,
        0,
        "负责大模型应用",
        "熟悉 Python",
        "1",
        *[row[c] for c in JOBCLAW_EXPORT_FIELDS],
    ]
    placeholders = ", ".join("?" for _ in fields)
    conn.execute(
        f"INSERT INTO job_records ({', '.join(fields)}) VALUES ({placeholders})",
        values,
    )
    conn.commit()
    conn.close()

    rows = read_sqlite(db)
    assert len(rows) == 1
    rec = rows[0]
    assert rec["sample_id"] == 1
    assert rec["source_dataset"] == "zhilian-full"
    assert rec["sample_category"] == "llm_aigc"
    assert rec["is_llm_related_seed"] == 1
    assert rec["responsibility_text"] == "负责大模型应用"
    assert rec["requirement_text"] == "熟悉 Python"


def test_read_export_json_roundtrip(tmp_path):
    path = tmp_path / "export.json"
    data = [{"source": "tencent", "title": "x", "skill_tags": "Java"}]
    path.write_text(json.dumps(data), encoding="utf-8")
    rows = read_export_json(path)
    assert rows == data
    assert read_export_file(path) == data


def test_read_export_jsonl_roundtrip(tmp_path):
    path = tmp_path / "export.jsonl"
    data = [{"source": "tencent", "title": "x"}, {"source": "zhilian", "title": "y"}]
    path.write_text(
        "\n".join(json.dumps(row, ensure_ascii=False) for row in data),
        encoding="utf-8",
    )
    assert read_export_jsonl(path) == data
    assert read_export_file(path) == data


def test_read_export_csv_roundtrip(tmp_path):
    path = tmp_path / "export.csv"
    rows = [{"source": "tencent", "title": "x"}, {"source": "zhilian", "title": "y"}]
    with path.open("w", encoding="utf-8", newline="") as handle:
        writer = csv.DictWriter(handle, fieldnames=["source", "title"])
        writer.writeheader()
        writer.writerows(rows)
    assert read_export_csv(path) == rows
    assert read_export_file(path) == rows
