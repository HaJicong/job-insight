"""Project enriched records into the final Job Insight clean schema."""

from __future__ import annotations

import csv
import json
import re
from collections.abc import Iterable
from pathlib import Path
from typing import Any

CLEAN_SCHEMA_FIELDS = [
    "job_id",
    "source",
    "source_dataset",
    "source_job_id",
    "job_url",
    "job_title",
    "job_category",
    "company_name",
    "city",
    "district",
    "province",
    "country",
    "salary_text",
    "salary_min",
    "salary_max",
    "salary_avg",
    "salary_unit",
    "experience_text",
    "experience_min",
    "experience_max",
    "education_text",
    "education_level",
    "company_size",
    "industry",
    "skills",
    "is_tech_related",
    "is_ai_related",
    "is_llm_related",
    "is_fresh_graduate_friendly",
    "posted_date",
    "crawl_date",
    "description_cleaned",
    "responsibility_text",
    "requirement_text",
]

CATEGORY_KEYWORDS: tuple[tuple[str, tuple[str, ...]], ...] = (
    (
        "llm_aigc",
        (
            "大模型",
            "大语言模型",
            "llm",
            "aigc",
            "ai agent",
            "ai agents",
            "foundation model",
            "生成式ai",
            "生成式人工智能",
            "rag",
            "langchain",
            "prompt",
            "智能体",
            "agent",
            "gpt",
            "chatgpt",
            "多模态",
            "模型推理",
            "模型训练",
            "模型部署",
            "模型优化",
            "文生图",
            "diffusion",
        ),
    ),
    (
        "ai_algorithm",
        (
            "人工智能",
            "ai",
            "aiops",
            "aiot",
            "机器学习",
            "深度学习",
            "算法",
            "推荐算法",
            "推荐系统",
            "nlp",
            "自然语言处理",
            "计算机视觉",
            "cv",
            "语音识别",
            "数据挖掘",
            "pytorch",
            "tensorflow",
        ),
    ),
    (
        "data_bigdata",
        (
            "大数据",
            "数据开发",
            "数据分析",
            "数据仓库",
            "数仓",
            "bi",
            "etl",
            "hadoop",
            "spark",
            "flink",
            "hive",
            "sql",
        ),
    ),
    (
        "frontend_dev",
        ("前端", "web前端", "vue", "react", "javascript", "typescript", "html", "css"),
    ),
    (
        "mobile_client_dev",
        ("android", "安卓", "ios", "flutter", "客户端", "小程序", "鸿蒙", "harmonyos"),
    ),
    (
        "test_ops_security",
        ("测试", "运维", "devops", "sre", "安全", "网络安全", "qa", "自动化测试"),
    ),
    (
        "hardware_chip_embedded",
        ("嵌入式", "芯片", "fpga", "硬件", "单片机", "物联网", "自动化设备"),
    ),
    (
        "backend_dev",
        ("后端", "服务端", "java", "python", "go", "golang", "c#", "spring", "微服务", "node"),
    ),
    (
        "product_ops_design",
        ("产品经理", "产品运营", "运营", "ui", "设计", "交互", "用户研究"),
    ),
    (
        "sales_marketing_support",
        ("销售", "商务", "市场", "售前", "售后", "客服", "客户成功", "解决方案"),
    ),
)

TECH_CATEGORIES = {
    "llm_aigc",
    "ai_algorithm",
    "data_bigdata",
    "backend_dev",
    "frontend_dev",
    "mobile_client_dev",
    "test_ops_security",
    "hardware_chip_embedded",
}

_KEYWORD_MAP = dict(CATEGORY_KEYWORDS)
LLM_KEYWORDS = _KEYWORD_MAP["llm_aigc"]
AI_KEYWORDS = _KEYWORD_MAP["llm_aigc"] + _KEYWORD_MAP["ai_algorithm"]
FRESH_HINTS = (
    "应届",
    "校招",
    "校园招聘",
    "毕业生",
    "实习",
    "管培生",
    "trainee",
    "intern",
    "junior",
)
SENIOR_HINTS = (
    "高级",
    "资深",
    "专家",
    "负责人",
    "经理",
    "总监",
    "架构",
    "leader",
    "principal",
    "senior",
)


