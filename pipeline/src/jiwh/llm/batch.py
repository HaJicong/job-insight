"""批量调用：缓存命中直接复用，未命中的按供应商限流并发调用，结果由主线程写入 SQLite（断点续传）。

抽取、去重/归类建议、评测、Text2SQL 评测共用这一个入口。
"""

from __future__ import annotations

import logging
import time
from collections.abc import Sequence
from concurrent.futures import FIRST_COMPLETED, Future, ThreadPoolExecutor, wait
from dataclasses import dataclass

from jiwh.llm.client import AbortRun, ChatClient, LlmError
from jiwh.llm.config import Provider
from jiwh.llm.store import CacheRow, Store

log = logging.getLogger(__name__)


@dataclass
class Call:
    input_key: str
    messages: list[dict[str, str]]


@dataclass
class BatchStats:
    total: int = 0
    cached: int = 0
    called: int = 0
    failed: int = 0
    skipped: int = 0         # 之前已失败且尝试次数用尽，本次不再调用
    tokens_in: int = 0
    tokens_out: int = 0

    def line(self) -> str:
        return (f"total={self.total} cached={self.cached} called={self.called} failed={self.failed} "
                f"skipped={self.skipped} tokens_in={self.tokens_in} tokens_out={self.tokens_out}")


def run_calls(calls: Sequence[Call], *, provider: Provider, store: Store, prompt_version: str, run_id: str,
              json_mode: bool, max_tokens: int, temperature: float | None, max_attempts: int,
              daily_token_limit: int, client: ChatClient | None = None) -> tuple[dict[str, CacheRow], BatchStats]:
    """返回 {input_key: CacheRow}（含本次新调用与历史缓存）与统计。

    - 已有 status=ok 的缓存直接复用；status=error 且 attempts ≥ max_attempts 的不再调用（skipped）；
    - 每完成 50 次调用提交一次事务，进程被杀也最多丢 50 条；
    - 当日 token 超过 daily_token_limit 时停止提交新调用并抛 AbortRun（失控保护）。
    """
    stats = BatchStats(total=len(calls))
    uniq = list({c.input_key: c for c in calls}.values())
    cached = store.get_many(c.input_key for c in uniq)
    todo: list[Call] = []
    for c in uniq:
        row = cached.get(c.input_key)
        if row and row.status == "ok":
            stats.cached += 1
        elif row and row.attempts >= max_attempts:
            stats.skipped += 1
        else:
            todo.append(c)
    log.info("%s：%d 条唯一输入，缓存命中 %d，待调用 %d，跳过 %d", provider.name, len(uniq), stats.cached, len(todo),
             stats.skipped)
    if not todo:
        return cached, stats

    own = client is None
    cli = client or ChatClient(provider)
    used = store.tokens_today()
    t0 = time.monotonic()
    try:
        with ThreadPoolExecutor(max_workers=max(1, provider.concurrency)) as pool:
            pending: dict[Future, Call] = {}
            queue = iter(todo)
            aborted: AbortRun | None = None

            def submit_next() -> None:
                if aborted is not None:
                    return
                c = next(queue, None)
                if c is not None:
                    pending[pool.submit(cli.chat, c.messages, json_mode=json_mode, max_tokens=max_tokens,
                                        temperature=temperature)] = c

            for _ in range(max(1, provider.concurrency) * 2):
                submit_next()
            done_n = 0
            while pending:
                done, _ = wait(list(pending), return_when=FIRST_COMPLETED)
                for fut in done:
                    c = pending.pop(fut)
                    try:
                        res = fut.result()
                    except AbortRun as exc:
                        aborted = aborted or exc
                        continue
                    except LlmError as exc:
                        store.put_error(c.input_key, system=provider.name, model_id=provider.model,
                                        prompt_version=prompt_version, error=f"{exc.kind}: {exc}", run_id=run_id)
                        stats.failed += 1
                        log.warning("调用失败 %s %s：%s", provider.name, c.input_key[:12], exc)
                    else:
                        store.put_ok(c.input_key, system=provider.name, model_id=provider.model,
                                     prompt_version=prompt_version, raw_output=res.text, tokens_in=res.tokens_in,
                                     tokens_out=res.tokens_out, cache_hit_tokens=res.cache_hit_tokens,
                                     latency_ms=res.latency_ms, run_id=run_id)
                        stats.called += 1
                        stats.tokens_in += res.tokens_in
                        stats.tokens_out += res.tokens_out
                        used += res.tokens_in + res.tokens_out
                        if used > daily_token_limit and aborted is None:
                            aborted = AbortRun(f"当日 token {used} 超过上限 LLM_DAILY_TOKEN_LIMIT={daily_token_limit}")
                    done_n += 1
                    if done_n % 50 == 0:
                        store.commit()
                        rate = done_n / max(time.monotonic() - t0, 1e-6)
                        log.info("%s：%d/%d（%.1f 次/秒）", provider.name, done_n, len(todo), rate)
                    submit_next()
            store.commit()
            if aborted is not None:
                raise aborted
    finally:
        store.commit()
        if own:
            cli.close()
    return store.get_many(c.input_key for c in uniq), stats
