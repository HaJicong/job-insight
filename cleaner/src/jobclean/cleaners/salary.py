"""Parse Chinese salary strings into a monthly pay range in RMB yuan.

Formats observed in the zhilian-shanghai data (sampled before writing this):

- ``"4-6万"``          → ``(40000, 60000)``   (万 = 10000, shared unit)
- ``"1-1.5万"``        → ``(10000, 15000)``
- ``"8000-13000元"``   → ``(8000, 13000)``    (元 = 1, value already in yuan)
- ``"8千-1.2万"``      → ``(8000, 12000)``     (per-side units differ)
- ``"15-25K"`` / ``"15-25k"`` → ``(15000, 25000)`` (K = 1000)
- ``"15-25K·13薪"``    → ``(15000, 25000)``   (the ``·13薪`` annual-bonus suffix
                                              is the number of monthly payouts
                                              per year — a year-end extra, NOT
                                              part of the monthly base, so it is
                                              stripped and never folded in)
- ``"面议"`` / ``""`` / ``None`` → ``(None, None)``

Per-unit rates such as ``"200-300元/天"`` or ``"2000-4000元/周"`` are day/week
rates, not a monthly salary, so we return ``(None, None)`` rather than guessing
a monthly figure from them.
"""

from __future__ import annotations

import re
import unicodedata

# A number (int or decimal) optionally followed by a magnitude unit.
# We scan left-to-right and keep each number with whatever unit trails it.
_NUM_UNIT_RE = re.compile(r"(\d+(?:\.\d+)?)\s*(万|千|[kK]|元)?")

# Day / week / hour rates: not a monthly salary, so we decline to convert.
_PER_UNIT_RE = re.compile(r"/\s*(?:天|日|周|时|小时|月|年|[hH])")

# The "·13薪" / "13薪" trailing token: extra annual payouts, dropped here.
_ANNUAL_SUFFIX_RE = re.compile(r"[·•]?\s*\d+\s*薪\s*$")

_UNIT_MULTIPLIER = {
    "万": 10000,
    "千": 1000,
    "k": 1000,
    "K": 1000,
    "元": 1,
    "": 1,
}


def _scale(value: float, unit: str | None) -> int:
    return round(value * _UNIT_MULTIPLIER[unit or ""])


def parse_salary(text: str) -> tuple[int | None, int | None]:
    """Return ``(min_monthly, max_monthly)`` in yuan; either side may be ``None``.

    Examples
    --------
    >>> parse_salary("4-6万")
    (40000, 60000)
    >>> parse_salary("15-25K·13薪")
    (15000, 25000)
    >>> parse_salary("8千-1.2万")
    (8000, 12000)
    >>> parse_salary("面议")
    (None, None)
    """
    if text is None:
        return (None, None)
    # NFKC folds full-width digits/letters/dashes (Ｋ, ２, －) to half-width so
    # the patterns below only need to handle the ASCII forms.
    s = unicodedata.normalize("NFKC", str(text)).strip()
    if not s or "面议" in s or not re.search(r"\d", s):
        return (None, None)

    # Day/week/hour rates are not monthly salary.
    if _PER_UNIT_RE.search(s):
        return (None, None)

    # Drop the year-end-bonus suffix before reading the monthly range.
    s = _ANNUAL_SUFFIX_RE.sub("", s).strip()

    matches = [(float(n), u) for n, u in _NUM_UNIT_RE.findall(s) if n]
    if not matches:
        return (None, None)

    # A unit-less number inherits the magnitude of whichever sibling DOES carry
    # one (e.g. "1.5-3万" → both ×10000; "15-25K" → both ×1000).  When no unit
    # appears at all the values are taken as raw yuan.
    fallback_unit = next((u for _, u in reversed(matches) if u), "")
    values = [_scale(num, unit or fallback_unit) for num, unit in matches]

    if len(values) == 1:
        only = values[0]
        if "以下" in s:
            return (None, only)
        if "以上" in s:
            return (only, None)
        return (only, only)

    return (values[0], values[-1])
