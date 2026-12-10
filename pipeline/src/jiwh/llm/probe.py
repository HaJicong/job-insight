"""连通性探测：对每个供应商发一次极小的请求，核对 Key、base_url、模型名与 JSON 模式（不打印 Key）。

用法：bin/llm_stage.sh probe [dt]（探测 LLM_EXTRACT_SYSTEMS ∪ LLM_EVAL_SYSTEMS），或 --systems a,b 指定。
"""

from __future__ import annotations

import argparse
import os

from jiwh.llm.client import AbortRun, ChatClient, LlmError, mask
from jiwh.llm.config import load_settings
from jiwh.llm.parse import parse_json


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--dt")
    ap.add_argument("--systems")
    args = ap.parse_args()
    settings = load_settings()
    names = [s for s in (args.systems or "").split(",") if s] or list(dict.fromkeys(
        settings.extract_systems + [s.strip() for s in os.environ.get("LLM_EVAL_SYSTEMS", "").split(",") if s.strip()]))
    msgs = [{"role": "system", "content": "只输出 JSON。"},
            {"role": "user", "content": '把"熟悉 Python"中的技能按 {"skills":["..."]} 的 JSON 格式输出。'}]
    print("===== JI-REPORT BEGIN llm_probe =====")
    bad = 0
    for name in names:
        p = settings.provider(name)
        try:
            cli = ChatClient(p, max_retries=1)
            try:
                r = cli.chat(msgs, json_mode=True, max_tokens=60, temperature=0)
            finally:
                cli.close()
            obj, st = parse_json(r.text)
            print(f"{name}\tOK\tmodel={p.model}\tlatency_ms={r.latency_ms}\tjson={st}\t"
                  f"tokens={r.tokens_in}/{r.tokens_out}\treply={mask(r.text)[:60]!r}")
        except (AbortRun, LlmError) as exc:
            bad += 1
            print(f"{name}\tFAIL\tmodel={p.model}\t{type(exc).__name__}: {mask(str(exc))[:200]}")
    print("===== JI-REPORT END llm_probe =====")
    if bad:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
