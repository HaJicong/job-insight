"""节点 llm_extract：stg_llm_input → T1 抽取 → ods_llm_extract_raw（dt, model 分区，JSON Lines，不可变原始输出）。

- 每个配置的系统（LLM_EXTRACT_SYSTEMS，逗号分隔）各跑一遍；同一输入文本只调用一次（缓存键见 store.py）；
- 中途失败或被杀：已完成的调用都在 SQLite 缓存里，重跑即从断点继续，不重复计费；
- 一个系统最终失败的唯一输入占比超过 LLM_MAX_FAIL_RATE 时，先照常写出 ODS（失败行 parse_status=error），再以退出码 1 失败。
"""

from __future__ import annotations

import argparse
import logging
import sys
from dataclasses import dataclass
from datetime import datetime
from typing import Any

from jiwh.llm.batch import BatchStats, Call, run_calls
from jiwh.llm.config import Settings, load_settings
from jiwh.llm.parse import parse_json
from jiwh.llm.prompts import DomainPack, PromptTemplate, load_pack, load_prompt
from jiwh.llm.store import CacheRow, Store, input_key
from jiwh.llm.textprep import extract_vars, norm_input

log = logging.getLogger("jiwh.llm.extract")


@dataclass
class SystemRun:
    system: str
    prompt: PromptTemplate
    key_of_job: dict[str, str]          # job_id → input_key
    rows: dict[str, CacheRow]           # input_key → 缓存行（含历史结果）
    stats: BatchStats
    run_id: str


def job_key(row: dict[str, Any], *, model_id: str, prompt: PromptTemplate, pack: DomainPack, repeat: int = 0) -> str:
    return input_key(model_id, prompt.name, prompt.sha(pack), norm_input(extract_vars(row)), repeat)


def run_system(rows: list[dict[str, Any]], system: str, settings: Settings, store: Store, run_id: str, *,
               prompt_name: str | None = None, repeat: int = 0) -> SystemRun:
    """对一批岗位跑一个系统（供应商 + 提示词）。评测脚本也直接调用它，与批处理共享缓存。"""
    provider = settings.provider(system)
    prompt = load_prompt(prompt_name or settings.extract_prompt)
    pack = load_pack(settings.domain)
    key_of_job: dict[str, str] = {}
    calls: dict[str, Call] = {}
    for row in rows:
        k = job_key(row, model_id=provider.model, prompt=prompt, pack=pack, repeat=repeat)
        key_of_job[row["job_id"]] = k
        if k not in calls:
            calls[k] = Call(k, prompt.messages(extract_vars(row), pack))
    cache, stats = run_calls(list(calls.values()), provider=provider, store=store, prompt_version=prompt.name,
                             run_id=run_id, json_mode=prompt.json_mode, max_tokens=prompt.max_tokens,
                             temperature=prompt.temperature, max_attempts=settings.max_attempts,
                             daily_token_limit=settings.daily_token_limit)
    return SystemRun(system, prompt, key_of_job, cache, stats, run_id)


def ods_rows(run: SystemRun, rows: list[dict[str, Any]], model_id: str) -> list[dict[str, Any]]:
    """一个唯一输入一行；代表岗位取该输入的第一条岗位。"""
    out: dict[str, dict[str, Any]] = {}
    for row in rows:
        k = run.key_of_job[row["job_id"]]
        if k in out:
            continue
        c = run.rows.get(k)
        ok = c is not None and c.status == "ok"
        out[k] = {
            "input_key": k, "content_hash": row.get("content_hash"), "job_id": row["job_id"],
            "prompt_version": run.prompt.name, "run_id": c.run_id if c else run.run_id, "model_id": model_id,
            "raw_output": c.raw_output if ok else None,
            "parse_status": parse_json(c.raw_output)[1] if ok else "error",
            "tokens_in": c.tokens_in if ok else 0, "tokens_out": c.tokens_out if ok else 0,
            "latency_ms": c.latency_ms if ok else 0,
            "cached": int(bool(ok and c.run_id != run.run_id)),
            "created_at": c.created_at if c else None,
        }
    return list(out.values())


def main() -> None:
    from jiwh.whio import read_jsonl, write_jsonl

    ap = argparse.ArgumentParser()
    ap.add_argument("--dt", required=True)
    args = ap.parse_args()
    settings = load_settings()
    rows = list(read_jsonl("stg/stg_llm_input"))
    if not rows:
        raise SystemExit("stg_llm_input 为空：先运行 llm_input 节点")
    store = Store(settings.state_dir / "llm_cache.sqlite")
    failed_systems = []
    try:
        for system in settings.extract_systems:
            run_id = f"X{args.dt}-{system}-{datetime.now():%H%M%S}"
            run = run_system(rows, system, settings, store, run_id)
            provider = settings.provider(system)
            recs = ods_rows(run, rows, provider.model)
            n = write_jsonl(f"ods/ods_llm_extract_raw/dt={args.dt}/model={system}/part-00000.jsonl", recs)
            bad = sum(1 for r in recs if r["parse_status"] == "error")
            log.info("%s：%s；写出 ODS %d 行，失败 %d", system, run.stats.line(), n, bad)
            print(f"llm_extract {system} jobs={len(rows)} inputs={n} cached={run.stats.cached} called={run.stats.called} "
                  f"failed={bad} tokens_in={run.stats.tokens_in} tokens_out={run.stats.tokens_out}")
            if n and bad / n > settings.max_fail_rate:
                failed_systems.append(f"{system}（{bad}/{n}）")
    finally:
        store.close()
    if failed_systems:
        print(f"失败占比超过 LLM_MAX_FAIL_RATE={settings.max_fail_rate}：{', '.join(failed_systems)}；重跑本节点即续传",
              file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    from jiwh.llm.client import run_node

    run_node(main)
