"""Load LLM settings from the environment and build the right adapter.

Provider selection is env-driven (``JOBCLEAN_LLM_PROVIDER``), so moving from
MiMo to Spark is a deployment toggle, not a code edit.  Secrets are read from
the environment only -- the API key is never written into code or the repo.
"""

from __future__ import annotations

import os
from dataclasses import dataclass

from .base import LLMClient
from .mimo import MIMOAdapter
from .spark import SparkAdapter

# MiMo (Xiaomi) Token-Plan OpenAI-compatible endpoint. Not a secret, so it is
# the default; override with MIMO_BASE_URL only if the endpoint changes.
_DEFAULT_MIMO_BASE_URL = "https://token-plan-cn.xiaomimimo.com/v1"
# Default model name for the Token-Plan plan; override with MIMO_MODEL if you
# want a different one. Valid text models on this plan include mimo-v2.5-pro,
# mimo-v2.5, mimo-v2-pro, mimo-v2-omni (the *-tts* ids are speech synthesis).
_DEFAULT_MIMO_MODEL = "mimo-v2.5"


@dataclass(frozen=True)
class LLMConfig:
    """Resolved, provider-agnostic LLM configuration."""

    provider: str
    api_key: str
    base_url: str
    model: str = _DEFAULT_MIMO_MODEL


def load_llm_config() -> LLMConfig:
    """Read provider + credentials from environment variables.

    Recognized variables:

    * ``JOBCLEAN_LLM_PROVIDER`` -- ``"mimo"`` (default) or ``"spark"``.
    * ``MIMO_API_KEY`` -- Bearer token (format ``tp-xxxxx``); the ONLY variable
      you must set. Read from the environment only; never stored in the repo.
    * ``MIMO_BASE_URL`` -- OpenAI-compatible base URL (defaults to the
      Token-Plan endpoint above).
    * ``MIMO_MODEL`` -- model id (defaults to ``"mimo"``).
    """
    provider = os.environ.get("JOBCLEAN_LLM_PROVIDER", "mimo").strip().lower()
    api_key = os.environ.get("MIMO_API_KEY", "")
    base_url = os.environ.get("MIMO_BASE_URL", _DEFAULT_MIMO_BASE_URL)
    model = os.environ.get("MIMO_MODEL", _DEFAULT_MIMO_MODEL)
    return LLMConfig(provider=provider, api_key=api_key, base_url=base_url, model=model)


def get_client(config: LLMConfig | None = None) -> LLMClient:
    """Return the adapter for the configured provider.

    Pass ``config`` to override; otherwise it is read from the environment via
    :func:`load_llm_config`.  Unknown providers raise :class:`ValueError`.
    """
    if config is None:
        config = load_llm_config()

    if config.provider == "mimo":
        return MIMOAdapter(
            api_key=config.api_key, base_url=config.base_url, model=config.model
        )
    if config.provider == "spark":
        return SparkAdapter(api_key=config.api_key, base_url=config.base_url)

    raise ValueError(f"Unknown LLM provider: {config.provider!r}")
