"""金标准集工具：抽样 → 生成标注表（xlsx）→ 导入标注结果。

bin/llm_stage.sh gold sample   --dt <dt> [--n 100 --dev 30 --seed 20261214] [--force]
bin/llm_stage.sh gold workbook --systems a,b,c [--out 路径]
bin/llm_stage.sh gold import   <标注好的 xlsx>
bin/llm_stage.sh gold agree    <第一次 xlsx> <复标 xlsx>     （标注自一致性）

文件都在 EVAL_DIR（缺省 $JI_HOME/eval/gold）：
- gold_jobs.jsonl  岗位快照（stg_llm_input 字段 + split + 规则基线 R0 的提及），金标准不随后续批次变化；
- gold_ids.csv     抽样名单（job_id, split, 类别, 长度三分位）；
- annotate_*.xlsx  标注表：各系统输出取并集、隐去来源、打乱顺序；
- gold.jsonl       导入后的金标准：{job_id, split, category, skills:[{name, level, key, evidence}], rejected:[key]}。
"""

from __future__ import annotations

import argparse
import csv
import json
import os
import random
import sys
from collections import Counter, defaultdict
from datetime import datetime
from pathlib import Path
from typing import Any

from jiwh.llm.config import ji_home
from jiwh.llm.skilldict import SkillDict
from jiwh.llm.textprep import source_text
from jiwh.normkey import norm_key

OK_MARKS = {"✓", "√", "v", "V", "y", "Y", "对", "1"}
NO_MARKS = {"✗", "×", "x", "X", "n", "N", "错", "0"}
ADD_MARKS = {"+", "＋"}
BLANK_ROWS = 3


def eval_dir() -> Path:
    return Path(os.environ.get("EVAL_DIR", "").strip() or ji_home() / "eval" / "gold")


def read_lines(path: Path) -> list[dict[str, Any]]:
    with path.open(encoding="utf-8") as f:
        return [json.loads(line) for line in f if line.strip()]


