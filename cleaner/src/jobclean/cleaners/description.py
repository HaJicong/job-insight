"""Split a job description into responsibility / requirement / extra parts.

The hard cases are two-source-shaped:

* **Tencent** joins its text fields with ``\\n\\n`` -- nearly every record has
  two or more paragraphs and only ~16% carry an explicit section title.  Here
  position is the signal: first block is *responsibility*, second is
  *requirement*.
* **Zhilian** ships ~86% of records as a *single* ``\\n\\n`` paragraph, but
  ~86% organize themselves internally with single-``\\n`` title lines such as
  ``岗位职责`` / ``任职要求``.  Splitting only on ``\\n\\n`` collapses on these,
  so we must also cut *inside* a paragraph at title lines.

The cleaner runs a five-step cascade:

1. **Clean** with the shared :func:`clean_text` helper.
2. **Rule-based segmentation**: explode every paragraph at title lines, then
   route titled segments to their slot and fill the rest positionally.  This
   handles the ``\\n\\n`` world and the single-paragraph title world at once.
3. **Quality self-check** scores the rule output (does *requirement* read like
   a real requirement, is anything missing, is it boilerplate?).
4. **LLM segmentation** (only when a client is supplied *and* the self-check
   failed): the model is told to *locate boundaries and return the two spans
   verbatim* -- never to rewrite, summarize or translate.  Results are cached.
5. **Grounding check**: every LLM-returned span must be findable in the cleaned
   source (whitespace-insensitive); any span that is not is treated as a
   hallucination and we fall back to the rule output.

The returned dict always carries the original four keys
(``cleaned`` / ``responsibility`` / ``requirement`` / ``extra``) so
``pipeline.clean_record`` keeps working, plus two provenance keys
(``_seg_method`` / ``_seg_confidence``).
"""

from __future__ import annotations

import json
import re

from jobclean.cleaners.text_utils import clean_text, strip_leading_bullets
from jobclean.llm import LLMCache, LLMClient, hash_prompt, safe_chat

# --- title vocabularies -------------------------------------------------
# Matched at line start (after stripping bullets/numbering), case-insensitive.
_RESPONSIBILITY_TITLES = (
    "岗位职责",
    "工作职责",
    "工作内容",
    "职位描述",
    "职责描述",
    "responsibilities",
)
_REQUIREMENT_TITLES = (
    "任职要求",
    "任职资格",
    "岗位要求",
    "职位要求",
    "任职条件",
    "qualifications",
    "requirements",
)
# Trailing welfare/benefit headers -- when one starts a line we cut everything
# from there into ``extra`` so it never pollutes the requirement span.
_TAIL_TITLES = (
    "职位福利",
    "福利待遇",
    "公司福利",
    "薪资福利",
    "岗位福利",
    "benefits",
    "we offer",
)

# --- quality signals ----------------------------------------------------
# Words a genuine "requirement" block almost always contains.
_REQUIREMENT_SIGNALS = (
    "学历",
    "经验",
    "熟悉",
    "掌握",
    "精通",
    "优先",
    "年",
    "本科",
    "硕士",
    "大专",
    "专业",
    "能力",
    "技能",
)
# Corporate boilerplate that masquerades as a real section.
_BOILERPLATE = (
    "用户为本",
    "科技向善",
    "开启你的创造",
    "互联网浪潮",
    "箴言",
)

_MIN_SEGMENT_LEN = 10
_QUALITY_THRESHOLD = 0.6

_WS_ALL_RE = re.compile(r"\s+")
# Leading decorative wrappers around a title, e.g. "【岗位职责】" / "[Requirements]"
# / "◆任职要求". Stripped before matching so bracketed headers still route.
_TITLE_WRAPPER_RE = re.compile(r"^[\s【〔「『\[（(《<◆◇■□●○▶▷→※\-—–·•]+")

