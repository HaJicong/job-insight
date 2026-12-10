"""证据定位：大模型给出的 evidence 必须能在原文中找到，否则 grounded=0（不进任何指标）。

比较前两边做同一规范化（NFKC、小写、去空白与标点，保留 + #），以容忍全半角、空格与标点差异。
两级判定：
1. evidence 规范化后是原文规范化后的子串 → grounded=1，evidence 取原文对应片段（前端高亮用原文）；
2. 否则 raw（原文写法）能在原文中找到 → grounded=1，evidence 改写为原文中 raw 前后各 15 字的片段；
   模型改写了证据但技能确实出现在原文，这样处理不算幻觉；
3. 都找不到 → grounded=0，保留模型原话（幻觉率按这一类统计）。
"""

from __future__ import annotations

import re
import unicodedata

_DROP = re.compile(r"[\s\-_./\\·•,，、;；:：'\"`()（）\[\]【】{}<>《》!！?？|~～@&*^%$。…—=]+")
_WINDOW = 15


def _norm_with_map(text: str) -> tuple[str, list[int]]:
    """逐字规范化并记录每个规范化字符对应的原文下标。"""
    out: list[str] = []
    idx: list[int] = []
    for i, ch in enumerate(text):
        for c in unicodedata.normalize("NFKC", ch).lower():
            if not _DROP.fullmatch(c):
                out.append(c)
                idx.append(i)
    return "".join(out), idx


def _is_short_ascii(raw: str) -> bool:
    r = raw.strip()
    return 0 < len(r) <= 3 and r.isascii()


def norm(text: str) -> str:
    return _norm_with_map(text)[0]


class Source:
    """一条岗位原文（标题 + 职责 + 要求 + 描述），规范化一次、定位多次。"""

    def __init__(self, text: str) -> None:
        self.text = text
        self.n, self.idx = _norm_with_map(text)

    def _span(self, needle: str) -> tuple[int, int] | None:
        nk = norm(needle)
        if not nk:
            return None
        pos = self.n.find(nk)
        if pos < 0:
            return None
        return self.idx[pos], self.idx[pos + len(nk) - 1] + 1

    def _short_ascii(self, raw: str) -> tuple[int, int] | None:
        """C、R、Go、Qt 这类短英文词按词边界找，避免在 google、algorithm 里误命中。"""
        pat = re.compile(r"(?<![A-Za-z0-9])" + re.escape(raw.strip()) + r"(?![A-Za-z0-9+#])", re.I)
        m = pat.search(unicodedata.normalize("NFKC", self.text))
        return (m.start(), m.end()) if m else None

    def locate(self, evidence: str, raw: str) -> tuple[int, str]:
        span = self._span(evidence) if len(norm(evidence)) >= 2 else None
        if span:
            return 1, self.text[span[0]:span[1]].strip()
        span = self._short_ascii(raw) if _is_short_ascii(raw) else self._span(raw)
        if span:
            a, b = max(0, span[0] - _WINDOW), min(len(self.text), span[1] + _WINDOW)
            return 1, re.sub(r"\s+", " ", self.text[a:b]).strip()
        return 0, evidence
