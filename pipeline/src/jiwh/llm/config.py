"""大模型批处理配置：供应商清单（conf/llm_providers.yaml，无密钥）+ 运行参数（环境变量）。

API Key 只从环境变量读取（bin/llm_stage.sh 从 600 权限的 llm.env 载入本进程），本模块不打印、不落盘任何 Key。
"""

from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml


def ji_home() -> Path:
    """仓库根目录：优先 JI_HOME，其次按本文件位置推断（pipeline/src/jiwh/llm → 仓库根）。"""
    env = os.environ.get("JI_HOME")
    return Path(env) if env else Path(__file__).resolve().parents[4]


@dataclass(frozen=True)
class Provider:
    name: str
    base_url: str
    model: str
    key_env: str
    json_mode: bool = False
    extra: dict[str, Any] = field(default_factory=dict)
    concurrency: int = 4
    qps: float = 4.0
    timeout_s: float = 60.0
    price_in_per_m: float | None = None
    price_out_per_m: float | None = None
    price_cache_hit_per_m: float | None = None

    def api_key(self) -> str:
        return os.environ.get(self.key_env, "").strip()

    def cost(self, tokens_in: int, tokens_out: int, cache_hit: int = 0) -> float | None:
        """按公示单价估算一次调用的费用（元）；单价未填时返回 None。"""
        if self.price_in_per_m is None or self.price_out_per_m is None:
            return None
        hit_price = self.price_cache_hit_per_m if self.price_cache_hit_per_m is not None else self.price_in_per_m
        miss = max(tokens_in - cache_hit, 0)
        return (miss * self.price_in_per_m + cache_hit * hit_price + tokens_out * self.price_out_per_m) / 1e6


def load_providers(path: str | os.PathLike[str] | None = None) -> dict[str, Provider]:
    p = Path(path or os.environ.get("LLM_PROVIDERS_FILE") or ji_home() / "conf" / "llm_providers.yaml")
    data = yaml.safe_load(p.read_text(encoding="utf-8")) or {}
    out: dict[str, Provider] = {}
    for name, spec in (data.get("providers") or {}).items():
        if not isinstance(spec, dict) or not spec.get("base_url") or not spec.get("model") or not spec.get("key_env"):
            raise SystemExit(f"{p}: 供应商 {name} 缺少 base_url / model / key_env")
        known = {f for f in Provider.__dataclass_fields__ if f != "name"}
        unknown = set(spec) - known
        if unknown:
            raise SystemExit(f"{p}: 供应商 {name} 有未知字段 {sorted(unknown)}")
        out[name] = Provider(name=name, **{k: v for k, v in spec.items()})
    return out


def _int(name: str, default: int) -> int:
    v = os.environ.get(name, "").strip()
    return int(v) if v else default


def _float(name: str, default: float) -> float:
    v = os.environ.get(name, "").strip()
    return float(v) if v else default


def _list(name: str) -> list[str]:
    return [s.strip() for s in os.environ.get(name, "").split(",") if s.strip()]


@dataclass(frozen=True)
class Settings:
    """运行参数；缺省值与 conf/jobinsight.env.example 一致。"""

    providers: dict[str, Provider]
    extract_systems: list[str]      # 1 个 = 单模型；≥ 2 个 = H2 投票（vote_min 个模型一致才采信）
    primary: str                    # 投票平局时采用其类别/证据；suggest 缺省也用它
    extract_prompt: str             # 如 skill_extract.v1
    vote_min: int
    domain: str
    state_dir: Path
    daily_token_limit: int          # 失控保护：当日累计 token 超额即停（不是预算约束）
    max_fail_rate: float            # 一批调用最终失败占比超过它时节点失败（已成功的结果都在缓存里）
    max_attempts: int               # 同一输入跨多次运行的累计尝试上限
    suggest_system: str
    suggest_min_jobs: int
    suggest_max_keys: int

    def provider(self, name: str) -> Provider:
        if name not in self.providers:
            raise SystemExit(f"供应商 {name} 不在 {os.environ.get('LLM_PROVIDERS_FILE', 'conf/llm_providers.yaml')} 中")
        return self.providers[name]


def load_settings() -> Settings:
    providers = load_providers()
    systems = _list("LLM_EXTRACT_SYSTEMS") or ["deepseek"]
    for s in systems:
        if s not in providers:
            raise SystemExit(f"LLM_EXTRACT_SYSTEMS 中的 {s} 不在供应商清单中")
    primary = os.environ.get("LLM_PRIMARY", "").strip() or systems[0]
    state = Path(os.environ.get("LLM_STATE_DIR", "").strip() or ji_home() / "run" / "llm")
    return Settings(
        providers=providers,
        extract_systems=systems,
        primary=primary,
        extract_prompt=os.environ.get("LLM_PROMPT_EXTRACT", "").strip() or "skill_extract.v1",
        vote_min=_int("LLM_VOTE_MIN", 2),
        domain=os.environ.get("LLM_DOMAIN", "").strip() or "it",
        state_dir=state,
        daily_token_limit=_int("LLM_DAILY_TOKEN_LIMIT", 200_000_000),
        max_fail_rate=_float("LLM_MAX_FAIL_RATE", 0.01),
        max_attempts=_int("LLM_MAX_ATTEMPTS", 3),
        suggest_system=os.environ.get("LLM_SUGGEST_SYSTEM", "").strip() or primary,
        suggest_min_jobs=_int("LLM_SUGGEST_MIN_JOBS", 3),
        suggest_max_keys=_int("LLM_SUGGEST_MAX_KEYS", 600),
    )