# --- LLM prompt (boundary-only, verbatim spans, JSON out) ---------------
_LLM_SYSTEM = (
    "你是岗位描述的切段助手。你的唯一任务是在给定原文中定位"
    "“岗位职责/工作职责”与“任职要求/任职资格”两部分的边界，"
    "并原样返回这两段原文。"
    "严格禁止改写、总结、翻译、润色或增删任何文字，必须逐字复制原文片段。"
    '只输出一个 JSON 对象，形如 {"responsibility": "...", "requirement": "..."}，'
    "不要输出任何额外说明、注释或 Markdown 代码块。"
)
_LLM_USER_TEMPLATE = "原文如下，请切分：\n\n{text}"


def _empty_result() -> dict[str, object]:
    return {
        "cleaned": "",
        "responsibility": "",
        "requirement": "",
        "extra": "",
        "_seg_method": "rule",
        "_seg_confidence": 0.0,
    }


def _title_kind(line: str) -> str | None:
    """Return ``"resp"`` / ``"req"`` / ``"tail"`` if ``line`` starts with a
    section title (after dropping a leading bullet/number), else ``None``."""
    head = strip_leading_bullets(line).strip().lower()
    head = _TITLE_WRAPPER_RE.sub("", head)
    if not head:
        return None
    for kw in _REQUIREMENT_TITLES:
        if head.startswith(kw):
            return "req"
    for kw in _RESPONSIBILITY_TITLES:
        if head.startswith(kw):
            return "resp"
    for kw in _TAIL_TITLES:
        if head.startswith(kw):
            return "tail"
    return None


def _explode(paragraph: str) -> list[tuple[str | None, str]]:
    """Split one paragraph into ``(kind, text)`` segments at title lines.

    A title line begins a new segment; leading non-title lines accumulate as a
    ``None``-kind segment.  This is what rescues Zhilian's single-paragraph
    descriptions, where ``岗位职责`` and ``任职要求`` live on plain ``\\n`` lines.
    """
    segments: list[tuple[str | None, list[str]]] = []
    cur_kind: str | None = None
    cur_lines: list[str] = []

    for line in paragraph.split("\n"):
        kind = _title_kind(line)
        if kind is not None:
            if cur_lines:
                segments.append((cur_kind, cur_lines))
            cur_kind = kind
            cur_lines = [line]
        else:
            cur_lines.append(line)
    if cur_lines:
        segments.append((cur_kind, cur_lines))

    out: list[tuple[str | None, str]] = []
    for kind, lines in segments:
        text = "\n".join(lines).strip()
        if text:
            out.append((kind, text))
    return out


def _rule_segment(cleaned: str) -> tuple[str, str, str]:
    """Rule-based split. Returns ``(responsibility, requirement, extra)``."""
    paragraphs = [p.strip() for p in cleaned.split("\n\n") if p.strip()]
    if not paragraphs:
        return cleaned, "", ""

    segments: list[tuple[str | None, str]] = []
    for para in paragraphs:
        segments.extend(_explode(para))

    responsibility = ""
    requirement = ""
    leftovers: list[str] = []
    tail_extras: list[str] = []

    # First pass: bucket titled segments by kind; tail titles go to extra.
    resp_candidates: list[str] = []
    req_candidates: list[str] = []
    for kind, text in segments:
        if kind == "resp":
            resp_candidates.append(text)
        elif kind == "req":
            req_candidates.append(text)
        elif kind == "tail":
            tail_extras.append(text)
        else:
            leftovers.append(text)

    # Among several same-kind titled segments, keep the LONGEST. A bare title
    # line such as "任职要求:" -- whose body got pushed into a later paragraph by
    # a stray blank line -- must not claim the slot over the segment that
    # actually carries the requirement text. Non-winning candidates fall through
    # to ``extra`` so their text is never silently dropped.
    titled_extras: list[str] = []
    if resp_candidates:
        responsibility = max(resp_candidates, key=len)
        titled_extras += [c for c in resp_candidates if c is not responsibility]
    if req_candidates:
        requirement = max(req_candidates, key=len)
        titled_extras += [c for c in req_candidates if c is not requirement]

    # Second pass: untitled leftovers fill empty slots positionally
    # (responsibility first, then requirement), the rest become extra.
    body_extras: list[str] = []
    for text in leftovers:
        if not responsibility:
            responsibility = text
        elif not requirement:
            requirement = text
        else:
            body_extras.append(text)

    extra = "\n\n".join(body_extras + titled_extras + tail_extras)
    return responsibility, requirement, extra


