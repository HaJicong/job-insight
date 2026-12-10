"""节点 llm_ground：ods_llm_extract_raw → 解析/修复 → 证据定位 → （多系统时 H2 投票）→
stg_skill_mention/llm.jsonl（与规则 R0 同一 10 列契约）+ stg_llm_category（大模型给出的岗位类别）。

不调用大模型：只读 ODS 原始输出，规则改了随时可以重跑。
H2 投票：同一岗位上，至少 LLM_VOTE_MIN 个系统抽出同一技能（按技能词典折叠写法后比较）且证据可在原文定位才采信；
level 取多数（平票取 required）；证据与写法优先取主系统 LLM_PRIMARY 的；类别取多数，平票取主系统。
"""

from __future__ import annotations

import argparse
import logging
from collections import Counter
from dataclasses import dataclass, field
from typing import Any

from jiwh.llm.config import Settings, load_settings
from jiwh.llm.extract import job_key
from jiwh.llm.grounding import Source
from jiwh.llm.parse import normalize_extract, parse_json
from jiwh.llm.prompts import DomainPack, load_pack, load_prompt
from jiwh.llm.skilldict import SkillDict, load_skill_dict
from jiwh.llm.textprep import source_text
from jiwh.normkey import norm_key

log = logging.getLogger("jiwh.llm.ground")


@dataclass
class Grounded:
    parse_status: str                       # ok / repaired / invalid / error
    category: str | None
    mentions: list[dict[str, Any]] = field(default_factory=list)   # 每条含 canon（比较键，None = 黑名单/停用）


def pick_key(name: str, raw: str, sd: SkillDict) -> str:
    """mention 的 norm_key：规范名能命中词典就用它，否则原文写法能命中就用原文，都不命中用规范名（作为新技能候选）。"""
    kn, kr = norm_key(name), norm_key(raw)
    if sd.lookup(kn)[0] != "unmatched":
        return kn
    if kr and sd.lookup(kr)[0] != "unmatched":
        return kr
    return kn or kr


def ground_one(raw_output: str | None, row: dict[str, Any], pack: DomainPack, sd: SkillDict,
               src: Source | None = None) -> Grounded:
    obj, status = parse_json(raw_output)
    if obj is None:
        return Grounded(status, None)
    category, skills = normalize_extract(obj, pack.category_codes, list(pack.meta["_types"]))
    src = src or Source(source_text(row))
    seen: set[str] = set()
    mentions = []
    for s in skills:
        key = pick_key(s["name"], s["raw"], sd)
        if not key or key in seen:
            continue
        seen.add(key)
        grounded, evidence = src.locate(s["evidence"], s["raw"])
        status_, sid, _ = sd.lookup(key)
        canon = sid if status_ == "matched" else (f"nk:{key}" if status_ == "unmatched" else None)
        mentions.append({"skill_raw": s["raw"], "name": s["name"], "norm_key": key, "level": s["level"],
                         "evidence": evidence, "grounded": grounded, "type": s["type"], "canon": canon})
    return Grounded(status, category, mentions)


def vote(results: dict[str, Grounded], order: list[str], vote_min: int) -> Grounded:
    """results 按系统名；order 第一个为主系统。"""
    by_canon: dict[str, dict[str, dict[str, Any]]] = {}
    for system in order:
        g = results.get(system)
        for m in (g.mentions if g else []):
            if m["canon"] and m["grounded"]:
                by_canon.setdefault(m["canon"], {})[system] = m
    mentions = []
    for canon, per in by_canon.items():
        if len(per) < vote_min:
            continue
        lead = next(per[s] for s in order if s in per)
        levels = Counter(m["level"] for m in per.values())
        level = "required" if levels["required"] >= levels["preferred"] else "preferred"
        mentions.append(lead | {"level": level, "voters": len(per)})
    cats = Counter(results[s].category for s in order if s in results and results[s].category)
    category = None
    if cats:
        top = cats.most_common()
        best = [c for c, n in top if n == top[0][1]]
        primary_cat = results[order[0]].category if order[0] in results else None
        category = primary_cat if primary_cat in best else best[0]
    statuses = [results[s].parse_status for s in order if s in results]
    return Grounded("ok" if "ok" in statuses else (statuses[0] if statuses else "error"), category, mentions)


