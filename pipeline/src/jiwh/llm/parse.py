"""模型输出的 JSON 解析、修复与 T1 结构校验。

parse_status：ok（首次即可解析）/ repaired（去掉代码块围栏、截取首个 JSON、删尾逗号后可解析）/ invalid / error（没拿到回答）。
「JSON 有效率」只统计 ok；repaired 照常进入下游。
"""

from __future__ import annotations

import json
import re
from typing import Any

_FENCE = re.compile(r"^\s*```(?:json|JSON)?\s*|\s*```\s*$")
_TRAILING_COMMA = re.compile(r",\s*([}\]])")
LEVELS = ("required", "preferred")


def _balanced(text: str) -> str | None:
    """截取第一个完整的 JSON 对象或数组（按括号配对，忽略字符串内的括号）。"""
    start = next((i for i, c in enumerate(text) if c in "{["), None)
    if start is None:
        return None
    stack: list[str] = []
    in_str = esc = False
    for i in range(start, len(text)):
        c = text[i]
        if in_str:
            if esc:
                esc = False
            elif c == "\\":
                esc = True
            elif c == '"':
                in_str = False
            continue
        if c == '"':
            in_str = True
        elif c in "{[":
            stack.append("}" if c == "{" else "]")
        elif c in "}]":
            if not stack or stack.pop() != c:
                return None
            if not stack:
                return text[start:i + 1]
    return None


def parse_json(text: str | None) -> tuple[Any | None, str]:
    if text is None:
        return None, "error"
    try:
        return json.loads(text), "ok"
    except ValueError:
        pass
    s = _FENCE.sub("", text.strip())
    cand = _balanced(s) or s
    for attempt in (cand, _TRAILING_COMMA.sub(r"\1", cand)):
        try:
            return json.loads(attempt), "repaired"
        except ValueError:
            continue
    return None, "invalid"


def _s(v: Any, cap: int) -> str:
    return str(v).strip()[:cap] if v is not None else ""


def normalize_extract(obj: Any, categories: list[str], types: list[str]) -> tuple[str | None, list[dict[str, str]]]:
    """T1 输出 → (类别编码或 None, 技能列表)。字段缺失或取值越界时就地修正，不因单条坏数据丢掉整条回答。"""
    if isinstance(obj, list):  # 少数模型只回技能数组
        obj = {"skills": obj}
    if not isinstance(obj, dict):
        return None, []
    cat = obj.get("category")
    category = cat if isinstance(cat, str) and cat in categories else None
    skills: list[dict[str, str]] = []
    for it in obj.get("skills") or []:
        if not isinstance(it, dict):
            continue
        name, raw = _s(it.get("name"), 60), _s(it.get("raw"), 60)
        name, raw = name or raw, raw or name
        if not name:
            continue
        level = _s(it.get("level"), 20).lower()
        typ = _s(it.get("type"), 20).lower()
        skills.append({
            "name": name, "raw": raw,
            "type": typ if typ in types else "",
            "level": level if level in LEVELS else "required",
            "evidence": _s(it.get("evidence"), 120),
        })
    return category, skills
