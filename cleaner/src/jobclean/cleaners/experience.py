"""Map Chinese experience phrases to numeric year ranges."""

from __future__ import annotations

import re

_CN_NUMERALS = {
    "零": 0,
    "一": 1,
    "两": 2,
    "二": 2,
    "三": 3,
    "四": 4,
    "五": 5,
    "六": 6,
    "七": 7,
    "八": 8,
    "九": 9,
    "十": 10,
}

_PHRASE_PATTERN = re.compile(
    r"^(?P<num>[一二两三四五六七八九十\d]+)\s*年(?:以上|及以上)?(?:工作经验|经验)?$"
)
_RANGE_PATTERN = re.compile(
    r"^(?P<lo>[一二两三四五六七八九十\d]+)\s*[-~到至]\s*(?P<hi>[一二两三四五六七八九十\d]+)\s*年"
)
# "1年以下" / "一年以下": an entry-level band → (0, N). Distinct from
# "不限"/"经验不限", which carry no numeric signal at all.
_BELOW_PATTERN = re.compile(r"^(?P<num>[一二两三四五六七八九十\d]+)\s*年以下")


def _to_int(token: str) -> int | None:
    if token.isdigit():
        return int(token)
    if token in _CN_NUMERALS:
        return _CN_NUMERALS[token]
    if len(token) == 2 and token[0] in _CN_NUMERALS and token[1] == "十":
        return _CN_NUMERALS[token[0]] * 10
    if len(token) == 2 and token[0] == "十" and token[1] in _CN_NUMERALS:
        return 10 + _CN_NUMERALS[token[1]]
    return None


def parse_experience(raw: str) -> tuple[int | None, int | None]:
    """Return ``(min_years, max_years)``; either side may be ``None``.

    Examples
    --------
    >>> parse_experience("三年以上工作经验")
    (3, None)
    >>> parse_experience("不限")
    (None, None)
    >>> parse_experience("3-5年")
    (3, 5)
    >>> parse_experience("1年以下")
    (0, 1)
    """
    if raw is None:
        return (None, None)
    text = str(raw).strip()
    if not text or text in {"不限", "无要求", "经验不限"}:
        return (None, None)

    range_match = _RANGE_PATTERN.match(text)
    if range_match:
        return (_to_int(range_match.group("lo")), _to_int(range_match.group("hi")))

    # Check "N年以下" before the generic phrase pattern. Order is defensive:
    # even if _PHRASE_PATTERN later loosened its trailing anchor, the
    # entry-level band must still win over a bare "N 年" reading.
    below_match = _BELOW_PATTERN.match(text)
    if below_match:
        return (0, _to_int(below_match.group("num")))

    phrase_match = _PHRASE_PATTERN.match(text)
    if phrase_match:
        years = _to_int(phrase_match.group("num"))
        if "以上" in text or "及以上" in text:
            return (years, None)
        return (years, years)

    return (None, None)