def _strip_leading_title_line(text: str) -> str:
    """Return the requirement body with its leading section title removed.

    Handles both layouts:

    * title on its own line -- ``"任职要求:\\n1. 熟悉..."`` -> ``"1. 熟悉..."``
    * title inline with the body -- ``"任职要求:1. 熟悉..."`` -> ``"1. 熟悉..."``

    Only the title token (plus any wrapper/separator punctuation that trails it)
    is removed, never real content. When the segment is *only* a header
    (``"任职要求:"``) the result is empty -- exactly the "no real body" signal
    the quality check wants.
    """
    stripped = text.strip()
    if not stripped:
        return ""
    first, _, rest = stripped.partition("\n")
    rest = rest.strip()
    # Normalize just the first line to test for a leading title token. Operating
    # on a single line keeps strip_leading_bullets' MULTILINE behavior from
    # touching numbered body lines below.
    head = _TITLE_WRAPPER_RE.sub("", strip_leading_bullets(first).lstrip()).lstrip()
    head_lower = head.lower()
    for kw in (*_REQUIREMENT_TITLES, *_RESPONSIBILITY_TITLES):
        if head_lower.startswith(kw):
            inline_body = head[len(kw):].lstrip(" :：·、-—–\t】〕」』])）》>")
            joined = inline_body + (("\n" + rest) if rest else "")
            return joined.strip()
    # No recognizable leading title: the whole segment is body.
    return stripped


def _segment_quality(responsibility: str, requirement: str) -> tuple[bool, float]:
    """Score a rule split in ``[0, 1]`` and flag whether it is trustworthy.

    Penalizes: a missing/empty requirement (the segmentation collapsed to one
    block), spans that are too short, a requirement that is just its own title
    line with no body, a requirement with no requirement-signal words, and a
    requirement that is just corporate boilerplate.
    """
    score = 1.0

    if not responsibility.strip():
        score -= 0.4
    elif len(responsibility.strip()) < _MIN_SEGMENT_LEN:
        score -= 0.2

    req = requirement.strip()
    if not req:
        # Only one usable segment -- the most common Zhilian failure.
        score -= 0.5
    else:
        # A "requirement" that is only its header line ("任职要求:" /
        # "Qualifications:") carries no actual content; treat its body length,
        # not the header, as the real signal so these stop sneaking past 0.6.
        body = _strip_leading_title_line(req)
        if not body:
            score -= 0.5
        elif len(body) < _MIN_SEGMENT_LEN:
            score -= 0.3
        if not any(sig in req for sig in _REQUIREMENT_SIGNALS):
            score -= 0.3
        if any(bp in req for bp in _BOILERPLATE):
            score -= 0.3

    confidence = max(0.0, min(1.0, score))
    return confidence >= _QUALITY_THRESHOLD, confidence


def _ground(span: str, cleaned: str, cleaned_squashed: str) -> bool:
    """True if ``span`` appears in ``cleaned`` ignoring whitespace differences.

    An empty span is vacuously grounded (the model may legitimately return one
    empty side); a non-empty span must match a whitespace-insensitive substring
    of the source, otherwise it is a hallucination.
    """
    span = span.strip()
    if not span:
        return True
    if span in cleaned:
        return True
    return _WS_ALL_RE.sub("", span) in cleaned_squashed


def _parse_llm_json(text: str) -> tuple[str, str] | None:
    """Extract ``(responsibility, requirement)`` from the model's JSON reply.

    Tolerates a stray Markdown code fence; returns ``None`` if the payload is
    not a JSON object with at least one of the two expected keys.
    """
    text = text.strip()
    if text.startswith("```"):
        text = text.strip("`")
        # Drop an optional language tag on the first line.
        if "\n" in text:
            text = text.split("\n", 1)[1]
    start = text.find("{")
    end = text.rfind("}")
    if start == -1 or end == -1 or end < start:
        return None
    try:
        data = json.loads(text[start : end + 1])
    except (json.JSONDecodeError, ValueError):
        return None
    if not isinstance(data, dict):
        return None
    resp = data.get("responsibility", "")
    req = data.get("requirement", "")
    if not isinstance(resp, str) or not isinstance(req, str):
        return None
    if not resp and not req:
        return None
    return resp.strip(), req.strip()


