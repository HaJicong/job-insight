"""SQLite（WAL）结果缓存兼断点续传状态：一行一个缓存键。

缓存键 input_key = sha256(模型 ID | 提示词版本 | 提示词文件摘要 | 规范化输入 [| 重复序号])：
- 同一段 JD 文本（转发、重复发布、跨批次）同一模型同一版提示词只调用一次；
- 提示词文件改了但没升版本号，摘要变化也会让缓存失效，不会拿到旧结果；
- 自一致性评测用「重复序号」salt 让第二次运行真正再调一次模型。
只有主线程写库（工作线程只发 HTTP），避免多线程写 SQLite。
"""

from __future__ import annotations

import hashlib
import sqlite3
from collections.abc import Iterable
from dataclasses import dataclass
from datetime import date, datetime
from pathlib import Path

SCHEMA = """
CREATE TABLE IF NOT EXISTS llm_cache (
  input_key        TEXT PRIMARY KEY,
  system           TEXT NOT NULL,
  model_id         TEXT NOT NULL,
  prompt_version   TEXT NOT NULL,
  status           TEXT NOT NULL,      -- ok：拿到非空回答（是否可解析由 ground 判断）；error：重试用尽
  raw_output       TEXT,
  tokens_in        INTEGER DEFAULT 0,
  tokens_out       INTEGER DEFAULT 0,
  cache_hit_tokens INTEGER DEFAULT 0,
  latency_ms       INTEGER DEFAULT 0,
  attempts         INTEGER DEFAULT 0,  -- 跨运行累计（error 才会递增）
  error            TEXT,
  run_id           TEXT,
  created_at       TEXT
);
CREATE TABLE IF NOT EXISTS llm_usage (
  day TEXT, system TEXT, calls INTEGER DEFAULT 0, tokens_in INTEGER DEFAULT 0, tokens_out INTEGER DEFAULT 0,
  PRIMARY KEY (day, system)
);
"""


def input_key(model_id: str, prompt_version: str, prompt_sha: str, norm_input: str, repeat: int = 0) -> str:
    parts = [model_id, prompt_version, prompt_sha, norm_input] + ([f"repeat={repeat}"] if repeat else [])
    return hashlib.sha256("\x1f".join(parts).encode("utf-8")).hexdigest()


@dataclass
class CacheRow:
    input_key: str
    system: str
    model_id: str
    prompt_version: str
    status: str
    raw_output: str | None
    tokens_in: int
    tokens_out: int
    cache_hit_tokens: int
    latency_ms: int
    attempts: int
    error: str | None
    run_id: str | None
    created_at: str | None


class Store:
    def __init__(self, path: str | Path) -> None:
        Path(path).parent.mkdir(parents=True, exist_ok=True)
        self.db = sqlite3.connect(str(path))
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.execute("PRAGMA synchronous=NORMAL")
        self.db.executescript(SCHEMA)
        self.db.commit()

    def close(self) -> None:
        self.db.close()

    def get_many(self, keys: Iterable[str]) -> dict[str, CacheRow]:
        keys = list(dict.fromkeys(keys))
        out: dict[str, CacheRow] = {}
        for i in range(0, len(keys), 500):
            chunk = keys[i:i + 500]
            q = f"SELECT * FROM llm_cache WHERE input_key IN ({','.join('?' * len(chunk))})"
            for row in self.db.execute(q, chunk):
                out[row[0]] = CacheRow(*row)
        return out

    def put_ok(self, key: str, *, system: str, model_id: str, prompt_version: str, raw_output: str, tokens_in: int,
               tokens_out: int, cache_hit_tokens: int, latency_ms: int, run_id: str) -> None:
        self.db.execute(
            """INSERT INTO llm_cache (input_key, system, model_id, prompt_version, status, raw_output, tokens_in, tokens_out,
                 cache_hit_tokens, latency_ms, attempts, error, run_id, created_at)
               VALUES (?,?,?,?, 'ok', ?,?,?,?,?, coalesce((SELECT attempts FROM llm_cache WHERE input_key=?),0)+1, NULL, ?, ?)
               ON CONFLICT(input_key) DO UPDATE SET status='ok', raw_output=excluded.raw_output, tokens_in=excluded.tokens_in,
                 tokens_out=excluded.tokens_out, cache_hit_tokens=excluded.cache_hit_tokens, latency_ms=excluded.latency_ms,
                 attempts=excluded.attempts, error=NULL, run_id=excluded.run_id, created_at=excluded.created_at""",
            (key, system, model_id, prompt_version, raw_output, tokens_in, tokens_out, cache_hit_tokens, latency_ms, key,
             run_id, datetime.now().isoformat(timespec="seconds")))
        self._usage(system, tokens_in, tokens_out)

    def put_error(self, key: str, *, system: str, model_id: str, prompt_version: str, error: str, run_id: str) -> None:
        self.db.execute(
            """INSERT INTO llm_cache (input_key, system, model_id, prompt_version, status, attempts, error, run_id, created_at)
               VALUES (?,?,?,?, 'error', 1, ?, ?, ?)
               ON CONFLICT(input_key) DO UPDATE SET attempts = llm_cache.attempts + 1, error = excluded.error,
                 run_id = excluded.run_id
               WHERE llm_cache.status <> 'ok'""",
            (key, system, model_id, prompt_version, error[:1000], run_id, datetime.now().isoformat(timespec="seconds")))

    def _usage(self, system: str, tokens_in: int, tokens_out: int) -> None:
        self.db.execute(
            """INSERT INTO llm_usage (day, system, calls, tokens_in, tokens_out) VALUES (?,?,1,?,?)
               ON CONFLICT(day, system) DO UPDATE SET calls = calls + 1, tokens_in = tokens_in + excluded.tokens_in,
                 tokens_out = tokens_out + excluded.tokens_out""",
            (date.today().isoformat(), system, tokens_in, tokens_out))

    def tokens_today(self) -> int:
        row = self.db.execute("SELECT coalesce(sum(tokens_in + tokens_out), 0) FROM llm_usage WHERE day = ?",
                              (date.today().isoformat(),)).fetchone()
        return int(row[0])

    def commit(self) -> None:
        self.db.commit()
