"""Stub adapter for iFlytek Spark (讯飞星火).

Wired up before the defense.  The constructor signature and :meth:`chat`
contract mirror :class:`jobclean.llm.mimo.MIMOAdapter` exactly, so the swap is
zero-code at the call sites: only ``JOBCLEAN_LLM_PROVIDER`` changes.
"""

from __future__ import annotations

from .base import LLMClient


class SparkAdapter(LLMClient):
    """Placeholder for the Spark provider; signature matches MiMo."""

    def __init__(
        self,
        api_key: str,
        base_url: str,
        *,
        model: str = "spark",
        timeout: float = 30.0,
        max_retries: int = 2,
    ) -> None:
        self.api_key = api_key
        self.base_url = base_url.rstrip("/")
        self.model = model
        self.timeout = timeout
        self.max_retries = max_retries

    def chat(self, messages: list[dict]) -> str:
        raise NotImplementedError("讯飞星火答辩前接入")
