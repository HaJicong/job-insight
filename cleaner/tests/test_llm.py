"""Tests for the provider-agnostic LLM infrastructure.

No test ever touches the network: the MiMo HTTP path is exercised by
monkeypatching ``httpx.post`` with a fake response.
"""

from __future__ import annotations

import json

import httpx
import pytest

from jobclean.llm import (
    LLMCache,
    LLMClient,
    LLMConfig,
    get_client,
    hash_prompt,
    safe_chat,
)
from jobclean.llm.mimo import MIMOAdapter
from jobclean.llm.spark import SparkAdapter


class _FakeResponse:
    """Minimal stand-in for ``httpx.Response``."""

    def __init__(self, payload: dict, status_code: int = 200, text: str = "") -> None:
        self._payload = payload
        self.status_code = status_code
        self.text = text or json.dumps(payload)

    def raise_for_status(self) -> None:
        if self.status_code >= 400:
            # Mirror httpx: the raised error carries the response so callers can
            # inspect status_code / body.
            raise httpx.HTTPStatusError("error", request=None, response=self)

    def json(self) -> dict:
        return self._payload


def _chat_payload(content: str) -> dict:
    return {"choices": [{"message": {"role": "assistant", "content": content}}]}


# --- MIMOAdapter.chat happy path (no network) -------------------------------


def test_mimo_chat_returns_message_content(monkeypatch):
    captured = {}

    def fake_post(url, *, headers, json, timeout):  # noqa: A002 - mirror httpx kw
        captured["url"] = url
        captured["headers"] = headers
        captured["json"] = json
        captured["timeout"] = timeout
        return _FakeResponse(_chat_payload("切段结果"))

    monkeypatch.setattr(httpx, "post", fake_post)

    adapter = MIMOAdapter(api_key="secret-token", base_url="https://api.mimo.test/v1")
    out = adapter.chat([{"role": "user", "content": "hello"}])

    assert out == "切段结果"
    assert captured["url"] == "https://api.mimo.test/v1/chat/completions"
    assert captured["headers"]["Authorization"] == "Bearer secret-token"
    assert captured["json"]["messages"] == [{"role": "user", "content": "hello"}]
    assert captured["timeout"] == 30.0


def test_mimo_chat_retries_then_raises_runtimeerror(monkeypatch):
    calls = {"n": 0}

    def fake_post(url, *, headers, json, timeout):  # noqa: A002
        calls["n"] += 1
        raise httpx.ConnectError("boom")

    # Skip the real backoff sleeps.
    monkeypatch.setattr("jobclean.llm.mimo.time.sleep", lambda _s: None)
    monkeypatch.setattr(httpx, "post", fake_post)

    adapter = MIMOAdapter(api_key="k", base_url="https://x/v1", max_retries=2)
    with pytest.raises(RuntimeError):
        adapter.chat([{"role": "user", "content": "hi"}])

    # 1 initial attempt + 2 retries.
    assert calls["n"] == 3


def test_mimo_4xx_not_retried_and_surfaces_body(monkeypatch):
    """A 400 (e.g. bad model name) must fail fast with the server's message."""
    calls = {"n": 0}

    def fake_post(url, *, headers, json, timeout):  # noqa: A002
        calls["n"] += 1
        return _FakeResponse({}, status_code=400, text='{"error":"invalid model"}')

    monkeypatch.setattr("jobclean.llm.mimo.time.sleep", lambda _s: None)
    monkeypatch.setattr(httpx, "post", fake_post)

    adapter = MIMOAdapter(api_key="k", base_url="https://x/v1", max_retries=2)
    with pytest.raises(RuntimeError, match="invalid model"):
        adapter.chat([{"role": "user", "content": "hi"}])

    # No retry on a permanent client error.
    assert calls["n"] == 1


