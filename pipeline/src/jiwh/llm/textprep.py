"""T1 输入构造：截断规则与「规范化输入」（缓存键的一部分）。

截断：总长 ≤ 1,500 字，任职要求优先（先放满要求，剩余额度给职责）；切段失败（要求、职责都空）时
把 desc_cleaned 前 1,500 字放在「任职要求」位置，职责写「（原文未区分职责与要求）」。
"""

from __future__ import annotations

import json
import re
from typing import Any

MAX_CHARS = 1500
NO_SPLIT = "（原文未区分职责与要求）"
_WS = re.compile(r"[ \t　]+")
_NL = re.compile(r"\n{2,}")


def _clean(s: Any) -> str:
    t = _WS.sub(" ", str(s or "")).strip()
    return _NL.sub("\n", t)


def extract_vars(row: dict[str, Any], max_chars: int = MAX_CHARS) -> dict[str, str]:
    title = _clean(row.get("job_title"))[:80]
    req, resp = _clean(row.get("requirement_text")), _clean(row.get("responsibility_text"))
    if not req and not resp:
        return {"job_title": title, "responsibility_text": NO_SPLIT,
                "requirement_text": _clean(row.get("desc_cleaned"))[:max_chars]}
    req = req[:max_chars]
    return {"job_title": title, "responsibility_text": resp[:max(0, max_chars - len(req))] or "（无）",
            "requirement_text": req or "（无）"}


def norm_input(values: dict[str, str]) -> str:
    """缓存键用的规范化输入：键排序的紧凑 JSON（截断之后的文本，相同输入必然同键）。"""
    return json.dumps(values, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def source_text(row: dict[str, Any]) -> str:
    """证据定位用的岗位全文（不截断）：标题 + 职责 + 要求 + 描述。"""
    parts = [row.get("job_title"), row.get("responsibility_text"), row.get("requirement_text"), row.get("desc_cleaned")]
    return "\n".join(str(p) for p in parts if p)
