"""Dictionary-based skill extraction from requirement text and skill tags.

The dictionary lives in the package resource ``data/skills_seed.txt`` (one
skill per line, ``#`` comments ignored) and is loaded once into a module-level
cache.  See that file's header for how the seed was mined and cleaned.

Matching strategy mirrors :mod:`jobclean.cleaners.scope`:

- **CJK / non-Latin terms** (人工智能, 机器学习, ...) are matched as plain
  case-insensitive substrings — Chinese has no word boundaries.
- **Latin terms** (Python, Java, Go, AI, ...) are matched with ASCII word
  boundaries so that, e.g., "Go" does not fire inside "Google" and "AI" does
  not fire inside an English word like "available".  A Latin term must not be
  flanked by another ASCII alphanumeric character; Chinese characters and
  punctuation count as boundaries (so "Java工程师" still matches Java).

Two sources feed the matcher:

- ``requirement``: free-text job requirement / description.
- ``skill_tags``: the upstream crawler's ``;``-separated tag string.

Each hit is emitted as ``{"skill": <canonical>, "source": "requirement" | "tag"}``.
A skill found in both sources is reported once, preferring ``"requirement"``
(evidence from real prose outranks a bare tag).
"""

from __future__ import annotations

import re
from functools import lru_cache
from importlib.resources import files

# A term is "Latin" (needs word boundaries) if every character is ASCII; this
# covers Python, C++, Node.js, ASP.NET, K8s, etc.  Anything containing a CJK
# (or other non-ASCII) character is matched as a plain substring.
_ASCII_ONLY_RE = re.compile(r"^[\x00-\x7f]+$")


def _load_seed_terms() -> list[str]:
    """Read non-comment, non-blank lines from the packaged seed file."""
    resource = files("jobclean").joinpath("data/skills_seed.txt")
    text = resource.read_text(encoding="utf-8")
    terms: list[str] = []
    for line in text.splitlines():
        term = line.strip()
        if term and not term.startswith("#"):
            terms.append(term)
    return terms


@lru_cache(maxsize=1)
def _compiled() -> tuple[tuple[str, re.Pattern[str]], ...]:
    """Return ``(canonical, compiled_pattern)`` pairs, cached for the process.

    Each term keeps its own regex so we can report the exact canonical spelling
    on a hit.  Terms are kept in seed-file order (frequency descending).
    """
    compiled: list[tuple[str, re.Pattern[str]]] = []
    for term in _load_seed_terms():
        escaped = re.escape(term)
        if _ASCII_ONLY_RE.match(term):
            # ASCII word boundaries: not flanked by another ASCII alnum char.
            pattern = rf"(?<![A-Za-z0-9]){escaped}(?![A-Za-z0-9])"
        else:
            pattern = escaped
        compiled.append((term, re.compile(pattern, re.IGNORECASE)))
    return tuple(compiled)


def _hits(haystack: str) -> list[str]:
    """Return canonical skills found in ``haystack``, ordered by first position.

    A match whose span is fully contained inside a strictly longer match's span
    is suppressed.  This is "longest-match-wins" at the character level and stops
    the bare ``"C"`` entry from firing inside ``"C++"`` / ``"C#"`` while still
    letting ``"C"`` match on its own (e.g. ``"C语言"`` or a standalone ``"C"`` tag).
    """
    if not haystack:
        return []

    # Collect every match span across all dictionary terms.
    spans: list[tuple[int, int, str]] = []
    for term, pattern in _compiled():
        for m in pattern.finditer(haystack):
            spans.append((m.start(), m.end(), term))

    # Suppress any span strictly contained within a longer one.
    kept: list[tuple[int, int, str]] = []
    for start, end, term in spans:
        contained = any(
            s <= start and end <= e and (e - s) > (end - start)
            for s, e, _ in spans
        )
        if not contained:
            kept.append((start, end, term))

    # Order by first appearance, then de-duplicate skills (keep earliest).
    kept.sort(key=lambda x: (x[0], -(x[1] - x[0])))
    ordered: list[str] = []
    seen: set[str] = set()
    for _, _, term in kept:
        if term not in seen:
            seen.add(term)
            ordered.append(term)
    return ordered


def extract_skills(*, requirement: str, skill_tags: str) -> list[dict]:
    """Extract dictionary skills from requirement text and ``;``-joined tags.

    Returns a list of ``{"skill", "source"}`` dicts, deduplicated by skill.
    When a skill appears in both sources, ``"requirement"`` wins.

    Examples
    --------
    >>> extract_skills(requirement="熟悉 Java 优先", skill_tags="Java;Spring")
    [{'skill': 'Java', 'source': 'requirement'}, {'skill': 'Spring', 'source': 'tag'}]
    """
    req_text = requirement or ""
    tag_text = (skill_tags or "").replace(";", " ")

    req_hits = _hits(req_text)
    tag_hits = _hits(tag_text)

    results: list[dict] = []
    seen: set[str] = set()
    # Requirement first so its source label wins on overlap.
    for source, hits in (("requirement", req_hits), ("tag", tag_hits)):
        for skill in hits:
            if skill in seen:
                continue
            seen.add(skill)
            results.append({"skill": skill, "source": source})
    return results
