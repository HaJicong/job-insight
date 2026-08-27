"""Shared text-normalization utilities used across cleaners.

Centralizes the small but error-prone fixes that every field-level cleaner
otherwise reinvents: line-ending differences across platforms, full-width vs
half-width characters, zero-width junk, leftover HTML, and boilerplate noise.

Keeping these in one place means a bug fixed here (e.g. a new zero-width code
point) is fixed for every downstream cleaner at once.
"""

from __future__ import annotations

import re
import unicodedata
from html import unescape

# --- line endings -------------------------------------------------------
# Windows (\r\n) and old-Mac (\r) endings both collapse to a single \n so
# downstream paragraph splitting on "\n\n" behaves identically regardless of
# which OS the crawler ran on.
_CRLF_RE = re.compile(r"\r\n?")
_BLANK_LINES_RE = re.compile(r"\n{3,}")

# --- whitespace ---------------------------------------------------------
# Includes the ideographic space (U+3000) which is common in Chinese text.
_INLINE_WS_RE = re.compile(r"[ \t　]+")

# --- zero-width / invisible junk ---------------------------------------
# ZWSP, ZWNJ, ZWJ, BOM, and the LTR/RTL marks that occasionally ride along
# with copy-pasted web content.
_ZERO_WIDTH_RE = re.compile(r"[​‌‍﻿‎‏]")

# --- leftover HTML ------------------------------------------------------
_HTML_TAG_RE = re.compile(r"<[^>]+>")
# Block-level tags become paragraph breaks rather than vanishing, so the
# document's visual structure survives tag stripping.
_HTML_BLOCK_BREAK_RE = re.compile(r"(?i)<\s*(br|/p|/div|/li|/h[1-6]|/tr)\s*/?>")

# --- numbering / bullet symbols ----------------------------------------
# Leading list markers like "1." "1、" "①" "•" "-" at the start of a line.
_LEADING_BULLET_RE = re.compile(
    r"^[ \t]*(?:[\d]{1,2}\s*[.、)）]|[①②③④⑤⑥⑦⑧⑨⑩]|[•·▪◦‣*\-])\s*",
    re.MULTILINE,
)


def normalize_unicode(text: str) -> str:
    """Apply NFKC so full-width chars/digits/punctuation fold to half-width."""
    return unicodedata.normalize("NFKC", text)


def strip_zero_width(text: str) -> str:
    """Remove zero-width and bidi control characters."""
    return _ZERO_WIDTH_RE.sub("", text)


def strip_html(text: str) -> str:
    """Turn block tags into breaks, drop the rest, then unescape entities."""
    text = _HTML_BLOCK_BREAK_RE.sub("\n", text)
    text = _HTML_TAG_RE.sub("", text)
    return unescape(text)


def normalize_line_endings(text: str) -> str:
    """Collapse CRLF/CR to LF and squeeze 3+ blank lines down to one."""
    text = _CRLF_RE.sub("\n", text)
    text = _BLANK_LINES_RE.sub("\n\n", text)
    return text


def collapse_inline_whitespace(text: str) -> str:
    """Collapse runs of spaces/tabs/ideographic spaces to a single space.

    Newlines are preserved so paragraph structure is not destroyed.
    """
    lines = text.split("\n")
    return "\n".join(_INLINE_WS_RE.sub(" ", line).strip() for line in lines)


def strip_leading_bullets(text: str) -> str:
    """Drop leading list markers (1. / 1、 / ① / • / -) from each line."""
    return _LEADING_BULLET_RE.sub("", text)


def clean_text(value: object, *, drop_bullets: bool = False) -> str:
    """Full cleaning pass shared by description and other long-text fields.

    Order matters:
    1. coerce to str / handle None
    2. strip HTML (so entities/tags don't survive into NFKC)
    3. NFKC unicode fold
    4. remove zero-width junk
    5. normalize line endings
    6. collapse inline whitespace
    7. (optional) strip leading bullet/number markers
    """
    if value is None:
        return ""
    text = str(value)
    text = strip_html(text)
    text = normalize_unicode(text)
    text = strip_zero_width(text)
    text = normalize_line_endings(text)
    text = collapse_inline_whitespace(text)
    if drop_bullets:
        text = strip_leading_bullets(text)
    return text.strip()
