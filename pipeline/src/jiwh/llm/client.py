"""OpenAI 兼容 Chat Completions 客户端：限流（并发上限 + 令牌桶 QPS）、指数退避加抖动、熔断、脱敏。

四家供应商（星火 HTTP、DeepSeek、DashScope 兼容模式、MiMo）都走 POST {base_url}/chat/completions + Bearer，
差异只在 conf/llm_providers.yaml 的 model / json_mode / extra。
"""

from __future__ import annotations

import logging
import random
import re
import threading
import time
from dataclasses import dataclass
from typing import Any

import httpx

from jiwh.llm.config import Provider

log = logging.getLogger(__name__)

# 日志与错误信息脱敏：Bearer 头、常见 Key 前缀（sk-、tp-、Key 形态的长串）
_SECRET_RES = [
    re.compile(r"(?i)(bearer\s+)[A-Za-z0-9._\-:]{8,}"),
    re.compile(r"\b(sk|tp|ak)-[A-Za-z0-9_\-]{8,}"),
    re.compile(r"(?i)(api[_-]?key|apipassword|authorization)([\"'\s:=]+)[^\s\"',}]{6,}"),
]


def mask(text: str | None) -> str:
    s = text or ""
    s = _SECRET_RES[0].sub(r"\1***", s)
    s = _SECRET_RES[1].sub(r"\1-***", s)
    return _SECRET_RES[2].sub(r"\1\2***", s)


class LlmError(Exception):
    """kind: auth / bad_request / rate / server / timeout / network / empty。retryable 决定是否退避重试。"""

    def __init__(self, kind: str, message: str, retryable: bool) -> None:
        super().__init__(mask(message))
        self.kind = kind
        self.retryable = retryable


class AbortRun(Exception):
    """不可恢复（鉴权失败、熔断反复触发）：整批停止，已完成的结果都在缓存里，修好后重跑即续传。"""


@dataclass
class ChatResult:
    text: str
    tokens_in: int
    tokens_out: int
    cache_hit_tokens: int
    latency_ms: int


class TokenBucket:
    """令牌桶：速率 qps，容量 max(1, qps)。线程安全，acquire 阻塞到拿到令牌。"""

    def __init__(self, qps: float) -> None:
        self.rate = max(qps, 0.01)
        self.capacity = max(1.0, qps)
        self.tokens = self.capacity
        self.ts = time.monotonic()
        self.lock = threading.Lock()

    def acquire(self) -> None:
        while True:
            with self.lock:
                now = time.monotonic()
                self.tokens = min(self.capacity, self.tokens + (now - self.ts) * self.rate)
                self.ts = now
                if self.tokens >= 1:
                    self.tokens -= 1
                    return
                wait = (1 - self.tokens) / self.rate
            time.sleep(wait)


class CircuitBreaker:
    """连续失败 threshold 次 → 打开 cooldown 秒（期间调用方等待）；一次运行内打开 max_trips 次 → AbortRun。"""

    def __init__(self, threshold: int = 10, cooldown_s: float = 300.0, max_trips: int = 3) -> None:
        self.threshold, self.cooldown_s, self.max_trips = threshold, cooldown_s, max_trips
        self.failures = 0
        self.trips = 0
        self.open_until = 0.0
        self.lock = threading.Lock()

    def wait_if_open(self) -> None:
        while True:
            with self.lock:
                remain = self.open_until - time.monotonic()
                if self.trips >= self.max_trips:
                    raise AbortRun(f"熔断已触发 {self.trips} 次，供应商可能不可用")
            if remain <= 0:
                return
            time.sleep(min(remain, 5.0))

    def success(self) -> None:
        with self.lock:
            self.failures = 0

    def failure(self) -> None:
        with self.lock:
            self.failures += 1
            if self.failures >= self.threshold and time.monotonic() >= self.open_until:
                self.trips += 1
                self.failures = 0
                self.open_until = time.monotonic() + self.cooldown_s
                log.warning("熔断打开 %.0f 秒（第 %d 次）", self.cooldown_s, self.trips)


