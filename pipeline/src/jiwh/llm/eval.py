"""节点 eval_run：金标准集上的多系统评测 → stg/stg_llm_eval（一行一个 系统 × split）+ Markdown 报告。

参赛系统：R0（规则基线）+ LLM_EVAL_SYSTEMS（缺省 = LLM_EXTRACT_SYSTEMS）各自 + H2（LLM 系统 ≥ 3 个时，取 dev 综合分前三投票）
         + A1（LLM_EVAL_ABLATION=1 时：主系统 + 零样本提示词 skill_extract_zs.v1）。
比较单位：岗位 × 比较键（技能词典折叠后的 skill_id，未收录写法为 nk:<norm_key>）；系统只计证据可定位（grounded=1）的提及，
与入仓口径一致（grounded=0 不进任何指标）。大模型调用走抽取缓存，评测重跑不重复计费。
"""

from __future__ import annotations

import argparse
import os
import random
import statistics
import sys
from collections import defaultdict
from dataclasses import dataclass, field
from datetime import datetime
from typing import Any

from jiwh.llm.config import Settings, ji_home, load_settings
from jiwh.llm.gold import canon_of_name, eval_dir, load_jobs, r0_canon, read_lines
from jiwh.llm.ground import Grounded, ground_one, vote
from jiwh.llm.skilldict import SkillDict

SPLITS = ("dev", "test", "all")
BOOT = 1000
SEED = 20261214
REPEAT_N = 20


@dataclass
class SysOut:
    """一个系统在全部金标准岗位上的输出。"""
    system: str
    model: str
    prompt_version: str
    is_llm: bool
    pred: dict[str, dict[str, dict[str, Any]]] = field(default_factory=dict)   # job_id → canon → 提及（grounded=1）
    mention_n: dict[str, int] = field(default_factory=dict)                    # job_id → 全部提及数
    ungrounded_n: dict[str, int] = field(default_factory=dict)                 # job_id → grounded=0 提及数
    parse: dict[str, str] = field(default_factory=dict)                        # job_id → parse_status
    category: dict[str, str | None] = field(default_factory=dict)
    latency: dict[str, int] = field(default_factory=dict)                      # job_id → 毫秒（同输入的岗位共用）
    cost: dict[str, float | None] = field(default_factory=dict)                # job_id → 元
    key: dict[str, str] = field(default_factory=dict)                          # job_id → 缓存键（去重延迟用）
    grounded: dict[str, Grounded] = field(default_factory=dict)
    self_consistency: float | None = None


def _fill_from_grounded(out: SysOut, jid: str, g: Grounded) -> None:
    out.grounded[jid] = g
    out.parse[jid] = g.parse_status
    out.category[jid] = g.category
    out.pred[jid] = {}
    out.mention_n[jid] = len(g.mentions)
    out.ungrounded_n[jid] = sum(1 for m in g.mentions if not m["grounded"])
    for m in g.mentions:
        if m["canon"] and m["grounded"]:
            out.pred[jid].setdefault(m["canon"], m)


def run_llm(jobs: list[dict[str, Any]], system: str, settings: Settings, store: Any, sd: SkillDict, run_id: str,
            *, label: str | None = None, prompt_name: str | None = None) -> SysOut:
    from jiwh.llm.extract import run_system
    from jiwh.llm.prompts import load_pack

    pack = load_pack(settings.domain)
    provider = settings.provider(system)
    run = run_system(jobs, system, settings, store, run_id, prompt_name=prompt_name)
    out = SysOut(label or system, provider.model, run.prompt.name, True)
    for j in jobs:
        k = run.key_of_job[j["job_id"]]
        c = run.rows.get(k)
        ok = c is not None and c.status == "ok"
        _fill_from_grounded(out, j["job_id"], ground_one(c.raw_output if ok else None, j, pack, sd))
        out.key[j["job_id"]] = k
        out.latency[j["job_id"]] = c.latency_ms if ok else None
        out.cost[j["job_id"]] = provider.cost(c.tokens_in, c.tokens_out, c.cache_hit_tokens) if ok else None
    return out


