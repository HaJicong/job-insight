"""Compose all cleaners into a single ETL step."""

from __future__ import annotations

from collections.abc import Iterable
from typing import Any

from jobclean.cleaners.city import resolve_city
from jobclean.cleaners.description import split_description
from jobclean.cleaners.education import parse_education
from jobclean.cleaners.experience import parse_experience
from jobclean.cleaners.salary import parse_salary
from jobclean.cleaners.scope import in_scope
from jobclean.cleaners.skills import extract_skills
from jobclean.cleaners.tags import parse_tags
from jobclean.cleaners.title import normalize_title

# Source-neutral fields carried through from jobclaw's 23-column contract.
# We do not transform these (yet); we just guarantee they survive into the
# enriched record so downstream consumers and the AI-ready exporter can use
# them. Missing keys default to "" so older 17-column exports still load.
_PASSTHROUGH_FIELDS = (
    "sample_id",
    "source_dataset",
    "sample_category",
    "is_tech_related_seed",
    "is_ai_related_seed",
    "is_llm_related_seed",
    "is_fresh_graduate_friendly_seed",
    "id",
    "run_id",
    "district",
    "company_url",
    "company_size",
    "industry_name",
    "responsibility_text",
    "requirement_text",
    "skill_tags",
    "welfare_tags",
)


def _as_text(value: Any) -> str:
    """Coerce a tag-ish value (str | list | tuple | None) to a stable string."""
    if value is None:
        return ""
    if isinstance(value, list | tuple):
        return ";".join(str(v).strip() for v in value if str(v).strip())
    return str(value).strip()


def _description_input(raw: dict[str, Any]) -> str:
    description = _as_text(raw.get("description_text"))
    if description:
        return description

    parts: list[str] = []
    responsibility = _as_text(raw.get("responsibility_text"))
    requirement = _as_text(raw.get("requirement_text"))
    if responsibility:
        parts.append(f"岗位职责\n{responsibility}")
    if requirement:
        parts.append(f"任职要求\n{requirement}")
    return "\n\n".join(parts)


def clean_record(raw: dict[str, Any], *, llm_client: Any = None) -> dict[str, Any]:
    """Clean a single jobclaw record and return an enriched dict.

    ``llm_client`` is forwarded to the description splitter: when ``None``
    (the default) segmentation is pure-rule and never touches the network;
    when provided, low-quality splits fall back to the LLM with a grounding
    check (see :func:`jobclean.cleaners.description.split_description`).
    """
    source = str(raw.get("source", "")).strip().lower()

    title_norm = normalize_title(raw.get("title", ""))
    geo = resolve_city(raw.get("city", ""))
    exp_min, exp_max = parse_experience(raw.get("experience_text", ""))
    sal_min, sal_max = parse_salary(raw.get("salary_text", ""))
    education = parse_education(raw.get("education_text", ""))
    tag_parts = parse_tags(raw.get("tags", ""), source=source)
    desc_parts = split_description(_description_input(raw), llm_client=llm_client)
    scope_flag = in_scope(
        job_family=tag_parts["job_family"],
        title=title_norm,
        description=desc_parts["cleaned"],
        source=source,
    )
    skills = extract_skills(
        requirement=desc_parts["requirement"],
        skill_tags=_as_text(raw.get("skill_tags")),
    )

    # Prefer jobclaw's own district column; fall back to one parsed out of the
    # city string ("深圳·南山区") when the dedicated column is empty.
    district = _as_text(raw.get("district")) or str(geo["district"])

    cleaned = dict(raw)
    # Guarantee the 23-column passthrough fields exist even on old exports.
    for key in _PASSTHROUGH_FIELDS:
        cleaned[key] = _as_text(raw.get(key))

    cleaned.update(
        {
            "title_normalized": title_norm,
            # New geography: concrete city + province, plus filtering flags.
            "city_normalized": geo["city"],
            "district": district,
            "province": geo["province"],
            "country": geo["country"],
            "is_china": geo["is_china"],
            "is_domestic": geo["is_china"],  # kept for backward compatibility
            "exp_min_years": exp_min if exp_min is not None else "",
            "exp_max_years": exp_max if exp_max is not None else "",
            "salary_min_month": sal_min if sal_min is not None else "",
            "salary_max_month": sal_max if sal_max is not None else "",
            "education_level": education,
            "org_unit": tag_parts["org_unit"],
            "job_family": tag_parts["job_family"],
            "product": tag_parts["product"],
            "desc_cleaned": desc_parts["cleaned"],
            "desc_responsibility": desc_parts["responsibility"],
            "desc_requirement": desc_parts["requirement"],
            "desc_extra": desc_parts["extra"],
            "seg_method": desc_parts.get("_seg_method", "rule"),
            "seg_confidence": desc_parts.get("_seg_confidence", 0.0),
            "skill_candidates": [s["skill"] for s in skills],
            "skill_sources": skills,
            "in_scope": scope_flag,
        }
    )
    return cleaned


def clean_records(
    records: Iterable[dict[str, Any]], *, llm_client: Any = None
) -> list[dict[str, Any]]:
    """Clean an iterable of records, preserving input order."""
    return [clean_record(item, llm_client=llm_client) for item in records]
