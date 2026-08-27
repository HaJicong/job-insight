"""Build a small data-quality report after cleaning."""

from __future__ import annotations

import json
from collections import Counter
from collections.abc import Iterable
from pathlib import Path
from typing import Any


def build_report(records: list[dict[str, Any]]) -> dict[str, Any]:
    """Return aggregate stats useful for inspecting an ETL run."""
    total = len(records)
    in_scope_count = sum(1 for r in records if r.get("in_scope") == 1)
    domestic_count = sum(1 for r in records if r.get("is_domestic") == 1)

    country = Counter(r.get("country", "") for r in records)
    org_unit = Counter(r.get("org_unit", "") for r in records)
    job_family = Counter(r.get("job_family", "") for r in records)
    # City distribution over in-scope, China-domestic rows -- this is the
    # geography the AI-ready output is filtered down to, so it is the relevant
    # denominator for "by city" analysis.
    city = Counter(
        r.get("city_normalized") or "(未解析)"
        for r in records
        if r.get("in_scope") == 1 and r.get("is_china") == 1
    )
    months = Counter(
        (r.get("posted_at_date") or "")[:7] for r in records if r.get("posted_at_date")
    )

    has_title_norm = sum(1 for r in records if r.get("title_normalized"))
    has_responsibility = sum(1 for r in records if r.get("desc_responsibility"))
    has_requirement = sum(1 for r in records if r.get("desc_requirement"))
    has_exp_min = sum(1 for r in records if r.get("exp_min_years") not in ("", None))
    has_salary = sum(1 for r in records if r.get("salary_min_month") not in ("", None))
    has_education = sum(1 for r in records if r.get("education_level"))
    has_skills = sum(1 for r in records if r.get("skill_candidates"))

    # Segmentation provenance + quality: how the responsibility/requirement
    # split was produced and how often the requirement slot came out empty.
    seg_method = Counter(r.get("seg_method", "rule") for r in records)
    requirement_empty = total - has_requirement

    return {
        "total_records": total,
        "in_scope_records": in_scope_count,
        "domestic_records": domestic_count,
        "field_coverage": {
            "title_normalized_non_empty": has_title_norm,
            "desc_responsibility_non_empty": has_responsibility,
            "desc_requirement_non_empty": has_requirement,
            "exp_min_years_resolved": has_exp_min,
            "salary_resolved": has_salary,
            "education_resolved": has_education,
            "skill_candidates_non_empty": has_skills,
        },
        "segmentation": {
            "by_method": dict(seg_method),
            "requirement_empty": requirement_empty,
        },
        "top_countries": country.most_common(15),
        "top_cities": city.most_common(20),
        "top_org_units": org_unit.most_common(15),
        "top_job_families": job_family.most_common(15),
        "posted_months": sorted(months.items()),
    }


def write_report(report: dict[str, Any], path: Path) -> None:
    """Write the report as pretty-printed JSON."""
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    with Path(path).open("w", encoding="utf-8") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=2)


def report_to_text(report: dict[str, Any]) -> str:
    """Render the report as a human-readable block."""
    lines: list[str] = []
    lines.append(f"total_records       : {report['total_records']}")
    lines.append(f"in_scope_records    : {report['in_scope_records']}")
    lines.append(f"domestic_records    : {report['domestic_records']}")
    lines.append("")
    lines.append("field_coverage:")
    for key, value in report["field_coverage"].items():
        lines.append(f"  {key:<32} {value}")
    lines.append("")
    if "segmentation" in report:
        seg = report["segmentation"]
        lines.append("segmentation:")
        for method, count in sorted(seg["by_method"].items()):
            lines.append(f"  by_method.{method:<22} {count}")
        lines.append(f"  {'requirement_empty':<32} {seg['requirement_empty']}")
        lines.append("")
    lines.append("top_countries:")
    for k, v in report["top_countries"]:
        lines.append(f"  {k or '(空)':<10} {v}")
    lines.append("")
    if "top_cities" in report:
        lines.append("top_cities (in-scope, 中国境内):")
        for k, v in report["top_cities"]:
            lines.append(f"  {k or '(空)':<10} {v}")
        lines.append("")
    lines.append("top_org_units:")
    for k, v in report["top_org_units"]:
        lines.append(f"  {k or '(空)':<10} {v}")
    lines.append("")
    lines.append("top_job_families:")
    for k, v in report["top_job_families"]:
        lines.append(f"  {k or '(空)':<10} {v}")
    lines.append("")
    lines.append("posted_months:")
    for k, v in report["posted_months"]:
        lines.append(f"  {k:<8} {v}")
    return "\n".join(lines)


def iter_in_scope(records: Iterable[dict[str, Any]]) -> list[dict[str, Any]]:
    """Filter to in-scope rows only."""
    return [r for r in records if r.get("in_scope") == 1]