def run_r0(jobs: list[dict[str, Any]], sd: SkillDict) -> SysOut:
    out = SysOut("R0", "rules", "rules.v1", False)
    for j in jobs:
        jid = j["job_id"]
        out.pred[jid], out.mention_n[jid], out.ungrounded_n[jid] = {}, 0, 0
        for m in j.get("r0") or []:
            c = r0_canon(sd, m.get("norm_key") or "")
            out.mention_n[jid] += 1
            if not m.get("grounded"):
                out.ungrounded_n[jid] += 1
            elif c:
                out.pred[jid].setdefault(c, {"level": m.get("level") or "required", "evidence": m.get("evidence") or "",
                                             "name": m.get("skill_raw") or ""})
        out.category[jid] = j.get("job_category")
    return out


def run_h2(outs: list[SysOut], jobs: list[dict[str, Any]], vote_min: int) -> SysOut:
    order = [o.system for o in outs]
    out = SysOut("H2", "vote:" + "+".join(o.model for o in outs), outs[0].prompt_version, True)
    for j in jobs:
        jid = j["job_id"]
        g = vote({o.system: o.grounded[jid] for o in outs if jid in o.grounded}, order, vote_min)
        _fill_from_grounded(out, jid, g)
        out.parse[jid] = "ok" if all(o.parse.get(jid) == "ok" for o in outs) else "repaired"
        lats = [o.latency.get(jid) for o in outs]
        out.latency[jid] = max(lats) if all(x is not None for x in lats) else None   # 三家并行调用，取最慢者
        costs = [o.cost.get(jid) for o in outs]
        out.cost[jid] = sum(costs) if all(c is not None for c in costs) else None
        out.key[jid] = "|".join(o.key.get(jid, "") for o in outs)
    return out


# ---------------- 指标 ----------------

def gold_sets(gold: list[dict[str, Any]], sd: SkillDict) -> dict[str, dict[str, dict[str, Any]]]:
    out: dict[str, dict[str, dict[str, Any]]] = {}
    for g in gold:
        sk: dict[str, dict[str, Any]] = {}
        for s in g["skills"]:
            c = s.get("key") or canon_of_name(sd, s["name"])
            if c:
                sk.setdefault(c, s)
        out[g["job_id"]] = sk
    return out


def prf(tp: int, fp: int, fn: int) -> tuple[float | None, float | None, float | None]:
    p = tp / (tp + fp) if tp + fp else None
    r = tp / (tp + fn) if tp + fn else None
    f = 2 * tp / (2 * tp + fp + fn) if 2 * tp + fp + fn else None
    return p, r, f


def counts(o: SysOut, gs: dict[str, dict[str, dict[str, Any]]], ids: list[str]) -> dict[str, tuple[int, int, int]]:
    res = {}
    for jid in ids:
        p, g = set(o.pred.get(jid, {})), set(gs[jid])
        res[jid] = (len(p & g), len(p - g), len(g - p))
    return res


def _q(v: list[float], q: float) -> float | None:
    if not v:
        return None
    s = sorted(v)
    return s[min(len(s) - 1, max(0, round(q * (len(s) - 1))))]


