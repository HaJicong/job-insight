"""Split Tencent's `;` joined tags into structured columns.

Tencent encodes three different concepts in a single tag string:
``BG;职类;产品名``.  Examples observed in the data:

- ``IEG;技术;HI-端游-海外版``
- ``WXG;产品;微信公众平台``

We split them positionally and also keep a fallback ``raw_tags``
column so downstream code can still see the unparsed value.
"""

from __future__ import annotations

# Known Tencent BG short codes; used to detect when the first slot
# really is a BG vs. some other source's tag scheme.
_TENCENT_BG_CODES = {
    "IEG",
    "CSIG",
    "WXG",
    "TEG",
    "CDG",
    "PCG",
    "S1",
    "S2",
    "S3",
}

_TENCENT_JOB_FAMILIES = {
    "技术",
    "产品",
    "设计",
    "市场",
    "公共",
    "战略与投资",
    "营销与公关",
    "销售、服务与支持",
    "行政支持",
    "人力资源",
    "财务",
    "法务",
    "运营",
}


def parse_tags(raw_tags: str, *, source: str = "tencent") -> dict[str, str]:
    """Return ``{org_unit, job_family, product}`` for a tag string.

    The ``tags`` field is source-specific:

    - **tencent**: a positional ``BG;职类;产品名`` triple (e.g. ``IEG;技术;王者荣耀``).
      We split it into the three structured slots below.
    - **zhilian** (and other sources): ``tags`` is *not* a structured triple.
      Zhilian puts real skills in ``skill_tags`` and perks in ``welfare_tags``,
      so trying to positionally split its ``tags`` here would produce garbage.
      We therefore leave the three slots empty and let the pipeline carry
      ``skill_tags`` / ``welfare_tags`` through verbatim instead.

    Unknown / non-Tencent inputs leave fields empty rather than guessing.
    """
    empty = {"org_unit": "", "job_family": "", "product": ""}
    if raw_tags is None:
        return dict(empty)

    # Only Tencent encodes the positional BG;职类;产品 triple in `tags`.
    if str(source).strip().lower() != "tencent":
        return dict(empty)

    parts = [p.strip() for p in str(raw_tags).split(";") if p.strip()]
    if not parts:
        return dict(empty)

    org_unit = parts[0] if parts[0] in _TENCENT_BG_CODES else ""
    job_family = ""
    product = ""

    if len(parts) >= 2 and parts[1] in _TENCENT_JOB_FAMILIES:
        job_family = parts[1]
    if len(parts) >= 3:
        product = parts[2]

    # Tencent occasionally drops to 2 parts (BG;product without a family)
    # or omits the BG entirely.  We don't try to recover those here; they
    # will surface as empty fields in the output and we can study them
    # later if they become a real problem.
    return {"org_unit": org_unit, "job_family": job_family, "product": product}
