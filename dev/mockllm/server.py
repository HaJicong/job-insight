"""离线模拟大模型（OpenAI 兼容 /v1/chat/completions），只用于 Agent 侧验证管线，不代表任何真实模型的效果。

按 System 提示词识别任务：
- T1 抽取（含「信息抽取引擎」）：用技能种子词典 + 少量扩展词在 JD 中查找，生成 category / skills JSON；
- T2 候选建议（含「技能分类专家」）：按简单规则给出结构正确的建议；
- Text2SQL（含「SQL 生成器」）：从 MOCK_T2S_FILE（问题 → SQL 的 JSONL）查表。
三种「个性」由 model 名决定：
- mock-good：按词典如实抽取；
- mock-lossy：漏抽约 1/4、约 30% 的岗位多编一个原文没有的技能、level 偶尔判反、类别偶尔给 other；
- mock-messy：不保证 JSON（约 10% 包代码块、3% 截断成坏 JSON）、约 20% 的证据被改写（只能靠 raw 定位）。
另按 MOCK_ERR_RATE（缺省 0.02）随机返回 429 / 500，用来验证退避重试；MOCK_API_KEY 校验 Bearer。

用法：python dev/mockllm/server.py [--port 18765]（仓库根下运行，读 dims/ 种子）
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import json
import os
import random
import re
import sys
import threading
import time
import unicodedata
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
EXTRA_TERMS = [  # 种子词典外的常见写法：让候选队列（T3/T2）有东西可处理
    "飞书", "飞书多维表格", "Figma", "Axure", "Visio", "Jira", "Confluence", "Notion", "Tableau", "Power BI", "SPSS",
    "Stata", "SAS", "Blender", "Photoshop", "剪映", "短视频运营", "用户研究", "需求分析", "原型设计", "竞品分析",
    "LangGraph", "Cursor", "Midjourney", "Excel", "PPT", "SEO", "SEM", "ERP", "SAP", "CRM", "PMP", "Office",
    "AutoCAD", "SolidWorks", "Altium Designer", "Cadence", "Keil", "STM32", "FreeRTOS", "Modbus", "CAN总线",
]
HALLUCINATIONS = ["Kubernetes", "Rust", "Scala", "TensorFlow", "Redis", "Flink", "React", "Go"]
CATEGORY_RULES = [
    ("llm_aigc", r"大模型|aigc|llm|agent|多模态|prompt"),
    ("ai_algorithm", r"算法|机器学习|深度学习|视觉|cv|nlp|推荐|感知"),
    ("hardware_chip_embedded", r"嵌入式|硬件|芯片|ic|fpga|pcb|plc|电气|电子|机器人|无人机|单片机|固件|驱动|射频"),
    ("data_bigdata", r"数据|大数据|数仓|bi|etl|hadoop"),
    ("frontend_dev", r"前端|web|h5|小程序"),
    ("mobile_client_dev", r"android|ios|客户端|移动|鸿蒙|flutter|游戏开发|unity|u3d"),
    ("test_ops_security", r"测试|运维|安全|dba|sre|devops|网络工程"),
    ("product_ops_design", r"产品|运营|设计师|ui|ux|交互|视觉|策划"),
    ("sales_marketing_support", r"销售|市场|商务|售前|售后|支持|实施|客服|顾问"),
    ("backend_dev", r"java|后端|服务端|开发|工程师|架构|golang|c\+\+|python"),
]
_DROP = re.compile(r"[\s\-_./\\·•,，、;；:：'\"`()（）\[\]【】{}<>《》!！?？|~～@&*^%$。…—=]+")
_CLAUSE = re.compile(r"[。；;\n！!？?]")
_seen_prefix: set[str] = set()
_lock = threading.Lock()


def _norm_map(text: str) -> tuple[str, list[int]]:
    out, idx = [], []
    for i, ch in enumerate(text):
        for c in unicodedata.normalize("NFKC", ch).lower():
            if not _DROP.fullmatch(c):
                out.append(c)
                idx.append(i)
    return "".join(out), idx


def _h(*parts: str) -> int:
    return int(hashlib.md5("|".join(parts).encode()).hexdigest()[:8], 16)


def load_terms() -> list[tuple[str, str, str]]:
    """(规范化键, 规范名, 类型)，按键长降序（先匹配长词）。"""
    terms: dict[str, tuple[str, str]] = {}
    names = {}
    with (ROOT / "dims" / "skill_seed.csv").open(encoding="utf-8") as f:
        for r in csv.DictReader(f):
            names[r["skill_id"]] = (r["skill_name"], r["skill_type"])
            terms[_norm_map(r["skill_name"])[0]] = names[r["skill_id"]]
    with (ROOT / "dims" / "skill_alias_seed.csv").open(encoding="utf-8") as f:
        for r in csv.DictReader(f):
            if r["norm_key"] and r["skill_id"] in names:
                terms.setdefault(r["norm_key"], names[r["skill_id"]])
    for t in EXTRA_TERMS:
        terms.setdefault(_norm_map(t)[0], (t, "tool"))
    types = {"knowledge": "knowledge", "framework": "framework", "language": "language", "method": "method"}
    out = [(k, n, types.get(t, "tool")) for k, (n, t) in terms.items() if k]
    return sorted(out, key=lambda x: -len(x[0]))


TERMS: list[tuple[str, str, str]] = []


def _short_ok(key: str) -> bool:
    return len(key) >= 2 or not key.isascii()


def extract(user: str, model: str) -> dict:
    title = re.search(r"【岗位名称】(.*)", user)
    title_s = title.group(1) if title else ""
    body = user
    n, idx = _norm_map(body)
    taken = [False] * len(n)
    skills = []
    for key, name, typ in TERMS:
        if not _short_ok(key):
            continue
        start = 0
        while True:
            pos = n.find(key, start)
            if pos < 0:
                break
            end = pos + len(key)
            # 英文短词按词边界：前后不是字母数字
            a, b = idx[pos], idx[end - 1] + 1
            pre = body[a - 1] if a > 0 else " "
            post = body[b] if b < len(body) else " "
            boundary_ok = not (key.isascii() and (pre.isascii() and pre.isalnum() or post.isascii() and post.isalnum()))
            if boundary_ok and not any(taken[pos:end]):
                for i in range(pos, end):
                    taken[i] = True
                ca = max([m.end() for m in _CLAUSE.finditer(body, 0, a)] + [0])
                cm = _CLAUSE.search(body, b)
                cb = cm.start() if cm else len(body)
                clause = body[ca:cb].strip()
                if len(clause) > 30:
                    lo = max(ca, a - 12)
                    clause = body[lo:min(cb, lo + 30)].strip()
                level = "preferred" if re.search(r"优先|加分|了解|plus", clause, re.I) else "required"
                skills.append({"raw": body[a:b], "name": name, "type": typ, "level": level, "evidence": clause})
                break
            start = pos + 1
    seen, uniq = set(), []
    for s in skills:
        if s["name"] not in seen:
            seen.add(s["name"])
            uniq.append(s)
    skills = uniq
    tl = title_s.lower()
    category = next((c for c, pat in CATEGORY_RULES if re.search(pat, tl)), "other")
    if model == "mock-lossy":
        skills = [s for s in skills if _h(model, s["name"], user[:200]) % 4 != 0]
        for s in skills:
            if _h("lv", s["name"], user[:100]) % 10 == 0:
                s["level"] = "preferred" if s["level"] == "required" else "required"
        if _h("hal", user[:300]) % 10 < 3:
            fake = HALLUCINATIONS[_h("which", user[:50]) % len(HALLUCINATIONS)]
            if fake.lower() not in user.lower():
                skills.append({"raw": fake, "name": fake, "type": "tool", "level": "required", "evidence": f"熟悉{fake}开发"})
        if _h("cat", user[:120]) % 7 == 0:
            category = "other"
    if model == "mock-messy":
        for s in skills:
            if _h("para", s["name"], user[:80]) % 5 == 0:
                s["evidence"] = f"要求掌握{s['raw']}相关技能"
    return {"category": category, "skills": skills}


def classify(system: str, user: str) -> dict:
    m = re.search(r"(\[.*\])", user, re.S)
    cands = json.loads(m.group(1)) if m else []
    l1s = re.findall(r"^- (\w+)（", system, re.M)
    items = []
    for c in cands:
        key, ex = c.get("key", ""), (c.get("examples") or [""])[0]
        low = key.lower()
        alias = next((n for n in c.get("near") or [] if _norm_map(n)[0] in (key, re.sub(r"[0-9.]+$", "", key))), "")
        not_skill = bool(re.search(r"能力|经验|专业|学历|福利|优先|开发$", key))
        eg = ("ai_tool" if re.search(r"gpt|copilot|cursor|midjourney|ai", low)
              else "llm_app" if re.search(r"lang|agent|rag|llm|大模型", low) else "none")
        l1 = "llm" if eg != "none" and "llm" in l1s else ("office" if "office" in l1s else (l1s[0] if l1s else ""))
        items.append({"key": key, "is_skill": not not_skill, "alias_of": alias, "name": ex, "type": "tool", "l1": l1,
                      "emerging_group": eg, "learn_cost": 2, "confidence": 0.8, "reason": "规则模拟"})
    return {"items": items}


def t2s(user: str) -> str:
    f = os.environ.get("MOCK_T2S_FILE")
    if f and Path(f).exists():
        for line in Path(f).read_text(encoding="utf-8").splitlines():
            if line.strip():
                q = json.loads(line)
                if q.get("question") and q["question"] in user:
                    return json.dumps({"sql": q.get("sql") or q.get("gold_sql")}, ensure_ascii=False)
    return json.dumps({"sql": "SELECT 1"})


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args) -> None:  # 安静
        pass

    def _send(self, code: int, obj: dict) -> None:
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self) -> None:  # noqa: N802
        if not self.path.endswith("/chat/completions"):
            return self._send(404, {"error": "not found"})
        if self.headers.get("Authorization") != f"Bearer {os.environ.get('MOCK_API_KEY', 'mock-key')}":
            return self._send(401, {"error": {"message": "invalid api key"}})
        req = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        model = req.get("model", "")
        if model == "mock-auth":
            return self._send(401, {"error": {"message": "invalid api key"}})
        err = float(os.environ.get("MOCK_ERR_RATE", "0.02"))
        r = random.random()
        if r < err / 2:
            return self._send(429, {"error": {"message": "rate limit"}})
        if r < err:
            return self._send(500, {"error": {"message": "internal"}})
        time.sleep(random.uniform(0.01, 0.08))
        msgs = req.get("messages") or []
        system = next((m["content"] for m in msgs if m["role"] == "system"), "")
        user = msgs[-1]["content"] if msgs else ""
        if "信息抽取引擎" in system:
            obj = extract(user, model)
            text = json.dumps(obj, ensure_ascii=False)
            if model == "mock-messy":
                k = _h("fmt", user[:200]) % 100
                if k < 10:
                    text = "```json\n" + text + "\n```"
                elif k < 13:
                    text = text[: max(10, len(text) // 2)]
        elif "技能分类专家" in system:
            text = json.dumps(classify(system, user), ensure_ascii=False)
        elif "SQL 生成器" in system:
            text = t2s(user)
        else:
            text = json.dumps({"answer": "mock"})
        prefix = "".join(m["content"] for m in msgs[:-1])
        with _lock:
            hit = prefix in _seen_prefix
            _seen_prefix.add(prefix)
        p_tok = int(sum(len(m["content"]) for m in msgs) / 1.6)
        self._send(200, {
            "id": "mock-" + hashlib.md5(user.encode()).hexdigest()[:8], "object": "chat.completion", "model": model,
            "choices": [{"index": 0, "message": {"role": "assistant", "content": text}, "finish_reason": "stop"}],
            "usage": {"prompt_tokens": p_tok, "completion_tokens": int(len(text) / 1.6),
                      "total_tokens": p_tok + int(len(text) / 1.6),
                      "prompt_cache_hit_tokens": int(len(prefix) / 1.6) if hit else 0},
        })


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=18765)
    args = ap.parse_args()
    TERMS.extend(load_terms())
    srv = ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    print(f"mockllm on 127.0.0.1:{args.port} terms={len(TERMS)}", file=sys.stderr, flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