def metrics(o: SysOut, gs: dict[str, dict[str, dict[str, Any]]], gold_cat: dict[str, str], ids: list[str]) -> dict[str, Any]:
    c = counts(o, gs, ids)
    tp, fp, fn = (sum(x[i] for x in c.values()) for i in range(3))
    p, r, f = prf(tp, fp, fn)
    rng = random.Random(SEED)
    boots = []
    for _ in range(BOOT):
        s = [c[ids[rng.randrange(len(ids))]] for _ in ids]
        bf = prf(*(sum(x[i] for x in s) for i in range(3)))[2]
        if bf is not None:
            boots.append(bf)
    by_cat: dict[str, list[str]] = defaultdict(list)
    for jid in ids:
        by_cat[gold_cat[jid]].append(jid)
    cat_f = [prf(*(sum(c[j][i] for j in js) for i in range(3)))[2] for js in by_cat.values()]
    cat_f = [x for x in cat_f if x is not None]
    lv_hit = lv_n = 0
    for jid in ids:
        for k in set(o.pred.get(jid, {})) & set(gs[jid]):
            lv_n += 1
            lv_hit += int(o.pred[jid][k].get("level") == gs[jid][k].get("level"))
    mentions = sum(o.mention_n.get(j, 0) for j in ids)
    lats = list({o.key.get(j): o.latency.get(j) for j in ids if o.latency.get(j) is not None}.values())
    costs = [o.cost.get(j) for j in ids]
    return {
        "n_jobs": len(ids), "precision_micro": p, "recall_micro": r, "f1": f,
        "f1_ci_low": _q(boots, 0.025), "f1_ci_high": _q(boots, 0.975),
        "macro_f1": statistics.fmean(cat_f) if cat_f else None,
        "coverage": sum(1 for j in ids if o.pred.get(j)) / len(ids),
        "halluc_rate": sum(o.ungrounded_n.get(j, 0) for j in ids) / mentions if mentions else None,
        "json_valid": (sum(1 for j in ids if o.parse.get(j) == "ok") / len(ids)) if o.is_llm else None,
        "level_acc": lv_hit / lv_n if lv_n else None,
        "category_acc": sum(1 for j in ids if o.category.get(j) == gold_cat[j]) / len(ids),
        "self_consistency": o.self_consistency,
        "latency_p50": _q(lats, 0.5) if o.is_llm else None,
        "latency_p95": _q(lats, 0.95) if o.is_llm else None,
        "cost_per_1k": (sum(costs) / len(ids) * 1000) if o.is_llm and costs and all(x is not None for x in costs) else None,
        "_counts": c,
    }


def add_composite(rows: list[dict[str, Any]]) -> None:
    """同一 split 内：成本、延迟在 LLM 系统间 min-max 归一（越低越好）；缺成本按 0.5；R0 为 NULL。"""
    llm = [r for r in rows if r["_is_llm"]]

    def norm(field_: str) -> dict[int, float]:
        vals = [r[field_] for r in llm if r[field_] is not None]
        out = {}
        for r in llm:
            v = r[field_]
            if v is None:
                out[id(r)] = 0.5
            elif max(vals) == min(vals):
                out[id(r)] = 1.0
            else:
                out[id(r)] = (max(vals) - v) / (max(vals) - min(vals))
        return out

    cs, ls = norm("cost_per_1k"), norm("latency_p50")
    for r in rows:
        if not r["_is_llm"] or r["f1"] is None:
            r["composite_score"] = None
            continue
        h = r["halluc_rate"] or 0.0
        r["composite_score"] = 0.5 * r["f1"] + 0.2 * (1 - h) + 0.15 * cs[id(r)] + 0.15 * ls[id(r)]


def self_consistency(o: SysOut, jobs: list[dict[str, Any]], settings: Settings, store: Any, sd: SkillDict,
                     run_id: str, dev_ids: list[str]) -> float | None:
    from jiwh.llm.extract import run_system
    from jiwh.llm.prompts import load_pack

    pick = sorted(dev_ids)[:REPEAT_N]
    sub = [j for j in jobs if j["job_id"] in set(pick)]
    if not sub:
        return None
    pack = load_pack(settings.domain)
    run = run_system(sub, o.system, settings, store, run_id, repeat=1)
    js = []
    for j in sub:
        c = run.rows.get(run.key_of_job[j["job_id"]])
        g = ground_one(c.raw_output if c and c.status == "ok" else None, j, pack, sd)
        a = set(o.pred.get(j["job_id"], {}))
        b = {m["canon"] for m in g.mentions if m["canon"] and m["grounded"]}
        js.append(len(a & b) / len(a | b) if a | b else 1.0)
    return statistics.fmean(js)


# ---------------- 报告 ----------------

def fmt(v: Any, nd: int = 3) -> str:
    if v is None:
        return "—"
    return f"{v:.{nd}f}" if isinstance(v, float) else str(v)