class ChatClient:
    """一个供应商一个实例；多线程共享（httpx.Client 线程安全）。"""

    def __init__(self, provider: Provider, *, breaker: CircuitBreaker | None = None,
                 max_retries: int = 4, backoff_base: float = 1.0, backoff_cap: float = 60.0) -> None:
        key = provider.api_key()
        if not key:
            raise AbortRun(f"缺少环境变量 {provider.key_env}（供应商 {provider.name}）：检查 llm.env")
        self.provider = provider
        self.sem = threading.Semaphore(max(1, provider.concurrency))
        self.bucket = TokenBucket(provider.qps)
        self.breaker = breaker or CircuitBreaker()
        self.max_retries, self.backoff_base, self.backoff_cap = max_retries, backoff_base, backoff_cap
        self.http = httpx.Client(
            base_url=provider.base_url.rstrip("/"),
            headers={"Authorization": f"Bearer {key}", "Content-Type": "application/json"},
            timeout=httpx.Timeout(provider.timeout_s, connect=10.0),
            follow_redirects=False,
        )

    def close(self) -> None:
        self.http.close()

    def _once(self, messages: list[dict[str, str]], *, json_mode: bool, max_tokens: int,
              temperature: float | None) -> ChatResult:
        body: dict[str, Any] = {"model": self.provider.model, "messages": messages, "max_tokens": max_tokens, "stream": False}
        if temperature is not None:
            body["temperature"] = temperature
        if json_mode and self.provider.json_mode:
            body["response_format"] = {"type": "json_object"}
        body.update(self.provider.extra or {})
        t0 = time.monotonic()
        try:
            resp = self.http.post("/chat/completions", json=body)
        except httpx.TimeoutException as exc:
            raise LlmError("timeout", f"超时：{exc}", True) from exc
        except httpx.HTTPError as exc:
            raise LlmError("network", f"网络错误：{exc}", True) from exc
        latency = int((time.monotonic() - t0) * 1000)
        if resp.status_code in (401, 403):
            raise LlmError("auth", f"HTTP {resp.status_code}：{resp.text[:300]}", False)
        if resp.status_code == 429:
            raise LlmError("rate", f"HTTP 429：{resp.text[:300]}", True)
        if resp.status_code >= 500:
            raise LlmError("server", f"HTTP {resp.status_code}：{resp.text[:300]}", True)
        if resp.status_code >= 400:
            raise LlmError("bad_request", f"HTTP {resp.status_code}：{resp.text[:500]}", False)
        try:
            data = resp.json()
            text = data["choices"][0]["message"].get("content") or ""
        except (ValueError, KeyError, IndexError, TypeError) as exc:
            raise LlmError("server", f"响应不是预期的 Chat Completions 结构：{resp.text[:300]}", True) from exc
        if not text.strip():  # DeepSeek JSON 模式文档：偶尔返回空白 content，应重试
            raise LlmError("empty", "模型返回空内容", True)
        usage = data.get("usage") or {}
        details = usage.get("prompt_tokens_details") or {}
        hit = usage.get("prompt_cache_hit_tokens") or details.get("cached_tokens") or 0
        return ChatResult(text, int(usage.get("prompt_tokens") or 0), int(usage.get("completion_tokens") or 0),
                          int(hit), latency)

    def chat(self, messages: list[dict[str, str]], *, json_mode: bool = True, max_tokens: int = 1200,
             temperature: float | None = 0.0) -> ChatResult:
        """带重试的一次调用：429/5xx/超时/空内容退避重试；鉴权失败 → AbortRun；其他 4xx 直接抛出不重试。"""
        last: LlmError | None = None
        for attempt in range(self.max_retries + 1):
            self.breaker.wait_if_open()
            with self.sem:
                self.bucket.acquire()
                try:
                    res = self._once(messages, json_mode=json_mode, max_tokens=max_tokens, temperature=temperature)
                    self.breaker.success()
                    return res
                except LlmError as exc:
                    last = exc
                    if exc.kind == "auth":
                        raise AbortRun(f"{self.provider.name} 鉴权失败（检查 {self.provider.key_env}）：{exc}") from exc
                    if not exc.retryable:
                        raise
                    self.breaker.failure()
            if attempt < self.max_retries:
                delay = min(self.backoff_cap, self.backoff_base * 2 ** attempt)
                time.sleep(delay * (0.5 + random.random()))  # 抖动，避免并发线程同时重试
        assert last is not None
        raise last


def run_node(fn) -> None:
    """节点入口：统一日志格式（httpx 只记警告，不逐条打印请求），AbortRun 以退出码 2 结束并给出原因（不打印堆栈）。"""
    import sys

    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    logging.getLogger("httpx").setLevel(logging.WARNING)
    try:
        fn()
    except AbortRun as exc:
        print(f"中止：{mask(str(exc))}（已完成的调用都在缓存里，修复后重跑即续传）", file=sys.stderr)
        sys.exit(2)
