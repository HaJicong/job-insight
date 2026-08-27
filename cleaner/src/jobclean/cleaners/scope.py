"""Decide whether a record is in scope for the competition theme.

The competition focuses on 数字经济 / 新一代信息技术 (AI、大数据、智能系统、
物联网 等). Scope is decided **per source**, because the upstream crawlers
differ in how broad a net they cast:

1. **Pre-filtered sources** (e.g. zhilian): the crawler already targets IT
   职业类别 codes (``S_SOU_JD_JOB_LEVEL3``), so virtually every record is a
   digital-tech job. Re-running a Tencent-shaped keyword filter on them would
   silently drop large numbers of legitimate postings (.NET / 半导体 / 通信 /
   嵌入式 roles the keyword list never covered). These sources pass through.
2. **Broad sources** (e.g. tencent): the crawler pulls every job family, so we
   still need a filter — ``job_family == "技术"`` auto-includes, and other
   families must mention a curated keyword. Short Latin tokens are matched with
   word boundaries to avoid substring false positives like "AI" inside "Sai".
"""

from __future__ import annotations

import re

# Sources whose upstream crawler already restricts to IT/tech categories.
# Records from these sources are in-scope by construction; see module docstring.
_PRE_FILTERED_SOURCES: frozenset[str] = frozenset({"zhilian"})

# Chinese keywords are matched as plain substrings.
_CN_KEYWORDS: tuple[str, ...] = (
    # AI / ML
    "人工智能",
    "机器学习",
    "深度学习",
    "强化学习",
    "大模型",
    "多模态",
    "推荐",
    "搜索",
    "广告算法",
    "知识图谱",
    "图谱",
    # Data
    "大数据",
    "数据仓库",
    "数据中台",
    "数据治理",
    "数据分析",
    "数据挖掘",
    "数据科学",
    "实时计算",
    # Cloud / infra / smart systems
    "云计算",
    "云原生",
    "容器",
    "微服务",
    "中间件",
    "可观测",
    "数字孪生",
    "智能系统",
    "工业互联网",
    # IoT / edge
    "物联网",
    "边缘计算",
    "嵌入式",
    "车联网",
    "自动驾驶",
    # Security
    "网络安全",
    "安全攻防",
    "渗透",
    "数据安全",
    "隐私计算",
    # Engineering generic enough to count
    "后端",
    "前端",
    "客户端",
    "服务端",
    "全栈",
    "数据库",
)

# Latin keywords are matched with word boundaries.  The boundaries are
# tuned for mixed Chinese/English text: we treat any non-alphanumeric
# character (including Chinese punctuation/letters) as a boundary.
_LATIN_KEYWORDS: tuple[str, ...] = (
    "AI",
    "AIGC",
    "LLM",
    "Agent",
    "Prompt",
    "NLP",
    "CV",
    "ASR",
    "TTS",
    "ETL",
    "Flink",
    "Spark",
    "Hadoop",
    "Hive",
    "ClickHouse",
    "Kafka",
    "Kubernetes",
    "K8s",
    "DevOps",
    "SRE",
    "IoT",
    "C++",
    "Java",
    "Python",
    "Go",
    "Rust",
    "Node.js",
    "TypeScript",
    "MySQL",
    "PostgreSQL",
    "Redis",
)

_TECH_FAMILY = "技术"


def _build_latin_pattern() -> re.Pattern[str]:
    # Use ASCII-only word boundaries: a Latin keyword must not be flanked
    # by another ASCII alphanumeric character.  Chinese characters DO
    # count as boundaries here, which is exactly what we want — "AI产品"
    # should match, but "Sai" should not.
    parts = []
    for kw in _LATIN_KEYWORDS:
        escaped = re.escape(kw)
        parts.append(rf"(?<![A-Za-z0-9]){escaped}(?![A-Za-z0-9])")
    return re.compile("|".join(parts), re.IGNORECASE)


_LATIN_RE = _build_latin_pattern()


def in_scope(
    *, job_family: str, title: str, description: str, source: str = ""
) -> int:
    """Return ``1`` if the row is in competition scope, else ``0``.

    ``source`` selects the strategy: pre-filtered sources (see
    ``_PRE_FILTERED_SOURCES``) are always in scope; everything else falls back
    to the Tencent-style ``job_family`` + keyword filter.
    """
    if (source or "").strip().lower() in _PRE_FILTERED_SOURCES:
        return 1
    if (job_family or "").strip() == _TECH_FAMILY:
        return 1
    haystack = f"{title or ''}\n{description or ''}"
    for kw in _CN_KEYWORDS:
        if kw in haystack:
            return 1
    if _LATIN_RE.search(haystack):
        return 1
    return 0
