"""节点 dwd_text_enrich：复用旧 jobclean 做文本增强，并顺带产出规则基线 R0 的技能提及。

输入  stg/stg_enrich_in（dwd_job_base.sql 写出的去重后原始字段）
输出  stg/stg_enrich_out/part-00000.jsonl   标题规范化、类别、标志位、JD 切段、Python 解析值（供一致性比对）
      stg/stg_skill_mention/rule.jsonl       R0：旧 skills.py 词典命中 + 原文证据（与 Spec-2 大模型解析共用契约）

隐私：职责/要求/描述正文中的手机号、座机、邮箱、微信/QQ 号统一替换为「[已脱敏]」后才写出。
"""

from __future__ import annotations

import argparse
import logging
import re
from typing import Any

from jobclean.exporters.clean_schema import to_clean_schema
from jobclean.pipeline import clean_record

from jiwh.normkey import norm_key
from jiwh.whio import read_jsonl, write_jsonl

log = logging.getLogger("text_enrich")

_PII = [
    re.compile(r"(?<!\d)1[3-9]\d{9}(?!\d)"),
    re.compile(r"(?<!\d)0\d{2,3}-?\d{7,8}(?!\d)"),
    re.compile(r"[\w.+-]+@[\w-]+(?:\.[\w-]+)+"),
    re.compile(r"(?:微信|vx|VX|wx|WX|QQ|qq)\s*[:：号]?\s*[A-Za-z0-9_-]{5,20}"),
]
_CLAUSE_SPLIT = re.compile(r"[。；;\n！!？?]|(?<!\d)\d{1,2}[、.．)]")
_PREFERRED = re.compile(r"优先|加分|者佳|更佳|plus|bonus|了解.{0,6}即可", re.IGNORECASE)
_ASCII = re.compile(r"^[\x00-\x7f]+$")


def mask(text: str | None) -> str | None:
    if not text:
        return text
    for pattern in _PII:
        text = pattern.sub("[已脱敏]", text)
    return text


def _find(term: str, text: str) -> re.Match[str] | None:
    escaped = re.escape(term)
    pattern = rf"(?<![A-Za-z0-9]){escaped}(?![A-Za-z0-9])" if _ASCII.match(term) else escaped
    return re.search(pattern, text, re.IGNORECASE)


def rule_mentions(job_id: str, cleaned: dict[str, Any], skill_tags: str, run_id: str) -> list[dict[str, Any]]:
    """R0：对 jobclean 命中的每个词，回到原文定位表面写法与所在分句作为证据。"""
    requirement = cleaned.get("desc_requirement") or ""
    rows = []
    for hit in cleaned.get("skill_sources") or []:
        term, source = hit["skill"], hit["source"]
        haystack = requirement if source == "requirement" else (skill_tags or "").replace(";", " ")
        m = _find(term, haystack)
        surface = m.group(0) if m else term
        if source == "requirement" and m:
            start = max((x.end() for x in _CLAUSE_SPLIT.finditer(haystack, 0, m.start())), default=0)
            end_m = _CLAUSE_SPLIT.search(haystack, m.end())
            end = end_m.start() if end_m else len(haystack)
            if end - start > 160:  # 长分句（多见于英文 JD）：以命中位置为中心截取，保证证据包含命中词
                start, end = max(start, m.start() - 70), min(end, m.end() + 70)
            evidence = haystack[start:end].strip()
        else:
            evidence = f"技能标签：{surface}"
        rows.append({
            "job_id": job_id, "skill_raw": surface, "norm_key": norm_key(surface),
            "level": "preferred" if _PREFERRED.search(evidence) else "required",
            "evidence": mask(evidence), "grounded": 1 if m else 0, "extract_method": "rule",
            "model": "R0", "prompt_version": "rules.v1", "extract_run_id": run_id,
        })
    return rows


def enrich(rec: dict[str, Any]) -> tuple[dict[str, Any], dict[str, Any]]:
    raw = {k: ("" if v is None else v) for k, v in rec.items()}
    cleaned = clean_record(raw)
    clean = to_clean_schema(cleaned)
    resp, req, desc = (mask(clean.get(k)) for k in ("responsibility_text", "requirement_text", "description_cleaned"))
    out = {
        "job_id": rec["job_id"], "job_title": clean.get("job_title"), "job_category": clean.get("job_category") or "other",
        "is_tech_related": clean["is_tech_related"], "is_ai_related": clean["is_ai_related"],
        "is_llm_related": clean["is_llm_related"], "is_fresh_friendly": clean["is_fresh_graduate_friendly"],
        "in_scope": int(bool(cleaned.get("in_scope"))),
        "responsibility_text": resp, "requirement_text": req, "desc_cleaned": desc,
        "seg_method": cleaned.get("seg_method"), "has_text": int(bool(resp or req or desc)),
        "py_salary_min": clean.get("salary_min"), "py_salary_max": clean.get("salary_max"),
        "py_exp_min": clean.get("experience_min"), "py_exp_max": clean.get("experience_max"),
        "py_edu": cleaned.get("education_level") or "", "py_city": cleaned.get("city_normalized") or "",
        "py_province": cleaned.get("province") or "",
    }
    return out, cleaned


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dt", required=True)
    ap.add_argument("--in", dest="src", default="stg/stg_enrich_in")
    ap.add_argument("--out", default="stg/stg_enrich_out/part-00000.jsonl")
    ap.add_argument("--mentions", default="stg/stg_skill_mention/rule.jsonl")
    ap.add_argument("--max-error-rate", type=float, default=0.005)
    args = ap.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")

    run_id = f"R0-{args.dt}"
    enriched, mentions, errors, total = [], [], 0, 0
    for rec in read_jsonl(args.src):
        total += 1
        try:
            out, cleaned = enrich(rec)
        except Exception as exc:  # 单条脏数据不拖垮整批，但计数并在超过阈值时失败
            errors += 1
            log.warning("enrich 失败 job_id=%s: %s", rec.get("job_id"), exc)
            continue
        enriched.append(out)
        mentions.extend(rule_mentions(rec["job_id"], cleaned, rec.get("skill_tags") or "", run_id))
    if total == 0:
        raise SystemExit("输入为空：先运行 dwd_job_base")
    if errors / total > args.max_error_rate:
        raise SystemExit(f"失败率 {errors}/{total} 超过阈值 {args.max_error_rate}")
    n1 = write_jsonl(args.out, enriched)
    n2 = write_jsonl(args.mentions, mentions)
    log.info("enrich=%d mentions=%d errors=%d", n1, n2, errors)


if __name__ == "__main__":
    main()