def report(run_id: str, rows: list[dict[str, Any]], outs: list[SysOut], gs: dict[str, dict[str, dict[str, Any]]],
           jobs: dict[str, dict[str, Any]], sd: SkillDict, test_ids: list[str]) -> str:
    cols = [("system", "系统"), ("split", "集"), ("n_jobs", "岗位"), ("precision_micro", "P"), ("recall_micro", "R"),
            ("f1", "F1"), ("f1_ci", "F1 95%CI"), ("macro_f1", "Macro-F1"), ("coverage", "覆盖率"),
            ("halluc_rate", "幻觉率"), ("json_valid", "JSON有效"), ("level_acc", "level准确"),
            ("category_acc", "类别准确"), ("self_consistency", "自一致"), ("latency_p50", "P50ms"),
            ("latency_p95", "P95ms"), ("cost_per_1k", "千条成本"), ("composite_score", "综合分")]
    lines = [f"# 多模型抽取评测报告 {run_id}", "",
             f"金标准：{len(jobs)} 个岗位（dev {sum(1 for j in jobs.values() if j['split'] == 'dev')} / "
             f"test {sum(1 for j in jobs.values() if j['split'] == 'test')}）；比较单位：岗位 × 标准技能；"
             "系统只计证据可在原文定位的提及。F1 置信区间按岗位 bootstrap 1,000 次。千条成本单位：元（单价未填为 —）。", "",
             "| " + " | ".join(c[1] for c in cols) + " |", "|" + "---|" * len(cols)]
    for r in sorted(rows, key=lambda r: (SPLITS.index(r["split"]), -(r["composite_score"] or -1), r["system"])):
        r = r | {"f1_ci": f"{fmt(r['f1_ci_low'])}–{fmt(r['f1_ci_high'])}" if r["f1_ci_low"] is not None else "—"}
        lines.append("| " + " | ".join(fmt(r[c[0]], 0 if c[0].startswith("latency") else 3) for c in cols) + " |")
    lines += ["", "综合分 = 0.5·F1 + 0.2·(1 − 幻觉率) + 0.15·成本分 + 0.15·延迟分（成本、延迟在大模型系统间 min-max 归一，越低越好）。", ""]
    for o in outs:
        fps, fns = [], []
        for jid in test_ids:
            p, g = o.pred.get(jid, {}), gs[jid]
            for k in sorted(set(p) - set(g)):
                fps.append((jid, sd.label(k), p[k].get("evidence") or ""))
            for k in sorted(set(g) - set(p)):
                fns.append((jid, g[k]["name"], g[k].get("evidence") or ""))
        rng = random.Random(SEED)
        rng.shuffle(fps)
        rng.shuffle(fns)
        lines += [f"## {o.system} 典型错例（test 集，各取 5 条）", "", "误抽（系统有、金标准无）：", ""]
        lines += [f"- `{jid}` {jobs[jid].get('job_title', '')}：**{name}** —— {ev[:60]}" for jid, name, ev in fps[:5]] or ["- 无"]
        lines += ["", "漏抽（金标准有、系统无）：", ""]
        lines += [f"- `{jid}` {jobs[jid].get('job_title', '')}：**{name}** —— {ev[:60]}" for jid, name, ev in fns[:5]] or ["- 无"]
        lines.append("")
    return "\n".join(lines)


