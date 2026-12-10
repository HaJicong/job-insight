"""不经 Azkaban 按 .flow 文件跑一条 Flow：Agent 侧 mini-Hive 验证用，也是虚拟机上 Azkaban 不可用时的应急入口。

读取 azkaban/<flow>.flow（Flow 2.0 YAML），按依赖拓扑顺序串行执行各节点的 command（与 Azkaban 一样不经 shell，
按空白切分参数），替换 ${dt}、${ji_home} 与 ${azkaban.flow.start.*}；节点失败立即停止。
用法：python -m jiwh.tools.flow_local azkaban/jobinsight_main.flow [--dt 2026-12-14] [--from 节点] [--only a,b] [--dry-run]
"""

from __future__ import annotations

import argparse
import datetime as dt_
import os
import re
import shlex
import subprocess
import sys
import time
from pathlib import Path

import yaml


def topo(nodes: list[dict]) -> list[dict]:
    by_name = {n["name"]: n for n in nodes}
    done: list[str] = []
    pending = [n["name"] for n in nodes]
    while pending:
        ready = [n for n in pending if all(d in done for d in by_name[n].get("dependsOn", []))]
        if not ready:
            raise SystemExit(f"依赖成环或引用了不存在的节点：{pending}")
        done.append(ready[0])
        pending.remove(ready[0])
    return [by_name[n] for n in done]


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("flow", type=Path)
    ap.add_argument("--dt")
    ap.add_argument("--from", dest="start")
    ap.add_argument("--only")
    ap.add_argument("--dry-run", action="store_true")
    args = ap.parse_args()
    spec = yaml.safe_load(args.flow.read_text(encoding="utf-8"))
    repo = Path(os.environ.get("JI_HOME") or args.flow.resolve().parent.parent)
    today = dt_.date.today()
    params = {k: str(v) for k, v in (spec.get("config") or {}).items()}
    params.update({"azkaban.flow.start.year": f"{today.year:04d}", "azkaban.flow.start.month": f"{today.month:02d}",
                   "azkaban.flow.start.day": f"{today.day:02d}", "ji_home": str(repo)})
    if args.dt:
        params["dt"] = args.dt
    subst = lambda s: re.sub(r"\$\{([\w.]+)\}", lambda m: subst(params[m.group(1)]), s)
    order = topo(spec["nodes"])
    names = [n["name"] for n in order]
    if args.start:
        order = order[names.index(args.start):]
    if args.only:
        keep = set(args.only.split(","))
        order = [n for n in order if n["name"] in keep]
    for n in order:
        cmd = shlex.split(subst(n["config"]["command"]))
        print(f"[flow_local] {n['name']}: {' '.join(cmd)}", file=sys.stderr, flush=True)
        if args.dry_run:
            continue
        t0 = time.time()
        rc = subprocess.run(cmd, cwd=repo).returncode
        print(f"[flow_local] {n['name']} rc={rc} {time.time() - t0:.0f}s", file=sys.stderr, flush=True)
        if rc:
            raise SystemExit(f"节点 {n['name']} 失败（rc={rc}），修复后用 --from {n['name']} 续跑")


if __name__ == "__main__":
    main()
