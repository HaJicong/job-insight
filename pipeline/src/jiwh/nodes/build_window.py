"""节点 build_window：按发布月份样本量生成自适应时间窗（Plan §7 维度⑥）。

规则：早于 --start-month 的稀疏月份记为 WX（不参与趋势）；其余从早到晚合并相邻月份，
累计岗位数达到 --min-n 即切出一个窗口；末尾不足 --min-n 的月份并入前一个窗口。
输入 stg/stg_month_count；输出 stg/stg_window/part-00000.jsonl（一行一个月份）。
"""

from __future__ import annotations

import argparse
import os
import logging

from jiwh.whio import read_jsonl, write_jsonl


def build(counts: dict[str, int], start_month: str, min_n: int) -> list[dict]:
    months = sorted(counts)
    kept = [m for m in months if m >= start_month]
    windows: list[list[str]] = []
    cur: list[str] = []
    for m in kept:
        cur.append(m)
        if sum(counts[x] for x in cur) >= min_n:
            windows.append(cur)
            cur = []
    if cur:
        if windows:
            windows[-1].extend(cur)
        else:
            windows.append(cur)
    rows = [{"month": m, "window_id": "WX", "window_label": "样本稀疏（不参与趋势）", "start_month": months[0],
             "end_month": m, "n_jobs": counts[m], "sort_no": 0} for m in months if m < start_month]
    for i, w in enumerate(windows, start=1):
        label = w[0] if len(w) == 1 else f"{w[0]}～{w[-1]}"
        n = sum(counts[x] for x in w)
        rows += [{"month": m, "window_id": f"W{i}", "window_label": label, "start_month": w[0], "end_month": w[-1],
                  "n_jobs": n, "sort_no": i} for m in w]
    return rows


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--in", dest="src", default="stg/stg_month_count")
    ap.add_argument("--out", default="stg/stg_window/part-00000.jsonl")
    ap.add_argument("--start-month", default=os.environ.get("HV_window_start", "2025-07"))
    ap.add_argument("--min-n", type=int, default=int(os.environ.get("HV_min_window_n", "1500")))
    args = ap.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    counts = {r["posted_month"]: int(r["n_jobs"]) for r in read_jsonl(args.src) if r.get("posted_month")}
    if not counts:
        raise SystemExit("stg_month_count 为空")
    rows = build(counts, args.start_month, args.min_n)
    write_jsonl(args.out, rows)
    summary = sorted({(r["window_id"], r["window_label"], r["n_jobs"]) for r in rows})
    logging.info("windows: %s", summary)


if __name__ == "__main__":
    main()
