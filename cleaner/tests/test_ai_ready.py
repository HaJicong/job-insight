"""Tests for the AI-ready projection exporter."""

from __future__ import annotations

from jobclean.exporters import build_ai_ready, to_ai_ready


def _enriched(**overrides):
    base = {
        "source": "zhilian",
        "source_job_id": "40998402404",
        "content_hash": "abc123",
        "title": "数据科学家",
        "title_normalized": "数据科学家",
        "company_name": "辉瑞投资有限公司",
        "city_normalized": "上海",
        "district": "静安",
        "province": "上海",
        "industry_name": "医药制造",
        "company_size": "10000人以上",
        "exp_min_years": 5,
        "exp_max_years": 10,
        "education_level": "本科",
        "salary_min_month": 40000,
        "salary_max_month": 60000,
        "posted_at_date": "2026-04-09",
        "desc_responsibility": "负责数据平台建设",
        "desc_requirement": "本科以上，熟悉 Python",
        "skill_candidates": ["Python", "SQL"],
        "seg_method": "rule",
        "seg_confidence": 0.9,
        "in_scope": 1,
        "is_china": 1,
    }
    base.update(overrides)
    return base


def test_to_ai_ready_full_record():
    out = to_ai_ready(_enriched())
    assert out["job_id"] == "zhilian:40998402404"
    assert out["source"] == "zhilian"
    assert out["content_hash"] == "abc123"
    assert out["city"] == "上海"
    assert out["experience_years"] == [5, 10]
    assert out["education"] == "本科"
    assert out["salary_month"] == [40000, 60000]
    assert out["posted_month"] == "2026-04"
    assert out["skill_candidates"] == ["Python", "SQL"]
    assert out["responsibility"] == "负责数据平台建设"


def test_tencent_empty_salary_education_become_null():
    # Tencent has no salary/education columns; ranges collapse to null.
    out = to_ai_ready(
        _enriched(
            source="tencent",
            salary_min_month="",
            salary_max_month="",
            education_level="",
        )
    )
    assert out["job_id"].startswith("tencent:")
    assert out["salary_month"] is None
    assert out["education"] is None


def test_open_ended_experience_range_keeps_one_side():
    out = to_ai_ready(_enriched(exp_min_years=3, exp_max_years=""))
    assert out["experience_years"] == [3, None]


def test_build_ai_ready_drops_out_of_scope():
    records = [
        _enriched(source_job_id="1", in_scope=1),
        _enriched(source_job_id="2", in_scope=0),
        _enriched(source_job_id="3", in_scope=1),
    ]
    out = build_ai_ready(records)
    assert len(out) == 2
    assert {r["job_id"] for r in out} == {"zhilian:1", "zhilian:3"}


def test_build_ai_ready_can_keep_all():
    records = [_enriched(source_job_id="1", in_scope=0)]
    assert len(build_ai_ready(records, in_scope_only=False)) == 1


def test_build_ai_ready_drops_overseas():
    # In-scope by theme but overseas: must be excluded by the China-only filter.
    records = [
        _enriched(source_job_id="1", in_scope=1, is_china=1, city_normalized="上海"),
        _enriched(source_job_id="2", in_scope=1, is_china=0, city_normalized="新加坡"),
        _enriched(source_job_id="3", in_scope=1, is_china=0, city_normalized="东京"),
    ]
    out = build_ai_ready(records)
    assert {r["job_id"] for r in out} == {"zhilian:1"}
    # Opt out of the geo filter when a global view is wanted.
    assert len(build_ai_ready(records, china_only=False)) == 3


def test_record_is_compact():
    import json

    out = to_ai_ready(_enriched())
    # Each AI-ready record should stay small (well under 1 KB for typical data).
    assert len(json.dumps(out, ensure_ascii=False).encode("utf-8")) < 1024