def write_lines(path: Path, rows: list[dict[str, Any]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    with tmp.open("w", encoding="utf-8") as f:
        for r in rows:
            f.write(json.dumps(r, ensure_ascii=False) + "\n")
    os.replace(tmp, path)


def load_jobs() -> list[dict[str, Any]]:
    p = eval_dir() / "gold_jobs.jsonl"
    if not p.exists():
        raise SystemExit(f"{p} 不存在：先运行 bin/llm_stage.sh gold sample --dt <dt>")
    return read_lines(p)


def canon_of_name(sd: SkillDict, name: str) -> str | None:
    """金标准写法 → 比较键；词典别名未覆盖、但与标准技能名同形时也折叠到该技能。"""
    c = sd.canonical(name)
    if c and c.startswith("nk:") and norm_key(name) in sd.by_name:
        return sd.by_name[norm_key(name)]
    return c


def r0_canon(sd: SkillDict, key: str) -> str | None:
    status, sid, _ = sd.lookup(key)
    if status == "matched":
        return sid
    return f"nk:{key}" if status == "unmatched" and key else None


# ---------------- sample ----------------

def allocate(avail: dict[str, int], n: int, floor: int = 5) -> dict[str, int]:
    """按比例分配名额：每类先给 min(可用数, floor)，余额按剩余可用数比例（最大余数法）分配。"""
    take = {c: min(a, floor) for c, a in avail.items()}
    left = n - sum(take.values())
    if left < 0:
        raise SystemExit(f"--n {n} 小于各类保底名额之和 {sum(take.values())}")
    room = {c: avail[c] - take[c] for c in avail}
    total = sum(room.values())
    if total == 0 or left == 0:
        return take
    left = min(left, total)
    quota = {c: left * room[c] / total for c in avail}
    for c in avail:
        take[c] += int(quota[c])
    rest = left - sum(int(q) for q in quota.values())
    for c in sorted(avail, key=lambda c: (-(quota[c] - int(quota[c])), c))[:rest]:
        take[c] += 1
    return take


def cmd_sample(args: argparse.Namespace) -> None:
    from jiwh.whio import read_jsonl

    out = eval_dir() / "gold_jobs.jsonl"
    if out.exists() and not args.force:
        raise SystemExit(f"{out} 已存在（可能已有标注依赖它）；确认要重抽请加 --force")
    rows = [r for r in read_jsonl("stg/stg_llm_input") if r.get("job_id")]
    if len(rows) < args.n:
        raise SystemExit(f"stg_llm_input 只有 {len(rows)} 条，少于 --n {args.n}")
    r0: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for m in read_jsonl("stg/stg_skill_mention"):
        if m.get("extract_method") == "rule":
            r0[m["job_id"]].append({k: m.get(k) for k in ("skill_raw", "norm_key", "level", "evidence", "grounded")})
    rng = random.Random(args.seed)
    by_cat: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for r in sorted(rows, key=lambda r: r["job_id"]):
        by_cat[r.get("job_category") or "other"].append(r)
    quota = allocate({c: len(v) for c, v in by_cat.items()}, args.n)
    picked: dict[str, list[tuple[dict[str, Any], int]]] = {}
    for cat, items in by_cat.items():
        items = sorted(items, key=lambda r: (len(source_text(r)), r["job_id"]))
        k = len(items)
        tertiles = [items[i * k // 3:(i + 1) * k // 3] for i in range(3)]
        for t in tertiles:
            rng.shuffle(t)
        chosen: list[tuple[dict[str, Any], int]] = []
        i = 0
        while len(chosen) < quota[cat]:
            t = i % 3
            if tertiles[t]:
                chosen.append((tertiles[t].pop(), t + 1))
            i += 1
        picked[cat] = chosen
    # dev 在各类间轮流取，保证 dev 覆盖多数类别
    order: list[tuple[dict[str, Any], int, str]] = []
    queues = {c: list(v) for c, v in sorted(picked.items())}
    for q in queues.values():
        rng.shuffle(q)
    while any(queues.values()):
        for c in sorted(queues):
            if queues[c]:
                r, t = queues[c].pop()
                order.append((r, t, c))
    snap, ids = [], []
    for i, (r, t, c) in enumerate(order):
        split = "dev" if i < args.dev else "test"
        snap.append(r | {"split": split, "tertile": t, "r0": r0.get(r["job_id"], [])})
        ids.append({"job_id": r["job_id"], "split": split, "job_category": c, "len_tertile": t})
    write_lines(out, snap)
    with (eval_dir() / "gold_ids.csv").open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=["job_id", "split", "job_category", "len_tertile"])
        w.writeheader()
        w.writerows(ids)
    cats = Counter(x["job_category"] for x in ids)
    print(f"gold sample dt={args.dt} n={len(snap)} dev={sum(1 for x in ids if x['split'] == 'dev')} "
          f"test={sum(1 for x in ids if x['split'] == 'test')} seed={args.seed} → {out}")
    print("按类别：" + "，".join(f"{c} {n}" for c, n in sorted(cats.items())))


# ---------------- workbook ----------------

def _clean_cell(s: Any) -> str:
    from openpyxl.cell.cell import ILLEGAL_CHARACTERS_RE
    return ILLEGAL_CHARACTERS_RE.sub("", str(s or ""))


def predictions(jobs: list[dict[str, Any]], systems: list[str]) -> dict[str, dict[str, list[dict[str, Any]]]]:
    """job_id → canon → 各系统（含 R0）的提及列表。供标注表取并集。"""
    from jiwh.llm.config import load_settings
    from jiwh.llm.extract import run_system
    from jiwh.llm.ground import ground_one
    from jiwh.llm.prompts import load_pack
    from jiwh.llm.skilldict import load_skill_dict
    from jiwh.llm.store import Store

    settings = load_settings()
    sd = load_skill_dict()
    pack = load_pack(settings.domain)
    out: dict[str, dict[str, list[dict[str, Any]]]] = defaultdict(lambda: defaultdict(list))
    for j in jobs:
        for m in j.get("r0") or []:
            c = r0_canon(sd, m.get("norm_key") or "")
            if c and m.get("grounded"):
                out[j["job_id"]][c].append({"name": sd.label(c) if not c.startswith("nk:") else m["skill_raw"],
                                            "level": m.get("level") or "required", "evidence": m.get("evidence") or "",
                                            "grounded": 1})
    store = Store(settings.state_dir / "llm_cache.sqlite")
    try:
        for system in systems:
            run = run_system(jobs, system, settings, store, f"G{datetime.now():%Y%m%d-%H%M%S}-{system}")
            for j in jobs:
                c = run.rows.get(run.key_of_job[j["job_id"]])
                g = ground_one(c.raw_output if c and c.status == "ok" else None, j, pack, sd)
                for m in g.mentions:
                    if m["canon"] and m["grounded"]:
                        name = sd.label(m["canon"]) if not m["canon"].startswith("nk:") else m["name"]
                        out[j["job_id"]][m["canon"]].append({"name": name, "level": m["level"],
                                                             "evidence": m["evidence"], "grounded": 1})
    finally:
        store.close()
    return out


def cmd_workbook(args: argparse.Namespace) -> None:
    from openpyxl import Workbook
    from openpyxl.styles import Alignment, Font, PatternFill
    from openpyxl.worksheet.datavalidation import DataValidation

    from jiwh.llm.prompts import load_pack

    jobs = load_jobs()
    systems = [s.strip() for s in args.systems.split(",") if s.strip()]
    preds = predictions(jobs, systems)
    pack = load_pack(os.environ.get("LLM_DOMAIN", "").strip() or "it")
    cats = pack.meta["_categories"]
    rng = random.Random(args.seed)
    order = list(jobs)
    rng.shuffle(order)

    wb = Workbook()
    ws0 = wb.active
    ws0.title = "说明"
    notes = [
        "标注规范见仓库 eval/annotation_guide.md，先读再标。",
        "「岗位」表：读全文，在「人工类别」列下拉选 1 个类别编码（按实际工作内容判断）。",
        "「技能」表：每行是某个系统抽出的一个技能（来源已隐去、顺序已打乱）。",
        "  判定：✓ = JD 确实要求该技能；✗ = 不是技能、或 JD 没有要求、或写法错到认不出。",
        "  level：required / preferred，已按多数系统预填，错了就改。",
        "  漏抽：在该岗位下方空白行写技能名、选 level、判定填 +（可从原文复制证据到「原文证据」列）。",
        "  key 列是系统内部比较键，不要改；新增行留空。",
        "全部岗位的类别与每一行判定都填完，导入时才会计入；没标完的岗位会被列出并跳过。",
        "类别编码：",
    ] + [f"  {code}：{v['name']}" for code, v in cats.items()]
    for i, line in enumerate(notes, 1):
        ws0.cell(i, 1, line)
    ws0.column_dimensions["A"].width = 100

    head = Font(bold=True)
    fill = PatternFill("solid", fgColor="DDEBF7")
    wrap = Alignment(wrap_text=True, vertical="top")

    ws1 = wb.create_sheet("岗位")
    ws1.append(["job_id", "标题", "岗位全文", "人工类别", "备注"])
    dv_cat = DataValidation(type="list", formula1='"' + ",".join(cats) + '"', allow_blank=True)
    ws1.add_data_validation(dv_cat)
    for j in order:
        ws1.append([j["job_id"], _clean_cell(j.get("job_title")), _clean_cell(source_text(j)), None, None])
        r = ws1.max_row
        dv_cat.add(f"D{r}")
        ws1.cell(r, 3).alignment = wrap
    for col, w in zip("ABCDE", (26, 24, 90, 24, 20)):
        ws1.column_dimensions[col].width = w

    ws2 = wb.create_sheet("技能")
    ws2.append(["job_id", "标题", "技能", "原文证据", "判定", "level", "备注", "key"])
    dv_v = DataValidation(type="list", formula1='"✓,✗,+"', allow_blank=True)
    dv_l = DataValidation(type="list", formula1='"required,preferred"', allow_blank=True)
    ws2.add_data_validation(dv_v)
    ws2.add_data_validation(dv_l)
    n_rows = 0
    for j in order:
        items = list(preds.get(j["job_id"], {}).items())
        rng.shuffle(items)
        for canon, ms in items:
            levels = Counter(m["level"] for m in ms)
            level = "required" if levels["required"] >= levels["preferred"] else "preferred"
            ev = max((m["evidence"] for m in ms), key=len)
            ws2.append([j["job_id"], _clean_cell(j.get("job_title")), _clean_cell(ms[0]["name"]), _clean_cell(ev),
                        None, level, None, canon])
            n_rows += 1
        for _ in range(BLANK_ROWS):
            ws2.append([j["job_id"], _clean_cell(j.get("job_title")), None, None, None, None, None, None])
    for r in range(2, ws2.max_row + 1):
        dv_v.add(f"E{r}")
        dv_l.add(f"F{r}")
        ws2.cell(r, 4).alignment = wrap
    for col, w in zip("ABCDEFGH", (26, 20, 22, 50, 8, 12, 16, 18)):
        ws2.column_dimensions[col].width = w
    ws2.column_dimensions["H"].hidden = True
    for ws in (ws1, ws2):
        for c in ws[1]:
            c.font, c.fill = head, fill
        ws.freeze_panes = "A2"

    out = Path(args.out) if args.out else eval_dir() / f"annotate_{datetime.now():%Y%m%d_%H%M}.xlsx"
    out.parent.mkdir(parents=True, exist_ok=True)
    wb.save(out)
    print(f"gold workbook jobs={len(order)} candidate_rows={n_rows} systems={','.join(['R0'] + systems)} → {out}")


# ---------------- import ----------------

def read_annotations(xlsx: str) -> tuple[list[dict[str, Any]], list[str], dict[str, list[str]]]:
    """读标注表 → (已完成岗位的金标准行, 未完成 job_id, 问题说明)。"""
    from openpyxl import load_workbook

    from jiwh.llm.prompts import load_pack

    jobs = {j["job_id"]: j for j in load_jobs()}
    pack = load_pack(os.environ.get("LLM_DOMAIN", "").strip() or "it")
    codes = set(pack.category_codes)
    wb = load_workbook(xlsx, read_only=True)
    cats: dict[str, str] = {}
    for row in wb["岗位"].iter_rows(min_row=2, values_only=True):
        jid, cat = (row[0] or "").strip(), (row[3] or "").strip() if row[3] else ""
        if jid:
            cats[jid] = cat
    problems: dict[str, list[str]] = defaultdict(list)
    skills: dict[str, list[dict[str, Any]]] = defaultdict(list)
    rejected: dict[str, list[str]] = defaultdict(list)
    for i, row in enumerate(wb["技能"].iter_rows(min_row=2, values_only=True), start=2):
        jid = (row[0] or "").strip()
        name = str(row[2] or "").strip()
        verdict = str(row[4] or "").strip()
        level = str(row[5] or "").strip().lower() or "required"
        key = str(row[7] or "").strip() if len(row) > 7 else ""
        if not jid or (not name and not verdict):
            continue
        if jid not in jobs:
            problems[jid].append(f"第 {i} 行：job_id 不在 gold_jobs.jsonl")
            continue
        if not name:
            problems[jid].append(f"第 {i} 行：有判定但没有技能名")
        elif verdict in OK_MARKS or verdict in ADD_MARKS:
            if verdict in ADD_MARKS and key:
                problems[jid].append(f"第 {i} 行：+ 只用于空白行补漏，候选行请用 ✓/✗")
                continue
            skills[jid].append({"name": name, "level": level if level in ("required", "preferred") else "required",
                                "key": key, "evidence": str(row[3] or "").strip(), "added": verdict in ADD_MARKS})
        elif verdict in NO_MARKS:
            if key:
                rejected[jid].append(key)
        else:
            problems[jid].append(f"第 {i} 行：判定为空或无法识别（{verdict or '空'}）")
    out, skipped = [], []
    for jid, j in jobs.items():
        cat = cats.get(jid, "")
        if cat not in codes:
            problems[jid].append(f"人工类别为空或不是合法编码（{cat or '空'}）")
        if problems.get(jid):
            skipped.append(jid)
            continue
        out.append({"job_id": jid, "split": j["split"], "category": cat, "skills": skills.get(jid, []),
                    "rejected": rejected.get(jid, [])})
    return out, skipped, problems


def cmd_import(args: argparse.Namespace) -> None:
    out, skipped, problems = read_annotations(args.xlsx)
    n_jobs = len(out) + len(skipped)
    write_lines(eval_dir() / "gold.jsonl", out)
    for jid in skipped[:30]:
        print(f"  未完成 {jid}：{'；'.join(problems[jid][:3])}", file=sys.stderr)
    if len(skipped) > 30:
        print(f"  ……另有 {len(skipped) - 30} 个岗位未完成", file=sys.stderr)
    n_sk = sum(len(o["skills"]) for o in out)
    n_add = sum(1 for o in out for s in o["skills"] if s["added"])
    print(f"gold import jobs={len(out)}/{n_jobs} skipped={len(skipped)} skills={n_sk} added={n_add} "
          f"rejected={sum(len(o['rejected']) for o in out)} → {eval_dir() / 'gold.jsonl'}")


def cmd_agree(args: argparse.Namespace) -> None:
    """标注自一致性：同一批岗位两次标注的技能集合 Jaccard 均值（只比两次都标完的岗位）与类别一致率。"""
    from jiwh.llm.skilldict import load_skill_dict

    sd = load_skill_dict(prefer_warehouse=False)
    a, _, _ = read_annotations(args.first)
    b, _, _ = read_annotations(args.second)
    bm = {g["job_id"]: g for g in b}

    def keys(g: dict[str, Any]) -> set[str]:
        return {k for k in (s.get("key") or canon_of_name(sd, s["name"]) for s in g["skills"]) if k}

    js, cat_same = [], 0
    for g in a:
        if g["job_id"] not in bm or not any(s for s in [g["skills"], bm[g["job_id"]]["skills"]]):
            continue
        x, y = keys(g), keys(bm[g["job_id"]])
        js.append(len(x & y) / len(x | y) if x | y else 1.0)
        cat_same += int(g["category"] == bm[g["job_id"]]["category"])
    if not js:
        raise SystemExit("两份标注表没有共同标完的岗位")
    mean = sum(js) / len(js)
    print(f"gold agree jobs={len(js)} skill_jaccard={mean:.3f} category_agree={cat_same / len(js):.3f} "
          f"{'稳定（≥ 0.9）' if mean >= 0.9 else '低于 0.9：把分歧点补进 eval/annotation_guide.md 后再标'}")


def main() -> None:
    ap = argparse.ArgumentParser(prog="bin/llm_stage.sh gold")
    sub = ap.add_subparsers(dest="cmd", required=True)
    s = sub.add_parser("sample", help="分层抽样并快照岗位")
    s.add_argument("--dt", required=True)
    s.add_argument("--n", type=int, default=100)
    s.add_argument("--dev", type=int, default=30)
    s.add_argument("--seed", type=int, default=20261214)
    s.add_argument("--force", action="store_true")
    w = sub.add_parser("workbook", help="跑各系统并生成标注表")
    w.add_argument("--systems", required=True, help="供应商名，逗号分隔（R0 自动加入）")
    w.add_argument("--out")
    w.add_argument("--seed", type=int, default=20261214)
    i = sub.add_parser("import", help="导入标注好的 xlsx")
    i.add_argument("xlsx")
    g = sub.add_parser("agree", help="两次标注的自一致性（30 条间隔 2 天复标）")
    g.add_argument("first")
    g.add_argument("second")
    args = ap.parse_args()
    {"sample": cmd_sample, "workbook": cmd_workbook, "import": cmd_import, "agree": cmd_agree}[args.cmd](args)


if __name__ == "__main__":
    from jiwh.llm.client import run_node

    run_node(main)
