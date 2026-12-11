"""把 datax/*.json 模板渲染成可运行的 DataX 任务：填入批次参数与 cnf 里的连接信息。

模板里用 ${name} 占位；连接信息来自 cnf 的 [client] 段：${jdbcUrl}、${username}、${password}。
口令只从 cnf 读，渲染结果写到调用方给的 600 权限临时文件，运行完即删（见 bin/ingest_ods.sh）。
用法：python -m jiwh.tools.datax_render --template datax/ingest_job_raw.json --cnf <my.cnf> --set dt=2026-12-14 --set wh=/jobinsight/wh ...
"""

from __future__ import annotations

import argparse
import json
import string
import sys
from pathlib import Path

from jiwh.tools.gen_export import read_cnf


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--template", type=Path, required=True)
    ap.add_argument("--cnf", type=Path, required=True)
    ap.add_argument("--set", action="append", default=[], metavar="KEY=VALUE")
    args = ap.parse_args()
    cnf = read_cnf(args.cnf)
    values = {
        "jdbcUrl": f"jdbc:mysql://{cnf['host'] or '127.0.0.1'}:{cnf['port'] or '3306'}/{cnf['database']}"
                   "?useUnicode=true&characterEncoding=utf8&useSSL=false",
        "username": cnf["user"],
        "password": cnf["password"],
    }
    for kv in args.set:
        key, _, value = kv.partition("=")
        values[key] = value
    escaped = {k: json.dumps(v, ensure_ascii=False)[1:-1] for k, v in values.items()}  # 值放进 JSON 字符串里要转义
    text = string.Template(args.template.read_text(encoding="utf-8")).substitute(escaped)
    json.loads(text)  # 渲染结果必须仍是合法 JSON
    sys.stdout.write(text)


if __name__ == "__main__":
    main()
