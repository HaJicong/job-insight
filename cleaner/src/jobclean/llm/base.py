"""Provider-agnostic LLM client interface and the safe-degradation helper.

The abstract :class:`LLMClient` is the only contract the rest of jobclean
depends on.  Concrete adapters (MiMo today, Spark before the defense) live in
sibling modules and never leak vendor specifics past :meth:`LLMClient.chat`.
"""

from __future__ import annotations

from abc import ABC, abstractmethod


class LLMClient(ABC):
    """A minimal synchronous chat interface, decoupled from any vendor."""

    @abstractmethod
    def chat(self, messages: list[dict]) -> str:
        """Send chat ``messages`` and return the assistant text.

        ``messages`` follows the OpenAI shape: a list of
        ``{"role": ..., "content": ...}`` dicts.  Implementations raise
        :class:`RuntimeError` on HTTP/network failure so callers can degrade.
        """
        raise NotImplementedError


def safe_chat(
    client: LLMClient,
    messages: list[dict],
    *,
    fallback: str,
) -> tuple[str, str]:
    """Call ``client.chat`` but never propagate LLM failures.

    Returns ``(text, source)`` where ``source`` is ``"llm"`` on success or
    ``"fallback"`` when the client raised anything.  This is the hinge of the
    three-tier degradation strategy: callers always get a usable string plus a
    provenance tag they can record for traceability.
    """
    try:
        return client.chat(messages), "llm"
    except Exception:
        return fallback, "fallback"
