"""技能词典（Python 侧的别名归一，与 dwd_job_skill.sql 的 tmp_keymap 同一套规则）。

顺序：黑名单 → 精确/人工/大模型去重别名（按 priority、rule_id）→ 正则别名（同上）→ 未命中。
来源二选一：
- 数仓导出 stg/stg_skill_dict（dim_load.sql 写出，含已审批的别名、黑名单与新技能）——节点运行时使用；
- dims/*.csv 种子 ——离线（Windows 外部运行、评测脚本单独运行）时的回退，不含云端审批结果。
H2 投票、评测打分与新技能候选都用它，把不同写法折叠到同一 skill_id 再比较。
"""

from __future__ import annotations

import csv
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from jiwh.llm.config import ji_home
from jiwh.normkey import norm_key


@dataclass
class Skill:
    skill_id: str
    skill_name: str
    skill_type: str
    category_l1: str
    category_l2: str
    emerging_group: str
    status: str


class SkillDict:
    def __init__(self, skills: list[Skill], exact: list[tuple[int, str, str, str]],
                 regex: list[tuple[int, str, str, str]], blocked: set[str], source: str) -> None:
        self.source = source
        self.skills = {s.skill_id: s for s in skills}
        self.blocked = blocked
        self.exact: dict[str, tuple[str, str]] = {}
        for _, rule_id, key, sid in sorted(exact):
            self.exact.setdefault(key, (sid, rule_id))
        self.regex = [(re.compile(p), sid, rule_id) for _, rule_id, p, sid in sorted(regex)]
        self.by_name = {norm_key(s.skill_name): s.skill_id for s in skills if s.status == "active"}

    def lookup(self, key: str) -> tuple[str, str | None, str | None]:
        """norm_key → (map_status, skill_id, rule_id)；map_status ∈ matched / blocked / unmatched / inactive。"""
        if not key:
            return "unmatched", None, None
        if key in self.blocked:
            return "blocked", None, None
        hit = self.exact.get(key)
        if hit is None:
            hit = next(((sid, rid) for rx, sid, rid in self.regex if rx.search(key)), None)
        if hit is None:
            return "unmatched", None, None
        sid, rid = hit
        s = self.skills.get(sid)
        return ("matched" if s and s.status == "active" else "inactive"), sid, rid

    def canonical(self, surface: str) -> str | None:
        """评测与投票用的比较键：命中的 skill_id，未命中写法用 nk:<norm_key>；黑名单与停用技能返回 None。"""
        key = norm_key(surface)
        status, sid, _ = self.lookup(key)
        if status == "matched":
            return sid
        if status == "unmatched" and key:
            return f"nk:{key}"
        return None

    def label(self, canon: str) -> str:
        if canon.startswith("nk:"):
            return canon[3:]
        s = self.skills.get(canon)
        return s.skill_name if s else canon

    @classmethod
    def from_rows(cls, rows: list[dict[str, Any]], source: str = "stg_skill_dict") -> SkillDict:
        skills, exact, regex, blocked = [], [], [], set()
        for r in rows:
            kind = r.get("kind")
            if kind == "skill":
                skills.append(Skill(r["skill_id"], r["skill_name"], r.get("skill_type") or "", r.get("category_l1") or "",
                                    r.get("category_l2") or "", r.get("emerging_group") or "none", r.get("status") or "active"))
            elif kind == "alias":
                prio = int(r.get("priority") or 100)
                if (r.get("rule_type") or "") == "regex":
                    regex.append((prio, r["rule_id"], r["pattern"], r["skill_id"]))
                else:
                    exact.append((prio, r["rule_id"], r["norm_key"], r["skill_id"]))
            elif kind == "block":
                blocked.add(r["norm_key"])
        return cls(skills, exact, regex, blocked, source)

    @classmethod
    def from_seeds(cls, dims: Path | None = None) -> SkillDict:
        d = dims or ji_home() / "dims"
        rows: list[dict[str, Any]] = []
        with (d / "skill_seed.csv").open(encoding="utf-8") as f:
            rows += [{"kind": "skill", **r} for r in csv.DictReader(f)]
        with (d / "skill_alias_seed.csv").open(encoding="utf-8") as f:
            rows += [{"kind": "alias", **r} for r in csv.DictReader(f)]
        with (d / "skill_blocklist_seed.csv").open(encoding="utf-8") as f:
            rows += [{"kind": "block", **r} for r in csv.DictReader(f)]
        return cls.from_rows(rows, source="dims seeds")


def load_skill_dict(prefer_warehouse: bool = True) -> SkillDict:
    """节点读数仓导出的当批词典（含已审批的别名与黑名单），读不到就报错，不静默退回种子；
    prefer_warehouse=False 时直接用种子 CSV（离线工具用）。"""
    if not prefer_warehouse:
        return SkillDict.from_seeds()
    from jiwh.whio import read_jsonl
    rows = list(read_jsonl("stg/stg_skill_dict"))
    if not rows:
        raise SystemExit("数仓交换目录 stg/stg_skill_dict 为空：先跑 dim_load（它在每批末尾导出技能词典）")
    return SkillDict.from_rows(rows)
