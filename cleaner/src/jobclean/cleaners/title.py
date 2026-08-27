"""Title normalization for raw job titles."""

from __future__ import annotations

import re
import unicodedata

_HASH_WRAP = re.compile(r"^#([^#]+)#")
_LEADING_NUMERIC_PREFIX = re.compile(r"^\s*\d{2,6}\s*[-_·]\s*")
_MULTISPACE = re.compile(r"\s+")


def normalize_title(raw: str) -> str:
    """Return a normalized job title.

    Steps:
    1. Strip leading/trailing whitespace.
    2. NFKC unicode normalization (full-width -> half-width, etc.).
    3. Strip wrapping `#xxx#` markers used by Tencent for tagging.
    4. Strip leading numeric prefixes such as `27260-` used by Tencent.
    5. Collapse repeated whitespace.
    """
    if raw is None:
        return ""
    text = unicodedata.normalize("NFKC", str(raw)).strip()
    if not text:
        return ""

    match = _HASH_WRAP.match(text)
    if match:
        text = match.group(1).strip() + text[match.end() :]

    text = _LEADING_NUMERIC_PREFIX.sub("", text)
    text = _MULTISPACE.sub(" ", text).strip()
    return text
