"""On-disk JSON cache keyed by content hash, to avoid re-paying for LLM calls.

The cache file lives under ``data/`` (gitignored), so cached completions never
enter the repo.  Keys are caller-supplied: typically the upstream
``content_hash`` of a record, or ``sha256`` of the prompt.  Same key, same
answer, no second request.
"""

from __future__ import annotations

import hashlib
import json
from pathlib import Path

DEFAULT_CACHE_PATH = Path("data/llm_cache.json")


def hash_prompt(prompt: str) -> str:
    """Return the hex sha256 of ``prompt`` for use as a cache key."""
    return hashlib.sha256(prompt.encode("utf-8")).hexdigest()


class LLMCache:
    """A tiny persistent key -> value JSON cache."""

    def __init__(self, path: Path | str = DEFAULT_CACHE_PATH) -> None:
        self.path = Path(path)
        self._store: dict[str, str] = self._load()

    def _load(self) -> dict[str, str]:
        if not self.path.exists():
            return {}
        try:
            with self.path.open("r", encoding="utf-8") as handle:
                data = json.load(handle)
        except (json.JSONDecodeError, OSError):
            # A corrupt or unreadable cache should never break the pipeline.
            return {}
        return dict(data) if isinstance(data, dict) else {}

    def get(self, key: str) -> str | None:
        """Return the cached value for ``key`` or ``None`` if absent."""
        return self._store.get(key)

    def set(self, key: str, value: str) -> None:
        """Store ``value`` under ``key`` and flush to disk."""
        self._store[key] = value
        self._flush()

    def _flush(self) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        with self.path.open("w", encoding="utf-8") as handle:
            json.dump(self._store, handle, ensure_ascii=False, indent=2)