def ground_rows(rows: list[dict[str, Any]], raw_by_key: dict[str, dict[str, str | None]], settings: Settings,
                systems: list[str], sd: SkillDict, prompt_name: str | None = None) -> dict[str, Grounded]:
    """rows：岗位；raw_by_key：系统 → {input_key: raw_output}。返回 job_id → 最终结果（单系统直接用，多系统投票）。"""
    pack = load_pack(settings.domain)
    prompt = load_prompt(prompt_name or settings.extract_prompt)
    order = [settings.primary] + [s for s in systems if s != settings.primary] if settings.primary in systems else systems
    out: dict[str, Grounded] = {}
    for row in rows:
        src = Source(source_text(row))
        per: dict[str, Grounded] = {}
        for system in order:
            k = job_key(row, model_id=settings.provider(system).model, prompt=prompt, pack=pack)
            if k in raw_by_key.get(system, {}):
                per[system] = ground_one(raw_by_key[system][k], row, pack, sd, src)
        if len(order) == 1:
            out[row["job_id"]] = per.get(order[0], Grounded("error", None))
        else:
            out[row["job_id"]] = vote(per, order, settings.vote_min)
    return out


def main() -> None:
    from jiwh.whio import read_jsonl, write_jsonl

    ap = argparse.ArgumentParser()
    ap.add_argument("--dt", required=True)
    args = ap.parse_args()
    settings = load_settings()
    systems = settings.extract_systems
    rows = list(read_jsonl("stg/stg_llm_input"))
    raw_by_key: dict[str, dict[str, str | None]] = {}
    run_ids: dict[str, str] = {}
    for system in systems:
        recs = list(read_jsonl(f"ods/ods_llm_extract_raw/dt={args.dt}/model={system}"))
        if not recs:
            raise SystemExit(f"ods_llm_extract_raw 没有 dt={args.dt}/model={system}：先运行 llm_extract")
        raw_by_key[system] = {r["input_key"]: r.get("raw_output") for r in recs}
        run_ids[system] = Counter(r["run_id"] for r in recs).most_common(1)[0][0]
    sd = load_skill_dict()
    results = ground_rows(rows, raw_by_key, settings, systems, sd)

    prompt_version = load_prompt(settings.extract_prompt).name
    model = systems[0] if len(systems) == 1 else "vote:" + "+".join(systems)
    run_id = run_ids[systems[0]] if len(systems) == 1 else f"V{args.dt}-" + "+".join(systems)
    mentions, cats = [], []
    st = Counter()
    for row in rows:
        g = results[row["job_id"]]
        st[g.parse_status] += 1
        st["with_skill"] += int(any(m["grounded"] for m in g.mentions))
        for m in g.mentions:
            st["mentions"] += 1
            st["grounded"] += m["grounded"]
            mentions.append({"job_id": row["job_id"], "skill_raw": m["skill_raw"], "norm_key": m["norm_key"],
                             "level": m["level"], "evidence": m["evidence"], "grounded": m["grounded"],
                             "extract_method": "llm", "model": model, "prompt_version": prompt_version,
                             "extract_run_id": run_id})
        if g.category:
            cats.append({"job_id": row["job_id"], "job_category": g.category, "model": model,
                         "prompt_version": prompt_version})
    write_jsonl("stg/stg_skill_mention/llm.jsonl", mentions)
    write_jsonl("stg/stg_llm_category/part-00000.jsonl", cats)
    n = max(len(rows), 1)
    print(f"llm_ground model={model} jobs={len(rows)} parse_ok={st['ok']} repaired={st['repaired']} "
          f"invalid={st['invalid']} error={st['error']} mentions={st['mentions']} "
          f"grounded_ratio={st['grounded'] / max(st['mentions'], 1):.3f} coverage={st['with_skill'] / n:.3f} "
          f"category={len(cats)} dict={sd.source}")
    if len(systems) > 1:
        for system in systems:
            ps = Counter(parse_json(v)[1] if v else "error" for v in raw_by_key[system].values())
            print(f"llm_ground_parse system={system} ok={ps['ok']} repaired={ps['repaired']} "
                  f"invalid={ps['invalid']} error={ps['error']}")


if __name__ == "__main__":
    from jiwh.llm.client import run_node

    run_node(main)
