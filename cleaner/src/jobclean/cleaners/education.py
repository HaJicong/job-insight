"""Normalize Chinese education phrases to a fixed enum.

Output is one of ``"不限" / "大专" / "本科" / "硕士" / "博士"`` or ``""`` for
empty / unknown input.

Values observed in the zhilian-shanghai data (9 distinct, sampled before
writing this): 本科(1049), 大专(331), 学历不限(108), 硕士(108), 中专/中技(12),
高中(11), 博士(6), 其他(1), 初中及以下(1).

The enum only models the 不限/大专/本科/硕士/博士 tiers the competition analysis
cares about.  Sub-college levels (高中 / 中专 / 中技 / 初中) and the catch-all
其他 are NOT collapsed into 不限 — a 高中 requirement is a real (if low) bar, not
"no requirement" — so they fall through to ``""`` (present-but-not-in-enum),
the same bucket as empty input.  This keeps the cleaner from fabricating a
mapping the contract never defined; the pipeline/report can surface these
~1.5% of rows separately if needed.
"""

from __future__ import annotations

# Order matters: probe from the highest degree down so a string mentioning a
# higher level wins, and so "研究生" maps to 硕士 deterministically.
_RULES: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("博士", ("博士",)),
    ("硕士", ("硕士", "研究生")),
    ("本科", ("本科", "学士")),
    ("大专", ("大专", "专科", "高职")),
    ("不限", ("不限", "无要求")),
)


def parse_education(text: str) -> str:
    """Return a normalized degree enum, or ``""`` when empty/unknown.

    Examples
    --------
    >>> parse_education("本科")
    '本科'
    >>> parse_education("研究生")
    '硕士'
    >>> parse_education("学历不限")
    '不限'
    >>> parse_education("")
    ''
    """
    if text is None:
        return ""
    s = str(text).strip()
    if not s:
        return ""

    for canonical, needles in _RULES:
        if any(n in s for n in needles):
            return canonical

    # Sub-college tiers (高中/中专/中技/初中) and catch-alls (其他) have no enum
    # slot; we decline to guess and return "" rather than mislabel them.
    return ""
