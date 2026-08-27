"""Read jobclaw exports and SQLite databases."""

from __future__ import annotations

import csv
import json
import sqlite3
from collections.abc import Iterable
from pathlib import Path
from typing import Any

JOBCLAW_EXPORT_FIELDS = (
    "source",
    "source_job_id",
    "job_url",
    "title",
    "company_name",
    "city",
    "district",
    "location_text",
    "company_url",
    "company_size",
    "industry_name",
    "salary_text",
    "experience_text",
    "education_text",
    "description_text",
    "posted_at_raw",
    "posted_at_date",
    "tags",
    "skill_tags",
    "welfare_tags",
    "is_active",
    "crawled_at",
    "content_hash",
)

OPTIONAL_SQLITE_FIELDS = (
    "sample_id",
    "source_dataset",
    "sample_category",
    "is_tech_related_seed",
    "is_ai_related_seed",
    "is_llm_related_seed",
    "is_fresh_graduate_friendly_seed",
    "id",
    "run_id",
    "responsibility_text",
    "requirement_text",
    "is_latest",
)


def _connect_readonly(path: Path) -> sqlite3.Connection:
    uri = f"file:{Path(path).as_posix()}?mode=ro"
    return sqlite3.connect(uri, uri=True)


def _table_columns(conn: sqlite3.Connection, table: str) -> set[str]:
    return {row[1] for row in conn.execute(f"PRAGMA table_info({table})").fetchall()}


def _available_fields(conn: sqlite3.Connection) -> list[str]:
    available = _table_columns(conn, "job_records")
    wanted = (*OPTIONAL_SQLITE_FIELDS, *JOBCLAW_EXPORT_FIELDS)
    fields: list[str] = []
    seen: set[str] = set()
    for field in wanted:
        if field in available and field not in seen:
            fields.append(field)
            seen.add(field)
    if not fields:
        raise ValueError("job_records table has no readable job fields")
    return fields


def read_export_json(path: Path) -> list[dict[str, Any]]:
    """Read a jobclaw `--export` JSON file."""
    with Path(path).open("r", encoding="utf-8") as handle:
        data = json.load(handle)
    if not isinstance(data, list):
        raise ValueError(f"Expected a list of records in {path}, got {type(data).__name__}")
    return [dict(item) for item in data]


def read_export_jsonl(path: Path) -> list[dict[str, Any]]:
    """Read newline-delimited JSON records."""
    records: list[dict[str, Any]] = []
    with Path(path).open("r", encoding="utf-8") as handle:
        for line_no, line in enumerate(handle, 1):
            text = line.strip()
            if not text:
                continue
            item = json.loads(text)
            if not isinstance(item, dict):
                raise ValueError(
                    f"Expected object on line {line_no} in {path}, got {type(item).__name__}"
                )
            records.append(dict(item))
    return records


def read_export_csv(path: Path) -> list[dict[str, Any]]:
    """Read CSV records exported by jobclaw or sample builders."""
    with Path(path).open("r", encoding="utf-8-sig", newline="") as handle:
        return [dict(row) for row in csv.DictReader(handle)]


def read_export_file(path: Path) -> list[dict[str, Any]]:
    """Read JSON array, JSONL, or CSV exports based on file suffix."""
    suffix = Path(path).suffix.lower()
    if suffix == ".json":
        return read_export_json(path)
    if suffix == ".jsonl":
        return read_export_jsonl(path)
    if suffix == ".csv":
        return read_export_csv(path)
    raise ValueError(f"Unsupported input suffix: {Path(path).suffix}")


def read_sqlite(
    path: Path,
    *,
    source: str | None = None,
    latest_only: bool = True,
) -> list[dict[str, Any]]:
    """Read job_records straight from a jobclaw SQLite file."""
    conn = _connect_readonly(path)
    conn.row_factory = sqlite3.Row
    fields = _available_fields(conn)
    available = set(fields)
    where = []
    params: list[Any] = []
    if source and "source" in available:
        where.append("source = ?")
        params.append(source)
    if latest_only and "is_latest" in available:
        where.append(
            "(is_latest = 1 OR is_latest = '1' OR LOWER(CAST(is_latest AS TEXT)) = 'true')"
        )
    where_sql = ("WHERE " + " AND ".join(where)) if where else ""
    field_sql = ", ".join(f'"{field}"' for field in fields)
    rows = conn.execute(
        f"SELECT {field_sql} FROM job_records {where_sql}",
        params,
    ).fetchall()
    conn.close()
    return [dict(row) for row in rows]


def write_json(records: Iterable[dict[str, Any]], path: Path) -> int:
    """Write cleaned records as a UTF-8 JSON array."""
    items = list(records)
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    with Path(path).open("w", encoding="utf-8") as handle:
        json.dump(items, handle, ensure_ascii=False, indent=2)
    return len(items)