def _text(value: Any) -> str:
    return str(value).strip() if value is not None else ""


def _none_if_blank(value: Any) -> Any:
    if value is None:
        return None
    if isinstance(value, str):
        text = value.strip()
        return text or None
    return value


def _int_or_none(value: Any) -> int | None:
    if value is None or value == "":
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def _match_keyword(haystack: str, keyword: str) -> bool:
    key = keyword.lower()
    if re.fullmatch(r"[a-z0-9+#.]{1,4}", key):
        return re.search(rf"(?<![a-z0-9]){re.escape(key)}(?![a-z0-9])", haystack) is not None
    return key in haystack


def _contains_any(haystack: str, keywords: tuple[str, ...]) -> bool:
    return any(_match_keyword(haystack, keyword) for keyword in keywords)


def _combined_text(record: dict[str, Any]) -> str:
    parts = [
        record.get("title_normalized") or record.get("title"),
        record.get("job_family"),
        record.get("product"),
        record.get("tags"),
        record.get("skill_tags"),
        record.get("industry_name"),
        record.get("desc_cleaned") or record.get("description_text"),
        record.get("responsibility_text"),
        record.get("requirement_text"),
    ]
    return " ".join(_text(part).lower() for part in parts if _text(part))


def _category_score(record: dict[str, Any], keywords: tuple[str, ...]) -> int:
    title = _text(record.get("title_normalized") or record.get("title")).lower()
    structured = " ".join(
        _text(record.get(key)).lower()
        for key in ("job_family", "product", "tags", "skill_tags", "industry_name")
        if _text(record.get(key))
    )
    description = " ".join(
        _text(record.get(key)).lower()
        for key in (
            "desc_cleaned",
            "description_text",
            "responsibility_text",
            "requirement_text",
        )
        if _text(record.get(key))
    )
    score = 0
    for keyword in keywords:
        if _match_keyword(title, keyword):
            score += 5
        if _match_keyword(structured, keyword):
            score += 3
        if _match_keyword(description, keyword):
            score += 1
    return score


def _title_and_structured_text(record: dict[str, Any]) -> str:
    parts = [
        record.get("title_normalized") or record.get("title"),
        record.get("job_family"),
        record.get("product"),
        record.get("tags"),
        record.get("skill_tags"),
        record.get("industry_name"),
    ]
    return " ".join(_text(part).lower() for part in parts if _text(part))


def classify_job_category(record: dict[str, Any]) -> str:
    """Classify a cleaned job into the project-level category enum."""
    if _contains_any(_title_and_structured_text(record), LLM_KEYWORDS):
        return "llm_aigc"

    best_category = "other"
    best_score = 0
    for category, keywords in CATEGORY_KEYWORDS:
        score = _category_score(record, keywords)
        if score > best_score:
            best_category = category
            best_score = score
    return best_category


def make_job_id(record: dict[str, Any]) -> str:
    """Generate a stable project-level job id."""
    source = _text(record.get("source")).lower()
    source_job_id = _text(record.get("source_job_id"))
    if source and source_job_id:
        return f"{source}:{source_job_id}"

    source_dataset = _text(record.get("source_dataset")) or source or "unknown"
    sample_id = _text(record.get("sample_id"))
    content_hash = _text(record.get("content_hash"))[:12]
    return f"{source_dataset}:sample:{sample_id or content_hash}"


def _is_ai_related(record: dict[str, Any], category: str) -> int:
    return int(
        category in {"llm_aigc", "ai_algorithm"}
        or _contains_any(_combined_text(record), AI_KEYWORDS)
    )


def _is_llm_related(record: dict[str, Any], category: str) -> int:
    return int(category == "llm_aigc" or _contains_any(_combined_text(record), LLM_KEYWORDS))


def _is_fresh_graduate_friendly(record: dict[str, Any]) -> int:
    text = _combined_text(record)
    title = _text(record.get("title_normalized") or record.get("title")).lower()
    exp_text = _text(record.get("experience_text"))
    exp_min = _int_or_none(record.get("exp_min_years"))
    exp_max = _int_or_none(record.get("exp_max_years"))
    if _contains_any(text, FRESH_HINTS):
        return 1
    if exp_min == 0 and (exp_max is None or exp_max <= 1):
        return 1
    if exp_text in {"经验不限", "不限"} and not _contains_any(title, SENIOR_HINTS):
        return 1
    return 0