def test_mimo_429_is_retried(monkeypatch):
    """A 429 rate-limit IS transient, so it should be retried."""
    calls = {"n": 0}

    def fake_post(url, *, headers, json, timeout):  # noqa: A002
        calls["n"] += 1
        return _FakeResponse({}, status_code=429, text="rate limited")

    monkeypatch.setattr("jobclean.llm.mimo.time.sleep", lambda _s: None)
    monkeypatch.setattr(httpx, "post", fake_post)

    adapter = MIMOAdapter(api_key="k", base_url="https://x/v1", max_retries=2)
    with pytest.raises(RuntimeError):
        adapter.chat([{"role": "user", "content": "hi"}])

    assert calls["n"] == 3


# --- LLMCache get/set/persistence roundtrip ---------------------------------


def test_cache_get_set_and_persist(tmp_path):
    cache_path = tmp_path / "llm_cache.json"
    cache = LLMCache(cache_path)

    assert cache.get("k1") is None
    cache.set("k1", "v1")
    assert cache.get("k1") == "v1"

    # File written to disk with the entry.
    assert cache_path.exists()
    on_disk = json.loads(cache_path.read_text(encoding="utf-8"))
    assert on_disk == {"k1": "v1"}

    # A fresh instance reloads the persisted value.
    reloaded = LLMCache(cache_path)
    assert reloaded.get("k1") == "v1"


def test_hash_prompt_is_stable_sha256():
    assert hash_prompt("abc") == hash_prompt("abc")
    assert hash_prompt("abc") != hash_prompt("abd")
    assert len(hash_prompt("abc")) == 64


# --- safe_chat degradation --------------------------------------------------


class _GoodClient(LLMClient):
    def chat(self, messages):
        return "ok-result"


class _BadClient(LLMClient):
    def chat(self, messages):
        raise RuntimeError("upstream down")


def test_safe_chat_success_tags_llm():
    text, source = safe_chat(_GoodClient(), [{"role": "user", "content": "x"}], fallback="FB")
    assert (text, source) == ("ok-result", "llm")


def test_safe_chat_failure_returns_fallback():
    text, source = safe_chat(_BadClient(), [{"role": "user", "content": "x"}], fallback="FB")
    assert (text, source) == ("FB", "fallback")


# --- get_client factory -----------------------------------------------------


def test_get_client_defaults_to_mimo(monkeypatch):
    monkeypatch.delenv("JOBCLEAN_LLM_PROVIDER", raising=False)
    monkeypatch.setenv("MIMO_API_KEY", "k")
    monkeypatch.setenv("MIMO_BASE_URL", "https://x/v1")
    assert isinstance(get_client(), MIMOAdapter)


def test_get_client_selects_spark_from_env(monkeypatch):
    monkeypatch.setenv("JOBCLEAN_LLM_PROVIDER", "spark")
    assert isinstance(get_client(), SparkAdapter)


def test_get_client_unknown_provider_raises():
    with pytest.raises(ValueError):
        get_client(LLMConfig(provider="bogus", api_key="k", base_url="u"))


def test_config_defaults_to_token_plan_endpoint(monkeypatch):
    # With only MIMO_API_KEY set, base_url + model fall back to Token-Plan
    # defaults so the user needs to configure just the one secret.
    monkeypatch.delenv("JOBCLEAN_LLM_PROVIDER", raising=False)
    monkeypatch.delenv("MIMO_BASE_URL", raising=False)
    monkeypatch.delenv("MIMO_MODEL", raising=False)
    monkeypatch.setenv("MIMO_API_KEY", "tp-secret")
    client = get_client()
    assert isinstance(client, MIMOAdapter)
    assert client.base_url == "https://token-plan-cn.xiaomimimo.com/v1"
    assert client.model == "mimo-v2.5"
    assert client.api_key == "tp-secret"


def test_config_model_overridable(monkeypatch):
    monkeypatch.setenv("MIMO_API_KEY", "tp-x")
    monkeypatch.setenv("MIMO_MODEL", "mimo-7b")
    assert get_client().model == "mimo-7b"


# --- SparkAdapter stub ------------------------------------------------------


def test_spark_chat_not_implemented():
    adapter = SparkAdapter(api_key="k", base_url="https://spark/v1")
    with pytest.raises(NotImplementedError):
        adapter.chat([{"role": "user", "content": "hi"}])
