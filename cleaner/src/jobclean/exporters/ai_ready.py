"""Project enriched records into a compact, AI-ready JSON schema.

The ETL produces ~30 verbose columns; downstream consumers (skill extraction,
job-person matching, graph construction) want a small, stable, self-describing
record. This module is that projection — one record per in-scope job, each
typically well under 1 KB, carrying a stable ``job_id`` + ``content_hash`` for
traceability back to the source crawl.

Fields that some sources lack (salary/education are 100% present on zhilian but
empty on tencent) are emitted as ``null`` rather than omitted, so the schema is
uniform across sources.
"""

from __future__ import annotations

from collections.abc import Iterable
from typing import Any


def _int_or_none(value: Any) -> int | None:
    """Coerce the pipeline's "" / int sentinel into a JSON int-or-null."""
    if value is None or value == "":
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def _str_or_none(value: Any) -> str | None:
    text = str(value).strip() if value is not None else ""
    return text or None


def _range(lo: Any, hi: Any) -> list[int | None] | None:
    """Return ``[lo, hi]`` (either side nullable), or ``None`` if both empty."""
    low, high = _int_or_none(lo), _int_or_none(hi)
    if low is None and high is None:
        return None
    return [low, high]


def to_ai_ready(record: dict[str, Any]) -> dict[str, Any]:
    """Project one enriched record into the AI-ready schema."""
    source = str(record.get("source", "")).strip().lower()
    source_id = str(record.get("source_job_id", "")).strip()
    job_id = f"{source}:{source_id}" if source and source_id else (source_id or "")

    posted = str(record.get("posted_at_date", "") or "")
    posted_month = posted[:7] if posted else None

    return {
        "job_id": job_id,
        "source": source or None,
        "content_hash": _str_or_none(record.get("content_hash")),
        "title": _str_or_none(record.get("title_normalized") or record.get("title")),
        "company": _str_or_none(record.get("company_name")),
        "city": _str_or_none(record.get("city_normalized")),
        "district": _str_or_none(record.get("district")),
        "province": _str_or_none(record.get("province")),
        "industry": _str_or_none(record.get("industry_name")),
        "company_size": _str_or_none(record.get("company_size")),
        "experience_years": _range(
            record.get("exp_min_years"), record.get("exp_max_years")
        ),
        "education": _str_or_none(record.get("education_level")),
        "salary_month": _range(
            record.get("salary_min_month"), record.get("salary_max_month")
        ),
        "posted_month": posted_month,
        "responsibility": _str_or_none(record.get("desc_responsibility")),
        "requirement": _str_or_none(record.get("desc_requirement")),
        "skill_candidates": list(record.get("skill_candidates", []) or []),
        "_seg_method": record.get("seg_method", "rule"),
        "_seg_confidence": record.get("seg_confidence", 0.0),
    }


def build_ai_ready(
    records: Iterable[dict[str, Any]],
    *,
    in_scope_only: bool = True,
    china_only: bool = True,
) -> list[dict[str, Any]]:
    """Project a stream of enriched records into the AI-ready schema.

    By default only mainland-China, in-scope rows survive, so the AI-ready file
    holds exactly the analyzable subset the competition targets:

    * ``in_scope_only`` drops out-of-scope rows (``in_scope != 1``).
    * ``china_only`` drops overseas rows (``is_china != 1``) — without this the
      file would leak ~200 Singapore/US/Japan postings that are in-scope by
      theme but outside the China-only requirement.

    Both default to ``True``; pass ``False`` to keep the broader set (e.g. for
    debugging or a global analysis).
    """
    out: list[dict[str, Any]] = []
    for rec in records:
        if in_scope_only and rec.get("in_scope") != 1:
            continue
        if china_only and rec.get("is_china") != 1:
            continue
        out.append(to_ai_ready(rec))
    return out
