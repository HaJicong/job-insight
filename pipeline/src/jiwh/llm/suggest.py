"""节点 skill_suggest：大模型提及中词典未收录的写法 → T2 候选建议 → stg_skill_suggest。

1. 从 stg_skill_mention/llm.jsonl 取未命中别名、未拉黑的 norm_key，涉及岗位数 ≥ LLM_SUGGEST_MIN_JOBS 的按岗位数取前
   LLM_SUGGEST_MAX_KEYS 个；
2. 每个候选按写法找最多 5 个「相近的已有技能」（包含关系、相同前缀、编辑距离 ≤ 2），一起交给 T2；
3. T2 判断：不是技能 → block；与相近已有技能同一实体 → alias（给出 skill_id）；否则 → new（附类型、一级分类、
   新兴组、学习成本）。
建议只进 ads_new_skill_candidate 供 S7 人工审批，审批前不改变任何指标。按 20 个一批调用，批次按 norm_key 排序后切分，
数据不变时重跑全部命中缓存。
"""

from __future__ import annotations

import argparse
import logging
from collections import Counter, defaultdict
from typing import Any

from jiwh.llm.batch import Call, run_calls
from jiwh.llm.config import load_settings
from jiwh.llm.parse import parse_json
from jiwh.llm.prompts import compact, load_pack, load_prompt
from jiwh.llm.skilldict import SkillDict, load_skill_dict
from jiwh.llm.store import Store, input_key
from jiwh.normkey import norm_key

log = logging.getLogger("jiwh.llm.suggest")
BATCH = 20
EMERGING = ("ai_tool", "llm_app", "ai_core", "none")


def _edit(a: str, b: str, cap: int = 2) -> int:
    if abs(len(a) - len(b)) > cap:
        return cap + 1
    prev = list(range(len(b) + 1))
    for i, ca in enumerate(a, 1):
        cur = [i]
        for j, cb in enumerate(b, 1):
            cur.append(min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (ca != cb)))
        if min(cur) > cap:
            return cap + 1
        prev = cur
    return prev[-1]


def near_skills(key: str, sd: SkillDict, limit: int = 5) -> list[str]:
    scored = []
    for nk, sid in sd.by_name.items():
        if len(nk) < 2:
            continue
        if nk in key or key in nk:
            score = 0
        elif len(key) >= 4 and len(nk) >= 4 and _edit(key, nk) <= 2:
            score = 1
        elif key[:3] == nk[:3] and len(key) >= 3:
            score = 2
        else:
            continue
        scored.append((score, abs(len(nk) - len(key)), sd.skills[sid].skill_name))
    return [n for _, _, n in sorted(scored)[:limit]]


def candidates(mentions: list[dict[str, Any]], sd: SkillDict, min_jobs: int, max_keys: int) -> list[dict[str, Any]]:
    jobs: dict[str, set[str]] = defaultdict(set)
    raws: dict[str, Counter] = defaultdict(Counter)
    ctx: dict[str, list[str]] = defaultdict(list)
    for m in mentions:
        key = m.get("norm_key") or ""
        if not key or sd.lookup(key)[0] != "unmatched":
            continue
        jobs[key].add(m["job_id"])
        raws[key][m.get("skill_raw") or key] += 1
        ev = m.get("evidence") or ""
        if m.get("grounded") and ev and ev not in ctx[key] and len(ctx[key]) < 3:
            ctx[key].append(ev[:60])
    keys = sorted((k for k in jobs if len(jobs[k]) >= min_jobs), key=lambda k: (-len(jobs[k]), k))[:max_keys]
    return [{"key": k, "examples": [r for r, _ in raws[k].most_common(3)], "jobs": len(jobs[k]),
             "contexts": ctx[k], "near": near_skills(k, sd)} for k in sorted(keys)]