def to_clean_schema(record: dict[str, Any]) -> dict[str, Any]:
    """Project one enriched record into the final clean schema."""
    category = classify_job_category(record)
    salary_min = _int_or_none(record.get("salary_min_month"))
    salary_max = _int_or_none(record.get("salary_max_month"))
    if salary_min is not None and salary_max is not None:
        salary_avg = round((salary_min + salary_max) / 2)
    else:
        salary_avg = salary_min if salary_min is not None else salary_max
    salary_unit = "CNY/month" if salary_avg is not None else None
    ai_flag = _is_ai_related(record, category)
    llm_flag = _is_llm_related(record, category)

    responsibility = record.get("desc_responsibility") or record.get("responsibility_text")
    requirement = record.get("desc_requirement") or record.get("requirement_text")
    description = record.get("desc_cleaned") or record.get("description_text")
    skills = list(dict.fromkeys(record.get("skill_candidates") or []))

    return {
        "job_id": make_job_id(record),
        "source": _none_if_blank(_text(record.get("source")).lower()),
        "source_dataset": _none_if_blank(record.get("source_dataset")),
        "source_job_id": _none_if_blank(record.get("source_job_id")),
        "job_url": _none_if_blank(record.get("job_url")),
        "job_title": _none_if_blank(record.get("title_normalized") or record.get("title")),
        "job_category": category,
        "company_name": _none_if_blank(record.get("company_name")),
        "city": _none_if_blank(record.get("city_normalized")),
        "district": _none_if_blank(record.get("district")),
        "province": _none_if_blank(record.get("province")),
        "country": _none_if_blank(record.get("country")),
        "salary_text": _none_if_blank(record.get("salary_text")),
        "salary_min": salary_min,
        "salary_max": salary_max,
        "salary_avg": salary_avg,
        "salary_unit": salary_unit,
        "experience_text": _none_if_blank(record.get("experience_text")),
        "experience_min": _int_or_none(record.get("exp_min_years")),
        "experience_max": _int_or_none(record.get("exp_max_years")),
        "education_text": _none_if_blank(record.get("education_text")),
        "education_level": _none_if_blank(record.get("education_level")),
        "company_size": _none_if_blank(record.get("company_size")),
        "industry": _none_if_blank(record.get("industry_name")),
        "skills": skills,
        "is_tech_related": int(category in TECH_CATEGORIES or ai_flag == 1),
        "is_ai_related": ai_flag,
        "is_llm_related": llm_flag,
        "is_fresh_graduate_friendly": _is_fresh_graduate_friendly(record),
        "posted_date": _none_if_blank(record.get("posted_at_date") or record.get("posted_at_raw")),
        "crawl_date": _none_if_blank(_text(record.get("crawled_at"))[:10]),
        "description_cleaned": _none_if_blank(description),
        "responsibility_text": _none_if_blank(responsibility),
        "requirement_text": _none_if_blank(requirement),
    }


def build_clean_schema(records: Iterable[dict[str, Any]]) -> list[dict[str, Any]]:
    """Project enriched records into clean-schema rows."""
    return [to_clean_schema(record) for record in records]


def write_clean_schema(records: Iterable[dict[str, Any]], path: Path) -> int:
    """Write clean-schema rows as JSON, JSONL, or CSV based on the suffix."""
    items = list(records)
    Path(path).parent.mkdir(parents=True, exist_ok=True)
    suffix = Path(path).suffix.lower()
    if suffix == ".jsonl":
        with Path(path).open("w", encoding="utf-8", newline="") as handle:
            for item in items:
                handle.write(json.dumps(item, ensure_ascii=False) + "\n")
    elif suffix == ".csv":
        with Path(path).open("w", encoding="utf-8-sig", newline="") as handle:
            writer = csv.DictWriter(handle, fieldnames=CLEAN_SCHEMA_FIELDS)
            writer.writeheader()
            for item in items:
                row = dict(item)
                row["skills"] = ";".join(row["skills"] or [])
                writer.writerow(row)
    else:
        with Path(path).open("w", encoding="utf-8") as handle:
            json.dump(items, handle, ensure_ascii=False, indent=2)
    return len(items)
