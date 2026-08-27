"""Tests for the final project clean-schema exporter."""

from __future__ import annotations

import csv
import json
from pathlib import Path

from jobclean.exporters import (
    build_clean_schema,
    classify_job_category,
    make_job_id,
    to_clean_schema,
    write_clean_schema,
)


def _enriched(**overrides):
    base = {
        "sample_id": 1,
        "source": "zhilian",
        "source_dataset": "zhilian-full",
        "source_job_id": "40998402404",
        "job_url": "https://example.test/job/40998402404",
        "title": "大模型算法工程师",
        "title_normalized": "大模型算法工程师",
        "company_name": "测试公司",
        "city_normalized": "上海",
        "district": "静安",
        "province": "上海",
        "country": "中国",
        "salary_text": "4-6万",
        "salary_min_month": 40000,
        "salary_max_month": 60000,
        "experience_text": "1-3年",
        "exp_min_years": 1,
        "exp_max_years": 3,
        "education_text": "本科",
        "education_level": "本科",
        "company_size": "10000人以上",
        "industry_name": "人工智能",
        "skill_candidates": ["Python", "PyTorch"],
        "posted_at_date": "2026-04-09",
        "crawled_at": "2026-06-24T12:00:00",
        "desc_cleaned": "负责 RAG 和 LLM 应用开发",
        "desc_responsibility": "负责 RAG 和 LLM 应用开发",
        "desc_requirement": "熟悉 Python 和 PyTorch",
    }
    base.update(overrides)
    return base


def test_to_clean_schema_projects_final_fields():
    out = to_clean_schema(_enriched())
    assert out["job_id"] == "zhilian:40998402404"
    assert out["source_dataset"] == "zhilian-full"
    assert out["job_title"] == "大模型算法工程师"
    assert out["job_category"] == "llm_aigc"
    assert out["salary_avg"] == 50000
    assert out["salary_unit"] == "CNY/month"
    assert out["experience_min"] == 1
    assert out["education_level"] == "本科"
    assert out["skills"] == ["Python", "PyTorch"]
    assert out["is_tech_related"] == 1
    assert out["is_ai_related"] == 1
    assert out["is_llm_related"] == 1


def test_make_job_id_falls_back_to_sample_id():
    out = make_job_id(
        {
            "source": "",
            "source_dataset": "mixed-sample",
            "sample_id": 42,
            "content_hash": "abcdef0123456789",
        }
    )
    assert out == "mixed-sample:sample:42"


def test_classify_job_category_handles_controls():
    neutral = {
        "industry_name": "",
        "desc_cleaned": "",
        "desc_responsibility": "",
        "desc_requirement": "",
        "skill_candidates": [],
    }
    assert (
        classify_job_category(_enriched(title_normalized="Java后端开发工程师", **neutral))
        == "backend_dev"
    )
    assert (
        classify_job_category(_enriched(title_normalized="Vue前端开发工程师", **neutral))
        == "frontend_dev"
    )
    assert (
        classify_job_category(_enriched(title_normalized="销售经理", **neutral))
        == "sales_marketing_support"
    )


def test_fresh_graduate_flag_from_experience_unlimited():
    out = to_clean_schema(
        _enriched(
            title_normalized="Python开发工程师",
            experience_text="经验不限",
            exp_min_years="",
            exp_max_years="",
        )
    )
    assert out["is_fresh_graduate_friendly"] == 1


def test_build_and_write_clean_schema_jsonl_csv(tmp_path: Path):
    records = build_clean_schema([_enriched(source_job_id="1"), _enriched(source_job_id="2")])
    jsonl_path = tmp_path / "clean.jsonl"
    csv_path = tmp_path / "clean.csv"
    assert write_clean_schema(records, jsonl_path) == 2
    assert write_clean_schema(records, csv_path) == 2

    lines = jsonl_path.read_text(encoding="utf-8").splitlines()
    assert len(lines) == 2
    assert json.loads(lines[0])["job_id"] == "zhilian:1"

    with csv_path.open("r", encoding="utf-8-sig", newline="") as handle:
        rows = list(csv.DictReader(handle))
    assert rows[0]["skills"] == "Python;PyTorch"
