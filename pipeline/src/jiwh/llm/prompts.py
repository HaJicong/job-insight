"""提示词模板与领域包（单一来源：Python 批处理与 Java 在线调用读同一份 prompts/*.md）。

模板文件格式（prompts/<id>.<version>.md）：
    ---                       YAML 头：id、version、task、temperature、max_tokens、json、few_shot（领域包里的键）
    ---
    ## system                 系统提示词
    ## user                   用户消息模板
占位符一律写成 {{name}}（单个花括号留给 JSON 示例）。领域包提供 {{category_block}}、{{type_block}}、
{{taxonomy_block}}（只有一级分类） 等块；其余占位符由调用方传入。渲染时有任何占位符没有取值即报错。

few-shot 由领域包的 JSONL 提供（每行 {"vars": {...}, "output": {...}}），按「用户模板(vars) → 助手(output 的紧凑 JSON)」
展开成多轮消息放在真实输入之前，与 System 一起构成固定前缀，便于命中供应商的前缀缓存。
"""

from __future__ import annotations

import csv
import hashlib
import json
import re
from dataclasses import dataclass, field
from functools import cache
from pathlib import Path
from typing import Any

import yaml

from jiwh.llm.config import ji_home

_PH = re.compile(r"\{\{\s*([a-zA-Z_][a-zA-Z0-9_]*)\s*\}\}")
_SECTION = re.compile(r"^##\s+(system|user)\s*$", re.M)


def compact(obj: Any) -> str:
    return json.dumps(obj, ensure_ascii=False, separators=(",", ":"))


def render(text: str, values: dict[str, Any]) -> str:
    missing = sorted({m.group(1) for m in _PH.finditer(text)} - set(values))
    if missing:
        raise KeyError(f"提示词占位符没有取值：{missing}")
    return _PH.sub(lambda m: str(values[m.group(1)]), text)


@dataclass
class DomainPack:
    id: str
    root: Path
    meta: dict[str, Any]
    blocks: dict[str, str] = field(default_factory=dict)
    few_shots: dict[str, list[dict[str, Any]]] = field(default_factory=dict)
    sha: str = ""

    @property
    def category_codes(self) -> list[str]:
        return list((self.meta.get("_categories") or {}).keys())


def _read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


@cache
def load_pack(domain: str = "it") -> DomainPack:
    root = ji_home() / "domain_packs" / domain
    meta = yaml.safe_load(_read(root / "pack.yaml")) or {}
    h = hashlib.sha256(_read(root / "pack.yaml").encode())
    blocks: dict[str, str] = {}

    cats_file = root / meta["job_categories"]
    cats = yaml.safe_load(_read(cats_file)) or {}
    h.update(_read(cats_file).encode())
    dim_codes = [r["category_code"] for r in csv.DictReader((ji_home() / "dims" / "dim_category.csv").open(encoding="utf-8"))]
    if list(cats) != dim_codes:
        raise SystemExit(f"{cats_file} 的类别编码必须与 dims/dim_category.csv 完全一致（含顺序）：{list(cats)} ≠ {dim_codes}")
    meta["_categories"] = cats
    blocks["category_block"] = "\n".join(f"- {code}：{v['name']}。{v['definition']}" for code, v in cats.items())

    types_file = root / meta["skill_types"]
    types = yaml.safe_load(_read(types_file)) or {}
    h.update(_read(types_file).encode())
    meta["_types"] = types
    blocks["type_block"] = "\n".join(f"- {t}：{d}" for t, d in types.items())
    blocks["type_enum"] = " | ".join(types)

    tax_file = root / meta["taxonomy"]
    h.update(_read(tax_file).encode())
    tax = {r["l1"]: (r["l1_cn"], r["definition"]) for r in csv.DictReader(tax_file.open(encoding="utf-8"))}
    meta["_taxonomy"] = {l1: cn for l1, (cn, _) in tax.items()}
    blocks["taxonomy_block"] = "\n".join(f"- {l1}（{cn}）：{d}" for l1, (cn, d) in tax.items())

    few: dict[str, list[dict[str, Any]]] = {}
    for key, fname in (meta.get("few_shot") or {}).items():
        text = _read(root / fname)
        h.update(text.encode())
        few[key] = [json.loads(line) for line in text.splitlines() if line.strip()]
    return DomainPack(domain, root, meta, blocks, few, h.hexdigest()[:12])


@dataclass
class PromptTemplate:
    id: str
    version: str
    meta: dict[str, Any]
    system: str
    user: str
    file_sha: str

    @property
    def name(self) -> str:
        return f"{self.id}.{self.version}"

    @property
    def temperature(self) -> float | None:
        return self.meta.get("temperature", 0)

    @property
    def max_tokens(self) -> int:
        return int(self.meta.get("max_tokens", 1200))

    @property
    def json_mode(self) -> bool:
        return bool(self.meta.get("json", True))

    def sha(self, pack: DomainPack | None) -> str:
        """模板与所用领域包的联合摘要：任何一处改动都会让缓存失效。"""
        return hashlib.sha256((self.file_sha + (pack.sha if pack else "")).encode()).hexdigest()[:12]

    def messages(self, values: dict[str, Any], pack: DomainPack | None = None) -> list[dict[str, str]]:
        fixed = dict(pack.blocks) if pack else {}
        msgs = [{"role": "system", "content": render(self.system, fixed | values)}]
        shot_key = self.meta.get("few_shot")
        if shot_key:
            if pack is None or shot_key not in pack.few_shots:
                raise KeyError(f"提示词 {self.name} 需要领域包 few-shot：{shot_key}")
            for shot in pack.few_shots[shot_key]:
                msgs.append({"role": "user", "content": render(self.user, fixed | shot["vars"])})
                msgs.append({"role": "assistant", "content": compact(shot["output"])})
        msgs.append({"role": "user", "content": render(self.user, fixed | values)})
        return msgs


@cache
def load_prompt(name: str) -> PromptTemplate:
    """name 形如 skill_extract.v1（对应 prompts/skill_extract.v1.md）。"""
    path = ji_home() / "prompts" / f"{name}.md"
    text = _read(path)
    if not text.startswith("---"):
        raise SystemExit(f"{path} 缺少 YAML 头")
    _, head, body = text.split("---", 2)
    meta = yaml.safe_load(head) or {}
    parts = _SECTION.split(body)
    sections = {parts[i]: parts[i + 1].strip() for i in range(1, len(parts) - 1, 2)}
    if f"{meta.get('id')}.{meta.get('version')}" != name:
        raise SystemExit(f"{path} 的 id/version 与文件名不一致")
    if "system" not in sections or "user" not in sections:
        raise SystemExit(f"{path} 必须同时有 ## system 与 ## user 两节")
    return PromptTemplate(meta["id"], meta["version"], meta, sections["system"], sections["user"],
                          hashlib.sha256(text.encode()).hexdigest()[:12])
