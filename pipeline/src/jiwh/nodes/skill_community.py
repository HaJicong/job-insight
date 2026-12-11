"""节点 skill_community：技能共现网络的 Louvain 社区发现与固定布局（Plan §7 维度③、§8）。

输入 stg/stg_cooccur（ads_skill.sql 写出：每个范围的共现边，带两端渗透率）
输出 stg/stg_community/part-00000.jsonl → ads_community.sql 载入 ads_skill_community
每个范围：按渗透率取前 --max-nodes 个技能，边按 lift 取前 --max-edges 条；
Louvain 以 lift 为权（seed 固定，结果可复现）；介数中心性以 1/lift 为距离；spring_layout 坐标归一到 [-1, 1]。
"""

from __future__ import annotations

import argparse
import logging
from collections import defaultdict

import networkx as nx

from jiwh.whio import read_jsonl, write_jsonl


def scope_rows(scope: str, edges: list[dict], max_nodes: int, max_edges: int, seed: int) -> list[dict]:
    pen, name = {}, {}
    for e in edges:
        pen[e["skill_a"]], pen[e["skill_b"]] = e["a_pen"], e["b_pen"]
        name[e["skill_a"]], name[e["skill_b"]] = e["a_name"], e["b_name"]
    keep = set(sorted(pen, key=lambda s: (-pen[s], s))[:max_nodes])
    chosen = sorted((e for e in edges if e["skill_a"] in keep and e["skill_b"] in keep),
                    key=lambda e: (-e["lift"], -e["pair_cnt"], e["skill_a"], e["skill_b"]))[:max_edges]
    g = nx.Graph()
    for e in chosen:
        g.add_edge(e["skill_a"], e["skill_b"], weight=float(e["lift"]), dist=1.0 / float(e["lift"]))
    if g.number_of_nodes() == 0:
        return []
    comms = sorted(nx.community.louvain_communities(g, weight="weight", seed=seed), key=lambda c: (-len(c), min(c)))
    between = nx.betweenness_centrality(g, weight="dist", normalized=True)
    pos = nx.spring_layout(g, weight="weight", seed=seed)
    span = max(max(abs(x), abs(y)) for x, y in pos.values()) or 1.0
    rows = []
    for cid, members in enumerate(comms, start=1):
        top = sorted(members, key=lambda s: (-pen[s], s))[:3]
        label = "/".join(name[s] for s in top)
        for s in members:
            rows.append({
                "scope_category": scope, "skill_id": s, "skill_name": name[s], "community_id": cid,
                "community_label": label, "degree": g.degree(s),
                "weighted_degree": round(g.degree(s, weight="weight"), 4), "betweenness": round(between[s], 6),
                "x": round(pos[s][0] / span, 4), "y": round(pos[s][1] / span, 4),
            })
    return rows


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--in", dest="src", default="stg/stg_cooccur")
    ap.add_argument("--out", default="stg/stg_community/part-00000.jsonl")
    ap.add_argument("--max-nodes", type=int, default=120)
    ap.add_argument("--max-edges", type=int, default=400)
    ap.add_argument("--seed", type=int, default=42)
    args = ap.parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    by_scope: dict[str, list[dict]] = defaultdict(list)
    for e in read_jsonl(args.src):
        by_scope[e["scope_category"]].append(e)
    rows = []
    for scope in sorted(by_scope):
        part = scope_rows(scope, by_scope[scope], args.max_nodes, args.max_edges, args.seed)
        rows += part
        logging.info("scope=%s nodes=%d communities=%d", scope, len(part), len({r["community_id"] for r in part}))
    write_jsonl(args.out, rows)


if __name__ == "__main__":
    main()