def _llm_segment(
    cleaned: str,
    client: LLMClient,
    fallback: tuple[str, str],
    cache: LLMCache | None,
) -> tuple[str, str, str]:
    """Try an LLM split. Returns ``(responsibility, requirement, method)``.

    ``method`` is ``"llm"`` when a grounded, parseable answer was used, else
    ``"fallback"``.  The rule ``fallback`` spans are used whenever the call
    fails, the reply is unparseable, or grounding rejects a span.
    """
    fb_resp, fb_req = fallback
    user = _LLM_USER_TEMPLATE.format(text=cleaned)
    cache_key = hash_prompt(cleaned)

    raw: str | None = None
    if cache is not None:
        raw = cache.get(cache_key)

    if raw is None:
        messages = [
            {"role": "system", "content": _LLM_SYSTEM},
            {"role": "user", "content": user},
        ]
        # fallback is a sentinel we can detect to know the call degraded.
        text, source = safe_chat(client, messages, fallback="")
        if source != "llm" or not text.strip():
            return fb_resp, fb_req, "fallback"
        raw = text
        if cache is not None:
            cache.set(cache_key, raw)

    parsed = _parse_llm_json(raw)
    if parsed is None:
        return fb_resp, fb_req, "fallback"

    resp, req = parsed
    cleaned_squashed = _WS_ALL_RE.sub("", cleaned)
    if not _ground(resp, cleaned, cleaned_squashed) or not _ground(
        req, cleaned, cleaned_squashed
    ):
        # Hallucination: at least one span is not in the source.
        return fb_resp, fb_req, "fallback"

    return resp, req, "llm"


def split_description(raw: str, *, llm_client: LLMClient | None = None) -> dict[str, object]:
    """Return ``{cleaned, responsibility, requirement, extra, _seg_method,
    _seg_confidence}``.

    With ``llm_client=None`` (the default) the function is pure-rule and never
    touches the network, preserving backward compatibility.  Passing a client
    enables the LLM fallback for low-confidence rule splits, always guarded by
    the grounding check so a hallucinating model can never corrupt the output.
    """
    if raw is None:
        return _empty_result()

    cleaned = clean_text(raw)
    if not cleaned:
        return _empty_result()

    responsibility, requirement, extra = _rule_segment(cleaned)
    ok, confidence = _segment_quality(responsibility, requirement)
    method = "rule"

    if llm_client is not None and not ok:
        cache: LLMCache | None
        try:
            cache = LLMCache()
        except Exception:
            cache = None
        resp, req, method = _llm_segment(
            cleaned, llm_client, (responsibility, requirement), cache
        )
        if method == "llm":
            responsibility, requirement = resp, req
            # extra recomputed: drop the two spans, keep any trailing remainder.
            extra = _remainder(cleaned, responsibility, requirement)
            _, confidence = _segment_quality(responsibility, requirement)

    return {
        "cleaned": cleaned,
        "responsibility": responsibility,
        "requirement": requirement,
        "extra": extra,
        "_seg_method": method,
        "_seg_confidence": confidence,
    }


def _remainder(cleaned: str, responsibility: str, requirement: str) -> str:
    """Whatever in ``cleaned`` is not covered by the two LLM spans.

    Best-effort: removes the first verbatim occurrence of each span and returns
    the squeezed leftover, so welfare/extra tails survive an LLM split too.
    """
    leftover = cleaned
    for span in (responsibility, requirement):
        span = span.strip()
        if span and span in leftover:
            leftover = leftover.replace(span, "\n\n", 1)
    parts = [p.strip() for p in leftover.split("\n\n") if p.strip()]
    return "\n\n".join(parts)
