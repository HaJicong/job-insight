"""Adapter for MiMo (Xiaomi) via its OpenAI-compatible chat endpoint.

MiMo speaks the standard ``POST {base_url}/chat/completions`` protocol with a
Bearer token, so this adapter doubles as a reference for any OpenAI-compatible
provider.  Switching to Spark before the defense is a config change, not a code
change (see :func:`jobclean.llm.config.get_client`).
"""

from __future__ import annotations

import time

import httpx

from .base import LLMClient


class MIMOAdapter(LLMClient):
    """Call an OpenAI-compatible chat endpoint with timeout + retry."""

    def __init__(
        self,
        api_key: str,
        base_url: str,
        *,
        model: str = "mimo",
        timeout: float = 30.0,
        max_retries: int = 2,
    ) -> None:
        self.api_key = api_key
        # Trailing slash trimmed so we can join paths predictably.
        self.base_url = base_url.rstrip("/")
        self.model = model
        self.timeout = timeout
        self.max_retries = max_retries

    def chat(self, messages: list[dict]) -> str:
        """POST ``messages`` and return ``choices[0].message.content``.

        Retries transient failures (network errors, 429, 5xx) up to
        ``max_retries`` times with exponential backoff.  A 4xx client error
        (bad model name, auth, malformed body) is NOT retried -- it won't fix
        itself and retrying just burns quota -- and its response body is folded
        into the raised :class:`RuntimeError` so the real cause is visible.
        """
        url = f"{self.base_url}/chat/completions"
        headers = {
            "Authorization": f"Bearer {self.api_key}",
            "Content-Type": "application/json",
        }
        payload = {"model": self.model, "messages": messages}

        last_exc: Exception | None = None
        for attempt in range(self.max_retries + 1):
            try:
                response = httpx.post(
                    url,
                    headers=headers,
                    json=payload,
                    timeout=self.timeout,
                )
                response.raise_for_status()
                data = response.json()
                return data["choices"][0]["message"]["content"]
            except httpx.HTTPStatusError as exc:
                status = exc.response.status_code
                body = exc.response.text[:500]
                # 4xx (except 429 rate-limit) are permanent: don't retry.
                if status != 429 and 400 <= status < 500:
                    raise RuntimeError(
                        f"MiMo chat rejected request (HTTP {status}): {body}"
                    ) from exc
                last_exc = RuntimeError(f"MiMo HTTP {status}: {body}")
            except (httpx.HTTPError, KeyError, IndexError, ValueError) as exc:
                last_exc = exc

            if attempt < self.max_retries:
                # Exponential backoff: 1s, 2s, 4s, ...
                time.sleep(2**attempt)

        raise RuntimeError(f"MiMo chat request failed: {last_exc}") from last_exc
