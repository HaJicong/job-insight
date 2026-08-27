"""LLM infrastructure for jobclean: provider-agnostic chat with degradation.

Public surface:

* :class:`LLMClient`  -- the abstract chat interface.
* :func:`get_client`  -- factory that returns the configured adapter.
* :func:`safe_chat`   -- call wrapper that degrades to a fallback on failure.
"""

from __future__ import annotations

from .base import LLMClient, safe_chat
from .cache import LLMCache, hash_prompt
from .config import LLMConfig, get_client, load_llm_config

__all__ = [
    "LLMCache",
    "LLMClient",
    "LLMConfig",
    "get_client",
    "hash_prompt",
    "load_llm_config",
    "safe_chat",
]