def to_suggestion(item: dict[str, Any], cand: dict[str, Any], sd: SkillDict, pack_meta: dict[str, Any],
                  model: str, prompt_version: str) -> dict[str, Any]:
    payload: dict[str, Any] = {"model": model, "prompt_version": prompt_version, "jobs": cand["jobs"],
                               "confidence": item.get("confidence"), "reason": str(item.get("reason") or "")[:40]}
    if not item.get("is_skill", True):
        return {"norm_key": cand["key"], "suggested_skill_id": None, "suggest_type": "block",
                "suggest_reason": payload["reason"] or "不是技能", "suggest_payload": compact(payload)}
    alias = str(item.get("alias_of") or "").strip()
    sid = sd.by_name.get(norm_key(alias)) if alias and alias in cand["near"] else None
    if sid:
        return {"norm_key": cand["key"], "suggested_skill_id": sid, "suggest_type": "alias",
                "suggest_reason": f"同 {sd.skills[sid].skill_name}：{payload['reason']}", "suggest_payload": compact(payload)}
    typ = str(item.get("type") or "")
    l1 = str(item.get("l1") or "")
    eg = str(item.get("emerging_group") or "none")
    try:
        cost = min(5, max(1, int(item.get("learn_cost") or 2)))
    except (TypeError, ValueError):
        cost = 2
    payload |= {"name": str(item.get("name") or cand["examples"][0])[:60],
                "type": typ if typ in pack_meta["_types"] else "tool",
                "l1": l1 if l1 in pack_meta["_taxonomy"] else "",
                "emerging_group": eg if eg in EMERGING else "none", "learn_cost": cost}
    return {"norm_key": cand["key"], "suggested_skill_id": None, "suggest_type": "new",
            "suggest_reason": f"新技能：{payload['name']}（{payload['l1'] or '未归类'}）", "suggest_payload": compact(payload)}


def main() -> None:
    from jiwh.whio import read_jsonl, write_jsonl

    ap = argparse.ArgumentParser()
    ap.add_argument("--dt", required=True)
    args = ap.parse_args()
    settings = load_settings()
    sd = load_skill_dict()
    mentions = [m for m in read_jsonl("stg/stg_skill_mention") if m.get("extract_method") == "llm"]
    cands = candidates(mentions, sd, settings.suggest_min_jobs, settings.suggest_max_keys)
    provider = settings.provider(settings.suggest_system)
    prompt = load_prompt("skill_classify.v1")
    pack = load_pack(settings.domain)
    calls: list[Call] = []
    batches: dict[str, list[dict[str, Any]]] = {}
    for i in range(0, len(cands), BATCH):
        batch = cands[i:i + BATCH]
        text = compact(batch)
        k = input_key(provider.model, prompt.name, prompt.sha(pack), text)
        batches[k] = batch
        calls.append(Call(k, prompt.messages({"candidates_json": text}, pack)))
    out: list[dict[str, Any]] = []
    missing = 0
    if calls:
        store = Store(settings.state_dir / "llm_cache.sqlite")
        try:
            cache, stats = run_calls(calls, provider=provider, store=store, prompt_version=prompt.name,
                                     run_id=f"S{args.dt}", json_mode=prompt.json_mode, max_tokens=prompt.max_tokens,
                                     temperature=prompt.temperature, max_attempts=settings.max_attempts,
                                     daily_token_limit=settings.daily_token_limit)
        finally:
            store.close()
        for k, batch in batches.items():
            row = cache.get(k)
            obj, _ = parse_json(row.raw_output if row and row.status == "ok" else None)
            items = {str(it.get("key")): it for it in (obj or {}).get("items", []) if isinstance(it, dict)} \
                if isinstance(obj, dict) else {}
            for c in batch:
                if c["key"] in items:
                    out.append(to_suggestion(items[c["key"]], c, sd, pack.meta, provider.name, prompt.name))
                else:
                    missing += 1
    write_jsonl("stg/stg_skill_suggest/part-00000.jsonl", out)
    kinds = Counter(r["suggest_type"] for r in out)
    print(f"skill_suggest candidates={len(cands)} suggested={len(out)} alias={kinds['alias']} new={kinds['new']} "
          f"block={kinds['block']} no_answer={missing} dict={sd.source}")


if __name__ == "__main__":
    from jiwh.llm.client import run_node

    run_node(main)