def main() -> None:
    from jiwh.llm.skilldict import load_skill_dict
    from jiwh.llm.store import Store
    from jiwh.whio import write_jsonl

    ap = argparse.ArgumentParser()
    ap.add_argument("--dt", required=True)
    args = ap.parse_args()
    gp = eval_dir() / "gold.jsonl"
    if not gp.exists():
        print(f"金标准 {gp} 不存在。先完成：bin/llm_stage.sh gold sample --dt <dt> → "
              "bin/llm_stage.sh gold workbook --systems <系统> → 按 eval/annotation_guide.md 人工标注 → "
              "bin/llm_stage.sh gold import <xlsx>", file=sys.stderr)
        sys.exit(2)
    gold = read_lines(gp)
    if not gold:
        print(f"{gp} 为空：标注表里没有标完的岗位", file=sys.stderr)
        sys.exit(2)
    snap = {j["job_id"]: j for j in load_jobs()}
    gold = [g for g in gold if g["job_id"] in snap]
    jobs = [snap[g["job_id"]] for g in gold]
    gold_cat = {g["job_id"]: g["category"] for g in gold}
    split_ids = {"dev": [g["job_id"] for g in gold if g["split"] == "dev"],
                 "test": [g["job_id"] for g in gold if g["split"] == "test"],
                 "all": [g["job_id"] for g in gold]}

    settings = load_settings()
    sd = load_skill_dict()
    gs = gold_sets(gold, sd)
    systems = [s.strip() for s in os.environ.get("LLM_EVAL_SYSTEMS", "").split(",") if s.strip()] or settings.extract_systems
    run_id = f"E{args.dt}-{datetime.now():%H%M%S}"
    store = Store(settings.state_dir / "llm_cache.sqlite")
    try:
        singles = [run_llm(jobs, s, settings, store, sd, run_id) for s in systems]
        if os.environ.get("LLM_EVAL_REPEAT", "0") == "1":
            for o in singles:
                o.self_consistency = self_consistency(o, jobs, settings, store, sd, run_id, split_ids["dev"])
        outs = [run_r0(jobs, sd)] + singles
        if os.environ.get("LLM_EVAL_ABLATION", "0") == "1":
            outs.append(run_llm(jobs, settings.primary, settings, store, sd, run_id, label="A1",
                                prompt_name="skill_extract_zs.v1"))
        if len(singles) >= 3:
            dev_rows = [metrics(o, gs, gold_cat, split_ids["dev"] or split_ids["all"]) | {"_is_llm": True, "_o": o}
                        for o in singles]
            add_composite(dev_rows)
            top = [r["_o"] for r in sorted(dev_rows, key=lambda r: (-(r["composite_score"] or -1), r["_o"].system))[:3]]
            top.sort(key=lambda o: o.system != settings.primary)   # 主系统在前（平票取它的类别与证据），与 ground.py 一致
            outs.append(run_h2(top, jobs, settings.vote_min))
    finally:
        store.close()

    created = datetime.now().isoformat(timespec="seconds")
    rows = []
    for split in SPLITS:
        ids = split_ids[split]
        if not ids:
            continue
        block = []
        for o in outs:
            m = metrics(o, gs, gold_cat, ids)
            m.pop("_counts")
            block.append({"run_id": run_id, "system": o.system, "model": o.model, "prompt_version": o.prompt_version,
                          "split": split, **m, "created_at": created, "_is_llm": o.is_llm})
        add_composite(block)
        rows += block
    clean = [{k: v for k, v in r.items() if not k.startswith("_")} for r in rows]
    write_jsonl("stg/stg_llm_eval/part-00000.jsonl", clean)
    rep_dir = ji_home() / "run" / "eval" / run_id
    rep_dir.mkdir(parents=True, exist_ok=True)
    (rep_dir / "report.md").write_text(report(run_id, rows, outs, gs, {j["job_id"]: j for j in jobs}, sd,
                                              split_ids["test"] or split_ids["all"]),
                                       encoding="utf-8")

    print(f"===== JI-REPORT BEGIN eval_run {args.dt} =====")
    print(f"eval_run {run_id} gold={len(gold)} systems={','.join(o.system for o in outs)} report={rep_dir / 'report.md'}")
    print("system       split  n    P     R     F1    halluc json  cat   comp")
    for r in rows:
        print(f"{r['system'][:12]:<12} {r['split']:<5} {r['n_jobs']:<4} {fmt(r['precision_micro'])} {fmt(r['recall_micro'])} "
              f"{fmt(r['f1'])} {fmt(r['halluc_rate'])}  {fmt(r['json_valid'])} {fmt(r['category_acc'])} "
              f"{fmt(r['composite_score'])}")
    print("===== JI-REPORT END eval_run =====")


if __name__ == "__main__":
    from jiwh.llm.client import run_node

    run_node(main)
