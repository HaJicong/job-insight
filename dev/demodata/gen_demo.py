#!/usr/bin/env python3
"""演示数据生成器：虚拟岗位 → 按数仓口径算出 ji_ads 的 29 张回流表 + ads_sync_batch + pipeline_run_log → gzip SQL。

用途：数仓尚未回流时，让后端与前端直接可演示（MariaDB 初始化目录执行，见 deploy/README.md）。
诚实性：全部为程序随机生成——source='demo'、job_id 'demo:NNNNNN'、公司名为音节随机组合的虚构名称、
评测系统名为 demo-*、技能抽取方法为 demo；不含任何真实公司、真实模型名或个人信息。
口径：逐条镜像 warehouse/dml/{dws,ads}/*.sql 与 warehouse/dq/dq_check.sql，阈值取 conf/jobinsight.env.example 的 HV_*；
时间窗、社区发现直接复用 jiwh.nodes.build_window.build 与 jiwh.nodes.skill_community.scope_rows。
固定随机种子：同一参数重复运行，输出逐字节相同。依赖：标准库 + networkx（+ 其自带的 numpy）+ pyyaml。
用法：python dev/demodata/gen_demo.py [--jobs 20000] [--out deploy/mariadb/demo/50_ji_demo.sql.gz]
"""

from __future__ import annotations

import argparse
import csv
import gzip
import hashlib
import io
import json
import math
import os
import random
import re
import sys
from collections import Counter, defaultdict
from decimal import ROUND_HALF_UP, Decimal
from itertools import combinations
from pathlib import Path

import yaml

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "pipeline/src"))
from jiwh.nodes.build_window import build as build_window  # noqa: E402
from jiwh.nodes.skill_community import scope_rows  # noqa: E402
from jiwh.normkey import norm_key  # noqa: E402
from jiwh.tools.gen_export import load_tables  # noqa: E402

SEED = 20260611
EX_METHOD, EX_MODEL, EX_PROMPT, EX_RUN = "demo", "demo-extractor", "skill_extract.v1", "demo"
SUGGEST_MODEL, SUGGEST_PROMPT = "demo-model-A", "skill_classify.v1"
GROUPS = ("ai_tool", "llm_app", "ai_core", "bigdata_base")
TIERS = ("一线", "新一线", "其他", "未知")


# ============================================================ 通用工具
def load_hv() -> dict[str, str]:
    hv = {}
    for line in (REPO / "conf/jobinsight.env.example").read_text(encoding="utf-8").splitlines():
        m = re.match(r"HV_(\w+)=(\S+)", line)
        if m:
            hv[m.group(1)] = m.group(2)
    return hv


HV = load_hv()
MIN_SAL, MAX_SAL = int(HV["min_salary"]), int(HV["max_salary"])
GROUP_N, PREM_N, CITY_N = int(HV["min_group_n"]), int(HV["min_prem_n"]), int(HV["min_city_n"])
PAIR_ALL, PAIR_CAT, PROFILE_N = int(HV["min_pair_all"]), int(HV["min_pair_cat"]), int(HV["min_profile_n"])
WINDOW_N, WINDOW_START = int(HV["min_window_n"]), HV["window_start"]


def hround(x, n):
    """Hive round()：四舍五入（HALF_UP）。"""
    if x is None:
        return None
    return float(Decimal(repr(float(x))).quantize(Decimal(1).scaleb(-n), rounding=ROUND_HALF_UP)) + 0.0  # + 0.0 去掉 -0.0


def percentile(vals: list, p: float):
    """Hive percentile()：精确分位数，(n-1)·p 处线性插值；vals 须已升序。"""
    if not vals:
        return None
    pos = (len(vals) - 1) * p
    lo, hi = math.floor(pos), math.ceil(pos)
    if lo == hi or vals[lo] == vals[hi]:
        return float(vals[lo])
    return (hi - pos) * vals[lo] + (pos - lo) * vals[hi]


def wilson(k: int, n: int) -> tuple[float, float]:
    """与 init.sql 的 ji_wilson_lo / ji_wilson_hi 同一公式（z = 1.96）。"""
    p = k / n
    c = 1.96 * math.sqrt(p * (1 - p) / n + 0.9604 / (n * n))
    return (p + 1.9208 / n - c) / (1 + 3.8416 / n), (p + 1.9208 / n + c) / (1 + 3.8416 / n)


def jnum(x) -> str:
    """CAST(double AS STRING) 的 Java 写法（JSON 列里的数字与 Hive 产出一致）。"""
    x = float(x)
    if x == 0:
        return "0.0"
    if 1e-3 <= abs(x) < 1e7:
        s = repr(x)
        return s if "." in s else s + ".0"
    sign, digits, exp = Decimal(repr(x)).as_tuple()
    ds = "".join(map(str, digits)).rstrip("0") or "0"
    return f"{'-' if sign else ''}{ds[0]}.{ds[1:] or '0'}E{len(digits) + exp - 1}"


def jstr(s) -> str:
    return json.dumps("" if s is None else s, ensure_ascii=False)


def hive_hash(s: str) -> int:
    """Hive hash(string)：Text.hashCode（UTF-8 字节，31 进制，32 位有符号）。"""
    h = 1
    for b in s.encode("utf-8"):
        h = (31 * h + (b - 256 if b > 127 else b)) & 0xFFFFFFFF
    return h - (1 << 32) if h >= 1 << 31 else h


def read_csv(name: str) -> list[dict[str, str]]:
    with open(REPO / "dims" / name, encoding="utf-8", newline="") as f:
        return [{k: (v.strip() if v is not None else "") for k, v in r.items()} for r in csv.DictReader(f)]


def blank(v):
    return v if v not in ("", None) else None


def to_int(v):
    return int(v) if blank(v) is not None else None


def to_float(v):
    return float(v) if blank(v) is not None else None


# ============================================================ 维度种子
D_CATEGORY = read_csv("dim_category.csv")
D_EDU = read_csv("dim_education.csv")
D_BUCKET = read_csv("dim_bucket.csv")
D_CITY = read_csv("dim_city.csv")
D_SKILL = read_csv("skill_seed.csv")
D_ALIAS = read_csv("skill_alias_seed.csv")
D_REL = read_csv("skill_relation_seed.csv")
D_BLOCK = read_csv("skill_blocklist_seed.csv")
D_L1 = {r["l1"]: r["l1_cn"] for r in read_csv("skill_l1.csv")}
D_IND_RULES = read_csv("industry_rules.csv")

CAT = {r["category_code"]: r for r in D_CATEGORY}
EDU_RANK = {r["education_level"]: int(r["edu_rank"]) for r in D_EDU}
EDU_SORT = {r["education_level"]: int(r["sort_no"]) for r in D_EDU}
BUCKET = {(r["bucket_type"], r["bucket_code"]): r for r in D_BUCKET}
CITY = {r["city"]: r for r in D_CITY}
SK = {r["skill_id"]: r for r in D_SKILL}
SK_BY_NAME = {r["skill_name"]: r["skill_id"] for r in D_SKILL}
BLOCK = {r["norm_key"] for r in D_BLOCK}
EXACT: dict[str, tuple[str, str]] = {}
for _r in sorted(D_ALIAS, key=lambda r: (int(r["priority"]), r["rule_id"])):
    if _r["rule_type"] != "regex" and _r["norm_key"]:
        EXACT.setdefault(_r["norm_key"], (_r["skill_id"], _r["rule_id"]))
REGEX = [(re.compile(r["pattern"]), r["skill_id"], r["rule_id"])
         for r in sorted(D_ALIAS, key=lambda r: (int(r["priority"]), r["rule_id"])) if r["rule_type"] == "regex"]


def resolve(raw: str) -> tuple[str, str | None, str | None]:
    """与 dwd_job_skill.sql 的 tmp_keymap 同一规则：黑名单 > exact/manual > regex。"""
    k = norm_key(raw)
    if k in BLOCK:
        return "blocked", None, None
    if k in EXACT:
        return "matched", *EXACT[k]
    for pat, sid, rid in REGEX:
        if pat.search(k):
            return "matched", sid, rid
    return "unmatched", None, None


def industry_l1(raw: str | None) -> str:
    """dim_load.sql 的行业规则：优先级（数字小）→ 关键词更长 → 关键词字典序。"""
    if raw is None:
        return "未分类"
    hits = [r for r in D_IND_RULES if r["keyword"] in raw]
    if not hits:
        return "未分类"
    return min(hits, key=lambda r: (int(r["priority"]), -len(r["keyword"]), r["keyword"]))["industry_l1"]


# ============================================================ 市场设定（虚构，按常识调参）
CATEGORY_SHARE = {"llm_aigc": 6.5, "ai_algorithm": 9, "data_bigdata": 12, "backend_dev": 18, "frontend_dev": 9,
                  "mobile_client_dev": 5, "test_ops_security": 9, "hardware_chip_embedded": 10,
                  "product_ops_design": 10, "sales_marketing_support": 7.5, "other": 4}

# (月份, 2 万岗位时的条数, 当月最大日)：越近越多；2026-06 只抓到 10 日，样本少于时间窗下限，会并入前一窗
MONTHS = [("2025-07", 160, 31), ("2025-08", 200, 31), ("2025-09", 260, 30), ("2025-10", 280, 31), ("2025-11", 330, 30),
          ("2025-12", 370, 31), ("2026-01", 520, 31), ("2026-02", 430, 28), ("2026-03", 1250, 31), ("2026-04", 5300, 30),
          ("2026-05", 9500, 31), ("2026-06", 1400, 10)]
CRAWL_DATES = ["2026-06-10", "2026-06-11"]

TIER1 = {"北京": 12.5, "上海": 12, "深圳": 10, "广州": 5.5}
TIER2 = {"杭州": 5.7, "成都": 4.5, "南京": 3, "武汉": 3, "苏州": 2.8, "西安": 2.4, "合肥": 2, "长沙": 1.9, "重庆": 1.8,
         "天津": 1.6, "郑州": 1.5, "东莞": 1.3, "无锡": 1.3, "宁波": 1.2, "青岛": 1.0}
OTHER_CITIES = ("厦门 福州 济南 珠海 佛山 大连 沈阳 长春 哈尔滨 石家庄 太原 南昌 昆明 贵阳 南宁 常州 南通 嘉兴 绍兴 温州 "
                "金华 台州 湖州 惠州 中山 烟台 潍坊 徐州 扬州 芜湖 洛阳 绵阳 泉州 兰州 海口 乌鲁木齐 呼和浩特 襄阳 宜昌 株洲 "
                "赣州 柳州 桂林 遵义 唐山 保定 廊坊 镇江 泰州 盐城 威海 淄博 临沂 江门 漳州 莆田 银川 西宁 湘潭 德阳").split()
OVERSEAS_CITIES = ["东京", "吉隆坡", "曼谷", "悉尼", "伦敦"]
CITY_TILT = {  # 城市 × 类别的倾斜（城市产业特色）
    "北京": {"llm_aigc": 1.6, "ai_algorithm": 1.4, "data_bigdata": 1.1, "product_ops_design": 1.2, "hardware_chip_embedded": 0.6},
    "上海": {"llm_aigc": 1.3, "ai_algorithm": 1.2, "data_bigdata": 1.15, "product_ops_design": 1.2, "sales_marketing_support": 1.2},
    "深圳": {"hardware_chip_embedded": 1.8, "mobile_client_dev": 1.4, "test_ops_security": 1.1, "product_ops_design": 0.9},
    "广州": {"frontend_dev": 1.2, "product_ops_design": 1.2, "sales_marketing_support": 1.3, "llm_aigc": 0.6},
    "杭州": {"backend_dev": 1.3, "data_bigdata": 1.4, "frontend_dev": 1.2, "product_ops_design": 1.2, "llm_aigc": 1.2,
             "hardware_chip_embedded": 0.6},
    "成都": {"test_ops_security": 1.4, "backend_dev": 1.2, "mobile_client_dev": 1.2, "frontend_dev": 1.1},
    "南京": {"backend_dev": 1.1, "test_ops_security": 1.2, "hardware_chip_embedded": 1.1},
    "武汉": {"hardware_chip_embedded": 1.2, "test_ops_security": 1.2, "frontend_dev": 1.1},
    "西安": {"hardware_chip_embedded": 1.5, "test_ops_security": 1.3},
    "苏州": {"hardware_chip_embedded": 2.0}, "无锡": {"hardware_chip_embedded": 2.0},
    "东莞": {"hardware_chip_embedded": 2.2, "llm_aigc": 0.4}, "合肥": {"hardware_chip_embedded": 1.8},
}
OTHER_TIER_TILT = {"hardware_chip_embedded": 1.25, "sales_marketing_support": 1.5, "other": 1.8, "llm_aigc": 0.3,
                   "ai_algorithm": 0.5, "data_bigdata": 0.7, "backend_dev": 0.85, "mobile_client_dev": 0.8,
                   "test_ops_security": 1.1}
CITY_SAL = {"北京": 1.04, "上海": 1.05, "深圳": 1.02, "广州": 0.88, "杭州": 1.12, "南京": 1.02, "苏州": 1.0, "成都": 0.96,
            "武汉": 0.95, "西安": 0.92, "合肥": 0.95, "厦门": 1.1, "珠海": 1.08}
TIER_SAL = {"一线": 1.0, "新一线": 0.8, "其他": 0.66, "未知": 1.0}
DISTRICTS = {"北京": "海淀区 朝阳区 昌平区 大兴区 东城区 西城区 丰台区", "上海": "浦东新区 徐汇区 闵行区 杨浦区 长宁区 静安区",
             "深圳": "南山区 福田区 宝安区 龙岗区 龙华区", "广州": "天河区 海珠区 番禺区 黄埔区", "杭州": "西湖区 滨江区 余杭区 拱墅区",
             "成都": "高新区 武侯区 锦江区", "南京": "江宁区 雨花台区 鼓楼区 建邺区", "武汉": "洪山区 江夏区 武昌区",
             "西安": "雁塔区 长安区 未央区", "苏州": "工业园区 虎丘区 吴中区"}

EDU_LEVELS = ["不限", "中专及以下", "未注明", "大专", "本科", "硕士", "博士"]
EDU_MIX = {"llm_aigc": [3, 0, 1, 1, 52, 37, 6], "ai_algorithm": [2, 0, 1, 1, 44, 45, 7], "data_bigdata": [5, 0, 2, 8, 70, 14, 1],
           "backend_dev": [6, 0, 2, 12, 72, 8, 0], "frontend_dev": [7, 0, 2, 18, 69, 4, 0], "mobile_client_dev": [6, 0, 2, 15, 71, 6, 0],
           "test_ops_security": [6, 0, 2, 26, 62, 4, 0], "hardware_chip_embedded": [3, 0, 2, 14, 61, 19, 1],
           "product_ops_design": [8, 0, 3, 14, 66, 9, 0], "sales_marketing_support": [14, 2, 4, 33, 45, 2, 0],
           "other": [12, 6, 4, 33, 41, 4, 0]}
EDU_TEXT = {"不限": ["学历不限"], "中专及以下": ["中专/中技"], "未注明": [None], "大专": ["大专", "大专及以上"],
            "本科": ["本科", "本科及以上", "统招本科"], "硕士": ["硕士", "硕士及以上", "研究生"], "博士": ["博士"]}
EDU_CLAUSE = {"不限": "学历不限", "中专及以下": "中专及以上学历", "大专": "大专及以上学历", "本科": "本科及以上学历",
              "硕士": "硕士及以上学历", "博士": "博士学历"}
EDU_SAL = {"不限": 0.82, "中专及以下": 0.62, "未注明": 0.88, "大专": 0.76, "本科": 1.0, "硕士": 1.22, "博士": 1.55}

EXP_CODES = ["e0", "e1", "e2", "e3", "e4", "e5"]
EXP_MIX = {"default": [16, 11, 31, 27, 13, 2], "llm_aigc": [14, 12, 28, 28, 15, 3], "ai_algorithm": [15, 14, 28, 27, 14, 2],
           "product_ops_design": [18, 12, 30, 25, 13, 2], "sales_marketing_support": [30, 14, 30, 18, 7, 1],
           "other": [28, 12, 30, 20, 9, 1]}
EXP_TEXT = {"e0": ("经验不限", None, None), "e1": ("1年以下", 0, 1), "e2": ("1-3年", 1, 3), "e3": ("3-5年", 3, 5),
            "e4": ("5-10年", 5, 10), "e5": ("10年以上", 10, None)}
EXP_CLAUSE = {"e1": "应届生或1年以内经验均可", "e2": "1年以上相关工作经验", "e3": "3年以上相关工作经验",
              "e4": "5年以上相关工作经验", "e5": "10年以上相关工作经验，有团队管理经验"}
EXP_SAL = {"e0": 0.88, "e1": 0.70, "e2": 1.0, "e3": 1.32, "e4": 1.68, "e5": 2.05}
FRESH_P = {"e0": 0.6, "e1": 0.92, "e2": 0.1}

CAT_SAL = {"llm_aigc": 32000, "ai_algorithm": 28000, "data_bigdata": 21000, "backend_dev": 21000, "frontend_dev": 18000,
           "mobile_client_dev": 19000, "test_ops_security": 15500, "hardware_chip_embedded": 19000, "product_ops_design": 17000,
           "sales_marketing_support": 12500, "other": 10000}
SKILL_PREM = {"Flink": .06, "Kafka": .03, "Kubernetes": .05, "Go": .05, "Rust": .08, "大模型微调": .08, "Agent": .05, "RAG": .04,
              "LLM": .05, "vLLM": .08, "Transformer": .04, "推荐算法": .05, "Spark": .03, "Scala": .03, "Verilog": .06, "SOC": .05,
              "数字后端设计": .08, "云原生": .03, "微服务架构": .03, "分布式技术": .03, "ROS": .03, "强化学习": .05, "多模态": .05,
              "AI辅助编程": .03, "AIGC工具": .03, "TypeScript": .02, "PHP": -.05, "JQuery": -.06, "Postman": -.04, "Windows": -.03,
              "CRM": -.03, "AutoCAD": -.03, "HTML": -.04, "CSS": -.03, "Selenium": -.02}

# 行业：类别 → 行业大类权重；原始行业名须能被 industry_rules 映射到对应大类（启动时核对）
CAT_IND = {
    "llm_aigc": {"人工智能": 35, "互联网/IT": 45, "金融": 5, "教育/科研": 5, "汽车/新能源": 5, "半导体/电子": 5},
    "ai_algorithm": {"人工智能": 30, "互联网/IT": 35, "汽车/新能源": 12, "半导体/电子": 6, "智能制造/装备": 7, "金融": 5, "医疗/生物": 5},
    "data_bigdata": {"互联网/IT": 50, "金融": 18, "消费/零售/物流": 10, "人工智能": 6, "通信": 4, "汽车/新能源": 4, "专业服务": 4,
                     "能源/化工/环保": 4},
    "backend_dev": {"互联网/IT": 60, "金融": 15, "消费/零售/物流": 6, "人工智能": 5, "通信": 4, "汽车/新能源": 4, "教育/科研": 3,
                    "医疗/生物": 3},
    "frontend_dev": {"互联网/IT": 65, "金融": 10, "教育/科研": 6, "文化/传媒": 6, "消费/零售/物流": 5, "人工智能": 5, "专业服务": 3},
    "mobile_client_dev": {"互联网/IT": 60, "半导体/电子": 12, "汽车/新能源": 10, "金融": 8, "文化/传媒": 5, "人工智能": 5},
    "test_ops_security": {"互联网/IT": 50, "金融": 12, "通信": 10, "汽车/新能源": 8, "半导体/电子": 8, "专业服务": 6, "医疗/生物": 3,
                          "能源/化工/环保": 3},
    "hardware_chip_embedded": {"半导体/电子": 40, "汽车/新能源": 20, "智能制造/装备": 15, "通信": 10, "医疗/生物": 5,
                               "航空航天/军工": 5, "能源/化工/环保": 5},
    "product_ops_design": {"互联网/IT": 50, "消费/零售/物流": 12, "文化/传媒": 10, "教育/科研": 8, "金融": 8, "人工智能": 6,
                           "医疗/生物": 3, "房地产/建筑": 3},
    "sales_marketing_support": {"互联网/IT": 25, "消费/零售/物流": 20, "专业服务": 12, "半导体/电子": 10, "医疗/生物": 8, "金融": 8,
                                "智能制造/装备": 7, "汽车/新能源": 5, "房地产/建筑": 5},
    "other": {"专业服务": 20, "消费/零售/物流": 20, "智能制造/装备": 15, "能源/化工/环保": 10, "房地产/建筑": 10, "教育/科研": 10,
              "医疗/生物": 10, "航空航天/军工": 5},
}
IND_RAW = {"互联网/IT": ["互联网", "计算机软件", "IT服务", "电子商务", "游戏", "企业服务/技术服务", "云计算/大数据"],
           "人工智能": ["人工智能"], "金融": ["银行", "证券/基金", "保险", "互联网金融", "金融科技"],
           "半导体/电子": ["半导体/芯片", "集成电路", "消费电子", "智能硬件", "计算机硬件"], "通信": ["通信/网络设备", "电信运营"],
           "汽车/新能源": ["新能源汽车", "汽车零部件", "动力电池/储能", "光伏"],
           "智能制造/装备": ["工业自动化", "仪器仪表", "设备制造", "机器人"], "医疗/生物": ["医疗器械", "生物医药", "医疗健康"],
           "教育/科研": ["在线教育", "科研院所"], "消费/零售/物流": ["零售/连锁", "物流/供应链", "食品饮料", "日化用品"],
           "文化/传媒": ["广告/传媒", "影视/文化", "新闻出版"], "专业服务": ["管理咨询", "检测认证", "人力资源服务"],
           "能源/化工/环保": ["电力/能源", "新材料", "环保"], "房地产/建筑": ["房地产", "建筑设计"], "航空航天/军工": ["航空航天"],
           "未分类": [None, "综合型集团", "其他服务业"]}
COMPANY_SUFFIX = {"互联网/IT": "科技 网络科技 信息技术 软件 数据 云计算", "人工智能": "智能 智能科技 智算", "金融": "金融科技 数科 金融信息服务",
                  "半导体/电子": "半导体 微电子 芯片科技 电子", "通信": "通信 通信技术 网络技术", "汽车/新能源": "汽车科技 新能源 智能汽车 能源科技",
                  "智能制造/装备": "智能装备 自动化 精密制造", "医疗/生物": "医疗科技 生物科技 医药", "教育/科研": "教育科技 研究院",
                  "消费/零售/物流": "零售 供应链 物流科技 电子商务", "文化/传媒": "文化传媒 传媒 互动娱乐", "专业服务": "咨询 检测技术 人力资源",
                  "能源/化工/环保": "能源 新材料 环保科技", "房地产/建筑": "置业 建筑科技 城市服务", "航空航天/军工": "航空科技 航天技术",
                  "未分类": "集团 实业 控股"}
NAME_A = "星云澄栖岫汐砚岚槿朔屿珩霁弈曜舟青远拾沐疏鹿映叠纵凌览衔渡溯"
NAME_B = "衡栖澜岫曦泓衍弦序迹境枢野屿禾隅澈垣杉墨汀峦珞棠芮翎琮"
NAME_AVOID = {"沐曦", "云迹", "云杉", "云栖", "青禾", "星曜"}  # 与已知品牌或字号重合的组合，不用


# ------------------------------------------------------------ 岗位方向（track）：标题、职责、技能概率、候选新词
def T(w, titles, duties, skills, anchors="", k=(4, 10), cands="", nt=False):
    def kv(s):
        return [(a, float(b)) for a, b in (x.rsplit(":", 1) for x in s.split())]
    return {"w": w, "titles": titles.split("|"), "duties": duties.split("|"), "skills": kv(skills),
            "anchors": anchors.split(), "k": k, "cands": kv(cands), "nt": nt}


TRACKS = {
    "llm_aigc": [
        T(.40, "大模型应用开发工程师|AI应用开发工程师|LLM应用工程师|AI Agent开发工程师",
          "负责智能问答、知识库助手等应用的设计、开发与上线|负责模型调用链路的编排、评测与效果优化|负责{S}相关模块的工程化落地与性能优化|"
          "与产品和算法团队协作，推动应用在业务场景中规模化落地|沉淀通用组件与开发规范，提升团队交付效率",
          "Python:.95 LLM:.85 RAG:.6 Agent:.55 LangChain:.5 Prompt工程:.45 向量数据库:.35 FastAPI:.25 Dify:.15 LlamaIndex:.15 "
          "Docker:.2 Linux:.2 Java:.1 多模态:.1 Go:.08 MySQL:.15 Redis:.12",
          anchors="LangChain RAG Agent Dify", cands="MCP:.12 LangGraph:.08 Milvus:.004"),
        T(.25, "大模型算法工程师|LLM算法工程师|大模型训练工程师|多模态算法工程师",
          "负责基座模型的预训练、指令微调与对齐训练|负责训练语料的构建、筛选策略与配比实验|跟踪前沿论文与开源进展，推动新方法在业务中验证落地|"
          "负责模型效果评测体系建设与迭代|负责{S}方向的算法研究与优化",
          "Python:.95 PyTorch:.85 Transformer:.6 大模型算法:.5 大模型微调:.6 深度学习:.6 LLM:.5 多模态:.3 自然语言处理:.35 C++:.2 "
          "强化学习:.2 vLLM:.12 Linux:.2 机器学习:.2",
          anchors="大模型微调 多模态 强化学习", cands="DeepSpeed:.12"),
        T(.12, "大模型推理优化工程师|AI Infra工程师|大模型平台研发工程师",
          "负责推理服务的部署、加速与成本优化|负责训练与推理集群的调度、监控与稳定性保障|负责{S}相关的性能剖析与调优|建设模型服务平台，支撑多业务线接入",
          "Python:.8 C++:.6 vLLM:.5 PyTorch:.5 Kubernetes:.45 Docker:.45 LLM:.6 Linux:.5 Go:.2 分布式技术:.3",
          anchors="vLLM Kubernetes", cands="SGLang:.1 DeepSpeed:.05"),
        T(.23, "AIGC产品经理|AI产品经理|Prompt工程师|AIGC运营",
          "负责生成式内容产品的需求调研、方案设计与迭代|负责提示词方案设计与效果评估，持续优化输出质量|跟踪行业动态，挖掘可落地的业务场景|"
          "协同研发与运营推进项目上线并跟踪核心指标",
          "Prompt工程:.6 LLM:.5 AIGC工具:.45 对话式AI工具:.35 Agent:.3 多模态:.2 Axure:.25 数据分析:.3 SQL:.15 Python:.2 AI工具使用:.3",
          k=(2, 8), nt=True, cands="Figma:.06 Excel:.08"),
    ],
    "ai_algorithm": [
        T(.27, "计算机视觉算法工程师|图像算法工程师|视觉感知算法工程师",
          "负责目标检测、分割、跟踪等视觉任务的算法研发|负责模型的训练调优、压缩量化与端侧部署|负责{S}相关算法在业务场景中的落地|构建样本闭环，持续提升线上效果",
          "Python:.9 PyTorch:.7 深度学习:.65 机器视觉:.5 OpenCV:.5 图像处理:.35 C++:.45 CNN:.25 TensorFlow:.2 图像算法:.2 Linux:.2 "
          "Transformer:.2 多模态:.1 ResNet:.1",
          anchors="OpenCV 机器视觉 深度学习"),
        T(.17, "NLP算法工程师|自然语言处理工程师|对话算法工程师",
          "负责文本分类、信息抽取、语义匹配等任务的算法研发|负责对话系统的理解与生成模块优化|负责{S}方向的模型研究与工程落地|搭建评测集与评测流程，量化模型效果",
          "Python:.9 自然语言处理:.75 PyTorch:.7 Transformer:.55 深度学习:.55 机器学习:.4 知识图谱:.2 TensorFlow:.2 LLM:.3 大模型微调:.2",
          anchors="Transformer 知识图谱"),
        T(.17, "推荐算法工程师|搜索算法工程师|广告算法工程师",
          "负责召回、粗排、精排等环节的策略与模型优化|负责用户画像与特征体系建设|通过线上实验持续提升点击率与留存等核心指标|负责{S}相关模型的迭代与上线",
          "Python:.85 推荐算法:.7 机器学习:.65 深度学习:.45 特征工程:.45 Spark:.4 SQL:.35 TensorFlow:.35 PyTorch:.3 Hive:.3 C++:.25 Java:.15",
          anchors="TensorFlow Spark"),
        T(.20, "机器学习工程师|算法工程师|数据挖掘算法工程师|风控算法工程师",
          "负责业务问题的建模与算法方案设计|负责模型的开发、评估、上线与监控|与业务方紧密合作，将模型能力转化为业务收益|负责{S}相关的建模与优化工作",
          "Python:.9 机器学习:.7 数据挖掘:.4 SQL:.45 特征工程:.35 深度学习:.35 Spark:.2 机器学习算法:.2 TensorFlow:.15 PyTorch:.25 数据分析:.2",
          anchors="机器学习 数据挖掘"),
        T(.06, "语音识别算法工程师|语音算法工程师",
          "负责语音前端处理、声学模型与语言模型的研发|负责端到端模型的训练、解码与部署优化|负责{S}相关技术在产品中的落地|持续优化不同场景下的转写准确率",
          "Python:.85 语音识别:.8 深度学习:.65 PyTorch:.6 C++:.35 Transformer:.3 机器学习:.3 DNN:.15 RNN:.15",
          anchors="语音识别"),
        T(.13, "自动驾驶感知算法工程师|规划控制算法工程师|SLAM算法工程师",
          "负责感知、定位或规划控制模块的算法研发|负责多传感器融合方案设计与实车验证|负责{S}相关模块的性能优化|配合测试团队完成仿真与道路测试问题闭环",
          "C++:.8 Python:.7 深度学习:.45 PyTorch:.35 ROS:.3 路径规划:.3 卡尔曼滤波:.25 机器视觉:.3 Linux:.4 运动控制算法:.15 MATLAB:.15",
          anchors="ROS 卡尔曼滤波"),
    ],
    "data_bigdata": [
        T(.36, "大数据开发工程师|数据仓库工程师|数仓开发工程师|数据开发工程师",
          "负责数仓的分层设计、模型开发与指标体系建设|负责离线链路的开发、调度与性能优化|负责质量监控，保障指标口径准确、产出及时|"
          "对接业务需求，沉淀可复用的公共数据层|负责基于{S}的批处理任务开发与优化",
          "SQL:.9 Hive:.8 Spark:.65 Hadoop:.55 数据仓库:.55 数据建模:.45 Python:.5 Java:.35 ETL:.35 HDFS:.2 Flink:.22 Kafka:.18 DataX:.12 "
          "MaxCompute:.12 DATAWORKS:.12 Shell:.2 Scala:.1 Linux:.2 大数据:.15 MySQL:.2 Sqoop:.08 Kettle:.06",
          anchors="Hive Spark Hadoop", cands="Doris:.10 StarRocks:.05 ClickHouse:.05 Iceberg:.03 数据敏感度:.02"),
        T(.14, "实时计算开发工程师|Flink开发工程师|实时数仓工程师",
          "负责实时链路的设计、开发与运维|负责实时指标的计算与监控告警|负责基于{S}的流式计算任务开发与调优|保障实时任务的稳定性与结果一致性",
          "Flink:.85 Kafka:.75 Java:.6 SQL:.6 Spark:.5 Scala:.25 Hive:.35 Redis:.25 HBase:.25 Hadoop:.3 数据仓库:.3 Linux:.25 Python:.3",
          anchors="Flink Kafka", cands="Doris:.12 ClickHouse:.12 Paimon:.06 StarRocks:.06 Iceberg:.04"),
        T(.30, "数据分析师|商业数据分析师|BI分析师|经营分析师",
          "负责业务核心指标的监控、拆解与异动归因|搭建经营看板与专题报告，支持管理层决策|通过实验设计与评估支持产品和运营优化|与业务团队协作，推动精细化运营",
          "SQL:.9 Python:.6 数据分析:.75 数据可视化:.4 Tableau:.3 Power-BI:.25 BI:.25 FineBI:.12 数据挖掘:.2 Hive:.25 MySQL:.2 SAS:.06 机器学习:.1",
          k=(3, 9), cands="Excel:.25 数据敏感度:.06"),
        T(.12, "数据治理工程师|数据平台研发工程师|数据架构师",
          "负责元数据、标准规范与质量体系建设|负责平台功能的设计与研发|推动资产盘点与分级分类管理|负责{S}相关平台能力的建设与优化",
          "数据治理:.7 SQL:.7 数据仓库:.5 Hive:.45 Spark:.4 Java:.45 Python:.4 数据建模:.4 数据安全:.2 数据清洗:.2 Kubernetes:.1 Hadoop:.35 ETL:.3",
          anchors="Hive Spark"),
        T(.08, "爬虫工程师|数据采集工程师",
          "负责多源网页与应用信息的抓取策略设计|负责抓取系统的稳定性与效率优化|负责抓取结果的解析、去重与入库|负责{S}相关的抓取框架开发与维护",
          "Python:.95 爬虫开发:.6 Scrapy:.45 数据采集:.4 requests:.35 反爬虫:.35 分布式爬虫:.2 MySQL:.35 Redis:.3 MongoDB:.25 数据清洗:.25 "
          "Selenium:.2 Linux:.2",
          anchors="Scrapy"),
    ],
    "backend_dev": [
        T(.50, "Java开发工程师|Java后端开发工程师|后端开发工程师|服务端开发工程师",
          "负责核心业务系统的需求分析、设计与编码实现|负责服务的性能优化、稳定性保障与线上问题排查|参与技术方案评审，编写设计文档|"
          "负责基于{S}的服务端模块开发与维护|持续优化系统架构，提升可扩展性",
          "Java:.95 SpringBoot:.75 MySQL:.75 Redis:.65 Spring:.45 Mybatis:.4 SpringCloud:.35 微服务架构:.35 消息队列:.3 Kafka:.25 Linux:.4 "
          "分布式技术:.25 Docker:.2 Nginx:.15 ElasticSearch:.15 Kubernetes:.1 SQL:.2 RESTful:.1 Oracle:.08 MongoDB:.1 Tomcat:.1 SpringMVC:.12",
          anchors="SpringBoot SpringCloud Spring", cands="Spring_Boot_3:.04 MySQL8:.03"),
        T(.16, "Go开发工程师|Golang后端开发工程师|云原生开发工程师",
          "负责高并发后端服务的设计与开发|负责服务治理、可观测性与稳定性建设|负责基于{S}的平台组件研发|参与系统架构演进与性能优化",
          "Go:.95 MySQL:.6 Redis:.55 Kubernetes:.45 Docker:.45 微服务架构:.4 Linux:.5 Kafka:.25 消息队列:.2 云原生:.2 ElasticSearch:.1 "
          "Python:.15 PostgreSQL:.12 分布式技术:.25",
          anchors="Kubernetes Go", cands="gRPC:.18 Prometheus:.06"),
        T(.14, "Python开发工程师|Python后端工程师",
          "负责后端服务与内部平台的设计开发|负责接口设计、存储方案与性能优化|负责{S}框架下的业务功能开发|编写自动化脚本，提升研发与运维效率",
          "Python:.95 Django:.45 Flask:.35 FastAPI:.3 MySQL:.6 Redis:.45 Linux:.45 Docker:.3 PostgreSQL:.2 MongoDB:.15 RESTful:.15",
          anchors="Django Flask FastAPI"),
        T(.12, "C++开发工程师|C++服务端开发工程师|音视频开发工程师",
          "负责高性能服务端程序的设计与开发|负责核心模块的性能剖析与优化|负责{S}相关模块的研发与维护|参与系统架构设计与关键技术攻关",
          "C++:.95 Linux:.7 TCP:.35 分布式技术:.25 Redis:.3 MySQL:.35 Python:.2 音视频开发:.15 FFmpeg:.12 Go:.1 Shell:.15 消息队列:.1",
          anchors="FFmpeg"),
        T(.08, "PHP开发工程师|全栈开发工程师",
          "负责网站与管理后台的功能开发|负责前后端联调与线上问题处理|负责{S}项目的日常迭代与维护|参与技术选型与代码评审",
          "PHP:.7 MySQL:.75 JavaScript:.4 Vue:.35 Laravel:.25 ThinkPHP:.2 Linux:.35 Redis:.35 Nginx:.25 Node.js:.25 HTML:.2 Go:.1",
          anchors="Laravel ThinkPHP"),
    ],
    "frontend_dev": [
        T(.76, "前端开发工程师|Web前端开发工程师|高级前端工程师",
          "负责产品前端页面与交互功能的开发|与设计、后端协作，保证页面体验与性能|负责前端工程化与组件库建设|负责基于{S}的中后台系统开发",
          "JavaScript:.9 Vue:.7 TypeScript:.55 React:.45 HTML:.55 CSS:.55 Node.js:.25 Echarts:.12 uni-app:.12 JQuery:.1 Redux:.08 Next.js:.08",
          anchors="Vue React", cands="Webpack:.12 Vite:.08"),
        T(.12, "可视化前端工程师|WebGL开发工程师|三维可视化工程师",
          "负责大屏与三维场景的前端开发|负责渲染性能优化与交互体验提升|负责基于{S}的图表与场景组件研发|与产品协作完成大屏方案设计",
          "JavaScript:.85 Three.js:.55 WebGL:.5 Echarts:.45 Vue:.45 TypeScript:.4 Shader:.15 OpenGL:.1 HTML:.3 CSS:.3",
          anchors="Three.js Echarts WebGL"),
        T(.12, "小程序开发工程师|跨端开发工程师",
          "负责小程序与跨端应用的开发与维护|负责多端适配与性能优化|负责基于{S}的业务功能开发|参与前端规范与公共组件建设",
          "JavaScript:.85 uni-app:.5 Taro:.35 Vue:.6 React:.3 TypeScript:.35 Flutter:.15 HTML:.4 CSS:.4",
          anchors="uni-app Taro"),
    ],
    "mobile_client_dev": [
        T(.38, "Android开发工程师|安卓开发工程师",
          "负责移动应用的功能开发与版本迭代|负责应用性能、稳定性与包体积优化|负责{S}相关模块的设计与实现|跟进新系统特性，提升用户体验",
          "Android:.95 Java:.7 Kotlin:.6 RxJava:.15 C++:.2 Flutter:.15 SDK:.15 Linux:.1",
          anchors="Kotlin Android", cands="Jetpack_Compose:.12"),
        T(.22, "iOS开发工程师|iOS高级开发工程师",
          "负责移动应用的功能开发与维护|负责应用性能优化与崩溃治理|负责{S}相关模块的设计与实现|参与客户端技术方案评审",
          "Swift:.8 Objective-C:.65 Flutter:.12 SDK:.15 C++:.1",
          k=(2, 8), anchors="Swift", cands="SwiftUI:.15"),
        T(.18, "鸿蒙开发工程师|HarmonyOS应用开发工程师|Flutter开发工程师",
          "负责鸿蒙与跨端应用的开发与适配|负责应用架构设计与公共组件沉淀|负责基于{S}的业务功能开发|配合测试完成版本发布",
          "ArkTS:.6 Flutter:.5 TypeScript:.4 JavaScript:.3 Android:.4 Java:.3 Kotlin:.2",
          k=(3, 8), anchors="ArkTS Flutter"),
        T(.22, "客户端开发工程师|C++客户端开发工程师|Unity开发工程师|游戏客户端开发工程师",
          "负责桌面客户端或游戏客户端的功能开发|负责渲染、内存与启动性能优化|负责基于{S}的模块开发与维护|参与客户端架构设计与技术预研",
          "C++:.7 Qt:.4 C#:.35 Unity:.3 Lua:.2 OpenGL:.15 UE5:.15 Windows:.2 Electron:.12 MFC:.1 WPF:.1 Shader:.1",
          k=(3, 10), anchors="Qt Unity"),
    ],
    "test_ops_security": [
        T(.36, "测试工程师|软件测试工程师|测试开发工程师|自动化测试工程师",
          "负责产品功能、接口与性能测试，保障版本质量|负责测试用例设计、执行与缺陷跟踪|负责自动化测试框架与测试平台建设|负责基于{S}的自动化测试脚本开发",
          "Python:.6 Linux:.5 SQL:.4 Selenium:.35 Jmeter:.35 Postman:.3 Java:.25 MySQL:.25 Shell:.2 JIRA:.2 Appium:.15 Jenkins:.15 "
          "LoadRunner:.1 Docker:.1",
          anchors="Selenium Jmeter Python"),
        T(.30, "运维工程师|SRE工程师|DevOps工程师|云平台运维工程师",
          "负责线上系统的部署、监控与故障处理|负责持续集成与发布流程建设|负责基于{S}的基础设施自动化运维|推动可观测性与容量规划建设，保障服务稳定",
          "Linux:.9 Shell:.6 Docker:.5 Kubernetes:.5 Python:.45 Nginx:.35 MySQL:.35 Jenkins:.3 Ansible:.2 Zabbix:.2 Redis:.2 云计算:.2 "
          "ELK:.15 云原生:.15 Windows:.15 Go:.1 TCP:.1 AWS:.08 Azure:.05 KVM:.05 Saltstack:.05 Nagios:.04",
          anchors="Kubernetes Ansible Docker", cands="Prometheus:.25 Grafana:.18"),
        T(.16, "网络安全工程师|安全运维工程师|渗透测试工程师|安全研发工程师",
          "负责业务系统的安全评估与渗透测试|负责安全事件的监测、响应与溯源分析|推动安全基线建设与漏洞闭环管理|负责{S}相关的安全能力建设",
          "网络安全:.75 Linux:.55 Python:.45 漏洞挖掘:.35 信息安全:.35 代码审计:.25 TCP:.2 HTTP:.2 Shell:.2 Windows:.2 数据安全:.15 "
          "信息安全管理:.1 Java:.1",
          anchors="代码审计 漏洞挖掘"),
        T(.10, "网络工程师|网络运维工程师",
          "负责园区与机房网络的规划、部署与维护|负责网络故障排查与性能优化|编写网络架构与变更文档|负责{S}相关的网络方案实施",
          "TCP:.5 BGP:.3 OSPF:.3 Linux:.4 HTTP:.15 Windows:.2 Shell:.15 Python:.15 SDN:.1 VXLAN:.1 WiFi:.1",
          k=(3, 8), anchors="BGP OSPF"),
        T(.08, "数据库管理员|数据库运维工程师",
          "负责生产库的安装部署、备份恢复与高可用建设|负责慢查询分析与性能调优|制定表设计规范并参与结构评审|负责{S}相关的运维自动化工具建设",
          "MySQL:.85 Linux:.55 Oracle:.45 DBA:.4 SQL:.4 数据库运维:.35 PostgreSQL:.3 Redis:.3 Shell:.35 数据库优化:.3 MongoDB:.2 GaussDB:.1",
          anchors="MySQL Oracle"),
    ],
    "hardware_chip_embedded": [
        T(.36, "嵌入式软件工程师|嵌入式开发工程师|单片机开发工程师|驱动开发工程师",
          "负责嵌入式产品的软件设计、编码与调试|负责外设驱动与通信协议的开发|配合硬件完成板级调试与问题定位|负责基于{S}平台的软件开发",
          "C:.9 Linux:.5 STM32:.35 ARM:.35 嵌入式软件开发:.4 MCU:.3 底层驱动:.3 C++:.35 RTOS:.25 FreeRTOS:.2 嵌入式技术:.15 Keil:.12 "
          "Python:.15 Shell:.1 PCIe:.05 ALSA:.03",
          anchors="STM32 ARM FreeRTOS"),
        T(.22, "硬件工程师|电子工程师|硬件开发工程师|PCB设计工程师",
          "负责产品硬件方案设计、原理图与器件选型|负责硬件调试、测试与问题分析|配合结构与软件完成整机联调|负责{S}相关的设计与验证工作",
          "电路设计:.6 模拟电路:.45 PCB:.45 数字电路:.35 C:.3 MCU:.2 嵌入式硬件开发:.2 Cadence:.2 STM32:.15 Protel:.1 FPGA:.1 ADC:.1 "
          "Multisim:.08 DAC:.06",
          k=(3, 10), anchors="PCB"),
        T(.20, "数字IC设计工程师|数字IC验证工程师|模拟IC设计工程师|FPGA开发工程师",
          "负责芯片模块的架构定义与设计实现|负责验证环境搭建、用例编写与覆盖率收敛|配合后端完成时序收敛与流片支持|负责基于{S}的逻辑设计与仿真",
          "Verilog:.7 FPGA:.35 数字电路:.3 EDA:.3 SOC:.25 Cadence:.25 Synopsys:.2 TCL:.2 Python:.2 数字前端设计:.2 数字前端验证:.2 "
          "模拟电路:.2 Perl:.15 VHDL:.15 数字后端设计:.12 RISC-V:.1 模拟版图设计:.08",
          anchors="Verilog FPGA"),
        T(.12, "汽车电子软件工程师|PLC工程师|电气工程师|自动化工程师",
          "负责控制系统的软件开发与现场调试|负责电气方案设计与图纸绘制|配合项目完成设备联调与验收|负责基于{S}的控制程序开发",
          "C:.55 PLC:.45 MATLAB:.3 Autosar:.3 Simulink:.25 Modbus:.2 MCU:.2 嵌入式软件开发:.2 AutoCAD:.2 CAPL:.15 DSP:.15",
          k=(3, 9), anchors="PLC Simulink"),
        T(.10, "机器人软件工程师|无人机飞控工程师|运动控制工程师",
          "负责整机控制软件的研发|负责定位、导航与控制策略的工程实现|负责{S}相关模块的开发与联调|配合整机完成测试与问题闭环",
          "C++:.75 ROS:.55 Python:.5 Linux:.45 机器人:.3 运动控制算法:.3 路径规划:.3 卡尔曼滤波:.2 PID:.2 ROS2:.2 MATLAB:.2 机器人算法:.15 "
          "无人机飞控系统:.12 工业机器人:.12 SolidWorks:.1 人形机器人:.08 RTK:.06 多旋翼无人机:.05",
          anchors="ROS ROS2"),
    ],
    "product_ops_design": [
        T(.42, "产品经理|B端产品经理|数据产品经理|AI产品经理|产品助理",
          "负责产品需求调研、竞品研究与功能规划|输出产品原型与需求文档，推动研发落地|跟踪核心指标与用户反馈，持续迭代产品|协调设计、研发、测试等团队保障版本按期上线",
          "Axure:.55 数据分析:.45 SQL:.25 Visio:.15 JIRA:.15 SaaS:.12 BI:.08 CRM:.08 ERP:.06 数据可视化:.06 Python:.06",
          k=(1, 6), nt=True, cands="Figma:.08 墨刀:.08 Excel:.12 PMP:.03"),
        T(.33, "产品运营|用户运营|数据运营|内容运营|电商运营",
          "负责用户增长与活跃留存策略的制定与执行|负责活动策划、内容规划与效果复盘|搭建运营指标体系，定期输出运营报告|与产品协作推动功能优化与体验提升",
          "数据分析:.6 SQL:.2 BI:.08 数据可视化:.1",
          k=(0, 4), nt=True, cands="Excel:.3 数据敏感度:.08 执行力:.06"),
        T(.12, "UI设计师|交互设计师|视觉设计师|用户体验设计师",
          "负责产品界面的视觉与交互设计|输出设计规范并维护设计组件库|参与用户研究，持续优化体验细节|与研发紧密配合，保证设计还原度",
          "Axure:.4 HTML:.15 CSS:.2 AIGC工具:.2 数据可视化:.08",
          k=(0, 4), nt=True, cands="Figma:.45 墨刀:.1"),
        T(.13, "项目经理|IT项目经理|技术项目经理",
          "负责项目计划制定、进度跟踪与风险管理|协调各方资源，推动项目按期交付|组织需求评审、上线复盘等关键节点|输出项目周报与交付文档",
          "JIRA:.35 SQL:.25 Visio:.2 数据分析:.2 ERP:.15 SaaS:.1 Linux:.1 MySQL:.1",
          k=(1, 6), nt=True, cands="PMP:.3 Excel:.12"),
    ],
    "sales_marketing_support": [
        T(.30, "售前工程师|解决方案工程师|解决方案架构师",
          "负责客户需求沟通与解决方案编写|负责产品演示、技术交流与投标支持|配合销售推进项目落地|沉淀行业方案与成功案例",
          "云计算:.3 SaaS:.25 Linux:.25 人工智能:.2 数据分析:.2 大数据:.15 Visio:.15 物联网:.1 CRM:.1 ERP:.1 网络安全:.1 LLM:.08 Kubernetes:.05",
          k=(1, 7), nt=True, cands="PMP:.04 Excel:.06"),
        T(.35, "技术支持工程师|实施工程师|现场应用工程师|客户成功经理",
          "负责产品的安装部署、培训与上线支持|负责客户问题的受理、排查与跟踪闭环|收集客户反馈并推动产品改进|编写实施文档与常见问题手册",
          "Linux:.45 SQL:.45 MySQL:.3 Windows:.3 ERP:.2 Oracle:.15 Shell:.15 MES:.1 SAP:.1 CRM:.1 Python:.1 WMS:.08 MCU:.06 TCP:.1",
          k=(1, 7), nt=True, cands="Excel:.1"),
        T(.35, "销售经理|大客户销售|渠道销售经理|市场专员|新媒体营销专员",
          "负责目标客户开发与商机跟进|完成销售目标并维护客户关系|负责市场活动策划与品牌推广|研究市场动态并反馈产品需求",
          "CRM:.35 数据分析:.25 SaaS:.12",
          k=(0, 3), nt=True, cands="Excel:.2 执行力:.1"),
    ],
    "other": [
        T(.45, "人力资源专员|招聘专员|行政专员|财务专员|采购专员",
          "负责日常事务的组织、执行与跟进|负责相关流程的优化与制度落地|协助部门完成统计与报表整理|做好内外部沟通协调工作",
          "ERP:.25 SAP:.1 数据分析:.2",
          k=(0, 3), nt=True, cands="Excel:.35 执行力:.06"),
        T(.45, "机械工程师|结构工程师|工艺工程师|质量工程师|仿真工程师|光学工程师",
          "负责产品结构或工艺方案设计|负责图纸绘制、物料清单与技术文件编制|参与样机试制、测试与量产导入|配合解决生产与质量问题",
          "AutoCAD:.5 SolidWorks:.45 CAD:.25 ANSYS:.2 catia:.15 MATLAB:.15 PLM:.1 MES:.1 Zemax:.08 Simulink:.05",
          k=(1, 6)),
        T(.10, "GIS开发工程师|测绘工程师",
          "负责地理信息的处理与制图|负责空间分析与专题应用开发|负责{S}相关的工具与插件开发|配合项目完成成果交付",
          "ArcGIS:.6 Python:.4 QGIS:.3 AutoCAD:.2 SQL:.2 PostgreSQL:.15 JavaScript:.1",
          k=(2, 6), anchors="ArcGIS QGIS"),
    ],
}

# 技能在方向内的出现概率随时间变化：乘数 a + b·t（t = 0 表示 2025-07，1 表示 2026-06）
TREND = {"Agent": (0.5, 1.0), "Dify": (0.4, 1.3), "RAG": (0.7, 0.6), "LangChain": (1.1, -0.3), "Prompt工程": (1.15, -0.3),
         "多模态": (0.7, 0.6), "大模型微调": (0.8, 0.4), "vLLM": (0.6, 0.8), "TensorFlow": (1.25, -0.5), "PyTorch": (0.9, 0.2),
         "Hadoop": (1.1, -0.2), "JQuery": (1.2, -0.4), "TypeScript": (0.85, 0.3), "ArkTS": (0.6, 0.8), "MCP": (0.1, 1.8),
         "LangGraph": (0.3, 1.4)}
# 新兴技能注入：非大模型类别出现大模型应用 / AI 工具技能的概率 a + b·t（AI 工具用 t^1.3，前低后陡）
LLM_INJ = {"ai_algorithm": (.10, .25), "backend_dev": (.02, .12), "data_bigdata": (.02, .10), "frontend_dev": (.01, .06),
           "mobile_client_dev": (.005, .03), "test_ops_security": (.01, .05), "hardware_chip_embedded": (.003, .02),
           "product_ops_design": (.02, .12), "sales_marketing_support": (.01, .06), "other": (0, .01)}
LLM_POOL = [("LLM", 30, 0), ("RAG", 16, .5), ("Agent", 14, 1.2), ("Prompt工程", 14, -.3), ("LangChain", 8, 0), ("Dify", 5, 1.5),
            ("向量数据库", 5, .3), ("大模型微调", 4, 0), ("多模态", 4, .5)]
TOOL_INJ = {"frontend_dev": (.02, .28), "backend_dev": (.015, .22), "mobile_client_dev": (.01, .18), "test_ops_security": (.01, .16),
            "data_bigdata": (.015, .18), "llm_aigc": (.03, .22), "ai_algorithm": (.01, .12), "hardware_chip_embedded": (.003, .05),
            "product_ops_design": (.03, .32), "sales_marketing_support": (.02, .18), "other": (.005, .06)}
TOOL_POOL = {"dev": [("AI辅助编程", 70), ("AI工具使用", 18), ("对话式AI工具", 12)],
             "biz": [("AIGC工具", 35), ("对话式AI工具", 25), ("AI工具使用", 40)],
             "misc": [("AI工具使用", 60), ("对话式AI工具", 40)]}

# 技能原文写法：有时用别名（启动时逐个核对能归一到同一技能）
ALIAS_SURF = {"Go": ["Golang"], "Kubernetes": ["K8s", "k8s"], "JavaScript": ["JS", "ES6"], "Vue": ["Vue.js", "Vue3"],
              "React": ["React.js"], "C": ["C语言"], "Shell": ["Shell脚本"], "PostgreSQL": ["Postgres"], "自然语言处理": ["NLP"],
              "机器视觉": ["计算机视觉"], "LLM": ["大模型", "大语言模型"], "Agent": ["智能体", "AI Agent"], "RAG": ["检索增强生成"],
              "Prompt工程": ["提示词工程", "Prompt Engineering"], "MCU": ["单片机"], "Python": ["Python3"], "HTML": ["HTML5"],
              "CSS": ["CSS3"], "Java": ["Java8"], "C++": ["C++11"], "MaxCompute": ["ODPS"], "AI辅助编程": ["AI编程工具", "AI代码助手"],
              "AIGC工具": ["AI绘画"], "对话式AI工具": ["AI对话工具"], "AI工具使用": ["AI工具"], "爬虫开发": ["网络爬虫", "数据爬虫"],
              "嵌入式软件开发": ["嵌入式开发"], "UE5": ["虚幻引擎", "Unreal Engine"], "多模态": ["多模态算法"],
              "SpringBoot": ["Spring Boot"], "SpringCloud": ["Spring Cloud"], "Power-BI": ["Power BI"], "Node.js": ["NodeJS"],
              "Mybatis": ["MyBatis"], "Jmeter": ["JMeter"], "DATAWORKS": ["DataWorks"], "PyTorch": ["Pytorch"],
              "TensorFlow": ["Tensorflow"], "Echarts": ["ECharts"]}

# 字典外的新词：进入 skill_candidate，附 T2 风格建议（格式同 jiwh/llm/suggest.py 的 to_suggestion）
CAND_INFO = {
    "Doris": (["Doris", "doris"], "new", dict(type="tool", l1="bigdata", emerging_group="none", learn_cost=3), .92, "MPP 分析型数据库"),
    "ClickHouse": (["ClickHouse", "Clickhouse"], "new", dict(type="tool", l1="database", emerging_group="none", learn_cost=3), .93, "列式 OLAP 数据库"),
    "StarRocks": (["StarRocks", "Starrocks"], "new", dict(type="tool", l1="bigdata", emerging_group="none", learn_cost=3), .90, "MPP 分析型数据库"),
    "Iceberg": (["Iceberg"], "new", dict(type="tool", l1="bigdata", emerging_group="none", learn_cost=3), .86, "数据湖表格式"),
    "Paimon": (["Paimon"], "new", dict(type="tool", l1="bigdata", emerging_group="none", learn_cost=4), .80, "流式数据湖存储"),
    "gRPC": (["gRPC", "grpc"], "new", dict(type="framework", l1="backend", emerging_group="none", learn_cost=3), .90, "高性能 RPC 框架"),
    "Prometheus": (["Prometheus", "prometheus"], "new", dict(type="tool", l1="devops", emerging_group="none", learn_cost=2), .94, "监控告警系统"),
    "Grafana": (["Grafana"], "new", dict(type="tool", l1="devops", emerging_group="none", learn_cost=2), .93, "监控可视化面板"),
    "Figma": (["Figma", "figma"], "new", dict(type="tool", l1="product_design", emerging_group="none", learn_cost=2), .95, "界面设计协作工具"),
    "墨刀": (["墨刀"], "new", dict(type="tool", l1="product_design", emerging_group="none", learn_cost=1), .88, "原型设计工具"),
    "MCP": (["MCP", "mcp"], "new", dict(type="method", l1="llm", emerging_group="llm_app", learn_cost=2), .87, "大模型工具调用协议"),
    "LangGraph": (["LangGraph", "Langgraph"], "new", dict(type="framework", l1="llm", emerging_group="llm_app", learn_cost=3), .85, "智能体编排框架"),
    "DeepSpeed": (["DeepSpeed", "Deepspeed"], "new", dict(type="framework", l1="llm", emerging_group="llm_app", learn_cost=4), .88, "分布式训练框架"),
    "SGLang": (["SGLang"], "new", dict(type="framework", l1="llm", emerging_group="llm_app", learn_cost=4), .84, "推理服务引擎"),
    "Webpack": (["Webpack", "webpack"], "new", dict(type="tool", l1="frontend", emerging_group="none", learn_cost=2), .95, "前端构建工具"),
    "Vite": (["Vite"], "new", dict(type="tool", l1="frontend", emerging_group="none", learn_cost=2), .93, "前端构建工具"),
    "Jetpack_Compose": (["Jetpack Compose", "JetpackCompose"], "new", dict(type="framework", l1="frontend", emerging_group="none", learn_cost=3), .90, "声明式 UI 框架"),
    "SwiftUI": (["SwiftUI"], "new", dict(type="framework", l1="frontend", emerging_group="none", learn_cost=3), .90, "声明式 UI 框架"),
    "Excel": (["Excel", "excel", "EXCEL"], "new", dict(type="tool", l1="office", emerging_group="none", learn_cost=1), .96, "办公表格软件"),
    "PMP": (["PMP"], "new", dict(type="knowledge", l1="domain", emerging_group="none", learn_cost=3), .82, "项目管理资格证书"),
    "Spring_Boot_3": (["Spring Boot 3", "SpringBoot3"], "alias", "SpringBoot", .91, "版本号写法"),
    "MySQL8": (["MySQL8", "MySQL 8"], "alias", "MySQL", .90, "版本号写法"),
    "Milvus": (["Milvus"], "alias", "向量数据库", .70, "向量数据库产品"),
    "执行力": (["执行力"], "block", None, .90, "软素质，不是硬技能"),
    "数据敏感度": (["数据敏感度"], "block", None, .85, "能力描述，不是具体技能"),
}
CAND_CLAUSE = {"执行力": "执行力强，结果导向", "数据敏感度": "具备较强的数据敏感度"}

REQ_T = {1: ["熟练掌握{A}", "精通{A}，具备扎实的编程基础", "熟悉{A}的使用及原理", "具备{A}开发经验", "能熟练使用{A}完成日常工作",
             "有扎实的{A}基础"],
         2: ["熟练掌握{A}和{B}", "熟悉{A}、{B}等技术", "具备{A}及{B}实际项目经验", "掌握{A}，熟悉{B}"],
         3: ["熟悉{A}、{B}、{C}等常用技术栈", "熟练使用{A}、{B}及{C}"]}
REQ_NT = {1: ["熟练使用{A}", "具备{A}能力", "能够熟练运用{A}开展工作"], 2: ["熟练使用{A}、{B}等工具", "具备{A}与{B}相关经验"],
          3: ["熟练使用{A}、{B}、{C}等工具"]}
PREF_T = {1: ["熟悉{A}者优先", "有{A}使用经验者优先", "了解{A}者加分", "有{A}相关项目经验者优先考虑"],
          2: ["有{A}、{B}经验者优先", "熟悉{A}或{B}者优先", "了解{A}、{B}者加分"]}
EMERG_T = {("llm", "required"): ["熟悉{A}应用开发", "具备{A}相关落地经验"],
           ("llm", "preferred"): ["有{A}相关项目经验者优先", "了解{A}者加分"],
           ("tool", "required"): ["能熟练使用{A}提升工作效率", "具备使用{A}辅助日常工作的习惯"],
           ("tool", "preferred"): ["善用{A}提升效率者优先", "有{A}实践经验者优先"]}
SOFT = ["具备良好的沟通表达能力和团队协作意识", "责任心强，能承受一定的工作压力", "对新技术保持好奇，具备较强的自驱力",
        "逻辑清晰，善于定位和解决问题", "有良好的文档习惯和代码规范意识", "能适应快节奏的工作环境"]
SOFT_NT = ["具备良好的沟通表达能力和团队协作意识", "责任心强，能承受一定的工作压力", "逻辑清晰，善于总结与复盘", "能适应快节奏的工作环境"]
MAJOR = {"hardware_chip_embedded": "，电子、通信、自动化等相关专业", "llm_aigc": "，计算机、数学、统计等相关专业",
         "ai_algorithm": "，计算机、数学、统计等相关专业"}


# ============================================================ 启动核对
def check_config() -> None:
    errs = []
    names = {n for trs in TRACKS.values() for tr in trs for n, _ in tr["skills"]} | {n for n, *_ in LLM_POOL} \
        | {n for pool in TOOL_POOL.values() for n, _ in pool} | set(SKILL_PREM) | set(ALIAS_SURF)
    errs += [f"技能不在 dim_skill：{n}" for n in sorted(names) if n not in SK_BY_NAME]
    for name, surfs in ALIAS_SURF.items():
        for s in surfs:
            if name in SK_BY_NAME and resolve(s)[1] != SK_BY_NAME[name]:
                errs.append(f"别名写法 {s} 不能归一到 {name}")
    for name in SK_BY_NAME:
        if resolve(name)[1] != SK_BY_NAME[name]:
            errs.append(f"标准名 {name} 不能归一到自身")
    for key, (raws, kind, target, *_) in CAND_INFO.items():
        keys = {norm_key(r) for r in raws}
        if len(keys) != 1 or any(resolve(r)[0] != "unmatched" for r in raws):
            errs.append(f"候选 {key} 的写法须同一 norm_key 且不在字典与黑名单内：{raws}")
        if kind == "alias" and target not in SK_BY_NAME:
            errs.append(f"候选 {key} 的别名目标不存在：{target}")
    cands = {c for trs in TRACKS.values() for tr in trs for c, _ in tr["cands"]}
    errs += [f"未定义的候选：{c}" for c in sorted(cands - set(CAND_INFO))]
    for l1, raws in IND_RAW.items():
        errs += [f"行业 {r} 映射为 {industry_l1(r)}，期望 {l1}" for r in raws if industry_l1(r) != l1]
    for c in list(TIER1) + list(TIER2) + OTHER_CITIES:
        if c not in CITY:
            errs.append(f"城市不在 dim_city：{c}")
    # 固定文本（职责、通用要求）不得出现字典技能写法：技能只经模板插入，证据与技能一一对应
    terms = sorted(k for k in EXACT if len(k) >= 2)
    fixed = [d.replace("{S}", "") for trs in TRACKS.values() for tr in trs for d in tr["duties"]]
    fixed += SOFT + SOFT_NT + list(EDU_CLAUSE.values()) + list(EXP_CLAUSE.values()) + list(MAJOR.values()) + list(CAND_CLAUSE.values())
    fixed += [t.replace("{A}", "").replace("{B}", "").replace("{C}", "")
              for d in (REQ_T, REQ_NT, PREF_T) for ts in d.values() for t in ts] + [t.replace("{A}", "") for ts in EMERG_T.values() for t in ts]
    for text in fixed:
        k = norm_key(text)
        for term in terms:
            hit = re.search(rf"(?<![a-z0-9]){re.escape(term)}(?![a-z0-9])", k) if term.isascii() else term in k
            if hit:
                errs.append(f"固定文本含字典词「{term}」：{text}")
    if errs:
        raise SystemExit("配置核对失败：\n  " + "\n  ".join(errs))


# ============================================================ 生成虚拟岗位
class Gen:
    def __init__(self, n_jobs: int):
        self.rng = random.Random(SEED)
        self.n = n_jobs
        self.companies = self._companies()

    # ---------------------------------------------------------- 公司（虚构名称）
    def _companies(self) -> dict[str, tuple[list[dict], list[float]]]:
        rng = self.rng
        expect = Counter()
        tot_cat = sum(CATEGORY_SHARE.values())
        for cat, share in CATEGORY_SHARE.items():
            tot = sum(CAT_IND[cat].values())
            for l1, w in CAT_IND[cat].items():
                expect[l1] += self.n * share / tot_cat * w / tot * 0.97
        expect["未分类"] = self.n * 0.03
        used, pools = set(), {}
        for l1 in IND_RAW:
            size = max(6, round(expect[l1] / 7))
            rows = []
            while len(rows) < size:
                a, b = rng.choice(NAME_A), rng.choice(NAME_B)
                name = a + b + rng.choice(COMPANY_SUFFIX[l1].split())
                if a == b or a + b in NAME_AVOID or name in used:
                    continue
                used.add(name)
                raw = rng.choice(IND_RAW[l1])
                rows.append({"name": name, "industry_raw": raw})
            cum, acc = [], 0.0
            for i, r in enumerate(rows):  # Zipf：排名靠前的公司招得多、规模大
                q = i / len(rows)
                r["size"] = None if rng.random() < 0.03 else (
                    "10000人以上" if q < .02 else "1000-9999人" if q < .08 else "500-999人" if q < .2 else
                    "100-499人" if q < .45 else "20-99人" if q < .8 else "0-20人")
                acc += 1 / (i + 1) ** 0.65
                cum.append(acc)
            pools[l1] = (rows, cum)
        return pools

    # ---------------------------------------------------------- 技能
    def surface(self, name: str) -> str:
        r = self.rng.random()
        if name in ALIAS_SURF and r < 0.18:
            return self.rng.choice(ALIAS_SURF[name])
        if name.isascii() and name != name.lower() and r > 0.93:
            return name.lower()
        return name

    def sample_skills(self, cat: str, tr: dict, t: float) -> dict[str, tuple[str, str]]:
        rng = self.rng
        picked = []
        for name, p in tr["skills"]:
            a, b = TREND.get(name, (1.0, 0.0))
            if rng.random() < min(0.98, p * (a + b * t)):
                picked.append((name, p))
        kmin, kmax = tr["k"]
        rest = [x for x in tr["skills"] if x not in picked]
        while len(picked) < kmin and rest:
            x = rng.choices(rest, [p for _, p in rest])[0]
            picked.append(x)
            rest.remove(x)
        out = {}
        a, b = LLM_INJ.get(cat, (0, 0))
        if rng.random() < a + b * t:
            pool = [(n, w * (1 + c * t)) for n, w, c in LLM_POOL if n not in out]
            for _ in range(1 if rng.random() < 0.6 else 2):
                n = rng.choices([x for x, _ in pool], [w for _, w in pool])[0]
                out.setdefault(n, ("required" if rng.random() < 0.45 else "preferred", "llm"))
        a, b = TOOL_INJ[cat]
        if rng.random() < a + b * t ** 1.3:
            kind = "biz" if cat in ("product_ops_design", "sales_marketing_support") else "misc" if cat == "other" else "dev"
            pool = [x for x in TOOL_POOL[kind] if x[0] not in out]
            if pool:
                n = rng.choices([x for x, _ in pool], [w for _, w in pool])[0]
                out[n] = ("required" if rng.random() < 0.3 else "preferred", "tool")
        # 每岗合计不超过 12 个技能：先保留注入的新兴技能，方向内技能按出现概率截断
        picked = [x for x in sorted(picked, key=lambda x: -x[1]) if x[0] not in out][: min(kmax, 12 - len(out))]
        base = {n: ("required" if rng.random() < (0.85 if p >= 0.5 else 0.4) else "preferred", "base") for n, p in picked}
        return base | out

    # ---------------------------------------------------------- JD 文本：技能只经模板插入，证据 = 所在分句
    def build_text(self, cat, tr, edu, exp, fresh, skills, cands):
        rng = self.rng
        surf = {n: self.surface(n) for n in skills}
        evid: dict[str, str] = {}
        plain = [d for d in tr["duties"] if "{S}" not in d]
        sdut = [d for d in tr["duties"] if "{S}" in d]
        resp = [plain[0]] + rng.sample(plain[1:], min(len(plain) - 1, rng.randint(2, 4)))
        anchors = [n for n in tr["anchors"] if n in skills and skills[n] == ("required", "base")]
        if anchors and sdut and rng.random() < 0.6:
            n = rng.choice(anchors)
            c = sdut[0].replace("{S}", surf[n])
            resp.insert(rng.randint(1, len(resp)), c)
            evid[n] = c
        req = []
        if edu in EDU_CLAUSE:
            req.append(EDU_CLAUSE[edu] + ("，专业不限" if tr["nt"] else MAJOR.get(cat, "，计算机、软件工程等相关专业")))
        if exp in EXP_CLAUSE:
            req.append(EXP_CLAUSE[exp])
        elif fresh:
            req.append("经验不限，欢迎优秀应届毕业生")
        tmpl_req = REQ_NT if tr["nt"] else REQ_T

        def grouped(names, tmpl, maxg):
            i = 0
            while i < len(names):
                g = names[i:i + rng.randint(1, maxg)]
                c = rng.choice(tmpl[len(g)]).format(**dict(zip("ABC", (surf[x] for x in g))))
                req.append(c)
                evid.update((x, c) for x in g)
                i += len(g)

        grouped([n for n, (lv, k) in skills.items() if lv == "required" and k == "base" and n not in evid], tmpl_req, 3)
        for n, (lv, k) in skills.items():
            if k != "base":
                c = rng.choice(EMERG_T[(k, lv)]).format(A=surf[n])
                req.append(c)
                evid[n] = c
        grouped([n for n, (lv, k) in skills.items() if lv == "preferred" and k == "base"], PREF_T, 2)
        cand_ev = []
        for key, raw, lv in cands:
            c = CAND_CLAUSE.get(key) or rng.choice(REQ_T[1] if lv == "required" else PREF_T[1]).format(A=raw)
            req.append(c)
            cand_ev.append((key, raw, c))
        req += rng.sample(SOFT_NT if tr["nt"] else SOFT, rng.randint(1, 2))
        resp_text = "\n".join(f"{i}、{c}{'；' if i < len(resp) else '。'}" for i, c in enumerate(resp, 1))
        req_text = "\n".join(f"{i}、{c}{'；' if i < len(req) else '。'}" for i, c in enumerate(req, 1))
        desc = f"岗位职责：\n{resp_text}\n任职要求：\n{req_text}"
        for n, c in evid.items():
            assert surf[n] in c and c in desc, (n, c)
        return resp_text, req_text, desc, surf, evid, cand_ev

    # ---------------------------------------------------------- 薪资文本（与 dwd_job_base 的解析口径一致）
    def salary(self, avg: float, cat: str) -> tuple[str, int, int]:
        rng = self.rng
        r = rng.choice([1.4, 1.5, 1.5, 1.6, 1.67, 1.75, 2.0])
        lo, hi = avg * 2 / (1 + r), avg * 2 * r / (1 + r)
        months = ""
        if rng.random() < 0.55:
            months = "·" + str(rng.choices([13, 14, 15, 16], [45, 30, 15, 10] if CAT_SAL[cat] >= 20000 else [60, 28, 9, 3])[0]) + "薪"
        u = rng.random()
        if avg >= 40000 and u < 0.3:
            a, b = max(1, round(lo / 5000)) / 2, round(hi / 5000) / 2
            b = max(b, a + 0.5)
            fmt = lambda x: str(int(x)) if x == int(x) else str(x)  # noqa: E731
            return f"{fmt(a)}-{fmt(b)}万{months}", round(a * 10000), round(b * 10000)
        if u < 0.06 and avg < 15000:
            a, b = round(lo / 500) * 500, round(hi / 500) * 500
            b = max(b, a + 1000)
            return f"{a}-{b}元", a, b
        a, b = max(1, round(lo / 1000)), round(hi / 1000)
        b = max(b, a + 1)
        return f"{a}-{b}{'k' if rng.random() < 0.1 else 'K'}{months}", a * 1000, b * 1000

    # ---------------------------------------------------------- 一个岗位
    def job(self, idx: int, month: str, t: float, day_max: int, overseas: bool):
        rng = self.rng
        cw = dict(CATEGORY_SHARE)
        cw["llm_aigc"] *= 0.55 + 0.9 * t
        cw["ai_algorithm"] *= 0.9 + 0.2 * t
        if overseas:
            cw = {"backend_dev": 30, "ai_algorithm": 20, "llm_aigc": 15, "sales_marketing_support": 20, "product_ops_design": 15}
        cat = rng.choices(list(cw), list(cw.values()))[0]
        trs = TRACKS[cat]
        tr = rng.choices(trs, [x["w"] for x in trs])[0]
        if overseas:
            city, cinfo = rng.choice(OVERSEAS_CITIES), None
        else:
            cities, weights = self.city_table[cat]
            city = rng.choices(cities, cum_weights=weights)[0]
            cinfo = CITY[city]
        tier = cinfo["city_tier"] if cinfo else "未知"
        edu = rng.choices(EDU_LEVELS, EDU_MIX[cat])[0]
        exp = rng.choices(EXP_CODES, EXP_MIX.get(cat, EXP_MIX["default"]))[0]
        fresh = int(rng.random() < FRESH_P.get(exp, 0))
        l1 = "未分类" if rng.random() < 0.03 else rng.choices(list(CAT_IND[cat]), list(CAT_IND[cat].values()))[0]
        rows, cum = self.companies[l1]
        comp = rng.choices(rows, cum_weights=cum)[0]
        has_text = rng.random() >= 0.005
        skills = self.sample_skills(cat, tr, t) if has_text else {}
        cands = []
        if has_text:
            for key, p in tr["cands"]:
                a, b = TREND.get(key, (1.0, 0.0))
                if rng.random() < p * (a + b * t):
                    cands.append((key, rng.choice(CAND_INFO[key][0]), "required" if rng.random() < 0.3 else "preferred"))
        # 薪资：类别 × 城市档 × 城市 × 学历 × 经验 × 技能溢价 × 对数正态噪声
        mult = 1.0
        for n in skills:
            mult *= 1 + SKILL_PREM.get(n, 0)
        avg = (CAT_SAL[cat] * TIER_SAL[tier] * CITY_SAL.get(city, 1.0) * EDU_SAL[edu] * EXP_SAL[exp]
               * min(1.35, mult) * math.exp(rng.gauss(0, 0.25)))
        avg = min(max(avg, 3500), 150000)
        if rng.random() < 0.08:
            sal_text, smin, smax = "面议", None, None
        else:
            sal_text, smin, smax = self.salary(avg, cat)
        if smin is not None and smax is not None:  # 与 SQL 一致：两端取均值，奇数和按银行家舍入
            s = smin + smax
            savg = s // 2 + (1 if s % 2 == 1 and (s // 2) % 2 == 1 else 0)
        else:
            savg = None
        has_sal = int(savg is not None and MIN_SAL <= savg <= MAX_SAL)
        title = rng.choice(tr["titles"])
        if "助理" not in title and "专员" not in title:
            if exp in ("e4", "e5") and rng.random() < 0.55:
                title = rng.choice(["高级", "资深"]) + title
            elif exp == "e3" and rng.random() < 0.25:
                title = "高级" + title
        if fresh and exp in ("e0", "e1") and rng.random() < 0.4:
            title += rng.choice(["（2026届校招）", "（应届生）", "（校招）"])
        title_raw = title if rng.random() > 0.25 else rng.choice([f"【急聘】{title}", f"{title}（双休）", f"{title}-{city}"])
        resp = req = desc = None
        surf, evid, cand_ev = {}, {}, []
        if has_text:
            resp, req, desc, surf, evid, cand_ev = self.build_text(cat, tr, edu, exp, fresh, skills, cands)
        eg = {SK[SK_BY_NAME[n]]["emerging_group"] for n in skills}
        is_ai = int(cat in ("llm_aigc", "ai_algorithm") or bool(eg & {"ai_core", "llm_app", "ai_tool"}))
        is_llm = int(cat == "llm_aigc" or "llm_app" in eg)
        exp_text, exp_min, exp_max = EXP_TEXT[exp]
        if exp == "e0" and fresh and rng.random() < 0.3:
            exp_text = "在校/应届"
        size = comp["size"]
        size_lo = int(re.search(r"\d+", size).group()) if size else None
        size_bucket = ("zx" if size_lo is None else "z1" if size_lo < 20 else "z2" if size_lo < 100 else "z3" if size_lo < 500
                       else "z4" if size_lo < 1000 else "z5" if size_lo < 10000 else "z6")
        sb = ("sx" if not has_sal else "s0" if savg < 6000 else "s1" if savg < 10000 else "s2" if savg < 15000 else
              "s3" if savg < 20000 else "s4" if savg < 30000 else "s5" if savg < 50000 else "s6")
        eb = "e0" if exp_min is None and exp_max is None else "e1" if (exp_min or 0) < 1 else exp
        posted = f"{month}-{rng.randint(1, day_max):02d}"
        jid = f"demo:{idx:06d}"
        dist = rng.choice(DISTRICTS[city].split()) if city in DISTRICTS and rng.random() < 0.8 else None
        job = {
            "job_id": jid, "source": "demo", "source_job_id": f"{idx:06d}", "job_url": None, "job_title": title,
            "title_raw": title_raw, "job_category": cat, "category_cn": CAT[cat]["category_cn"], "company_name": comp["name"],
            "company_size": size, "size_bucket": size_bucket, "industry_raw": comp["industry_raw"],
            "industry_l1": industry_l1(comp["industry_raw"]), "city": city, "district": dist,
            "province": blank(cinfo["province"]) if cinfo else None, "region": cinfo["region"] if cinfo else "未知",
            "city_tier": tier, "is_domestic": int(not overseas), "is_overseas": int(overseas), "salary_text": sal_text,
            "salary_min": smin, "salary_max": smax, "salary_avg": savg, "has_salary": has_sal, "salary_bucket": sb,
            "experience_text": exp_text, "experience_min": exp_min, "experience_max": exp_max, "exp_bucket": eb,
            "education_text": rng.choice(EDU_TEXT[edu]), "education_level": edu, "edu_rank": EDU_RANK[edu],
            "is_tech_related": int(CAT[cat]["is_tech"]), "is_ai_related": is_ai, "is_llm_related": is_llm,
            "is_fresh_friendly": fresh, "in_scope": 1, "posted_date": posted, "posted_month": month, "window_id": None,
            "crawl_date": rng.choice(CRAWL_DATES), "responsibility_text": resp, "requirement_text": req, "desc_cleaned": desc,
            "seg_method": "rule" if has_text else None, "has_text": int(has_text),
            "content_hash": hashlib.md5((desc or f"{title}|{comp['name']}|{city}").encode("utf-8")).hexdigest(),
            "is_llm_sampled": 1, "category_source": "llm" if has_text else "rule",
        }
        skill_rows = []
        for n, (lv, _k) in skills.items():
            sid = SK_BY_NAME[n]
            st, rsid, rule = resolve(surf[n])
            assert st == "matched" and rsid == sid, (n, surf[n])
            s = SK[sid]
            skill_rows.append({
                "job_id": jid, "skill_id": sid, "skill_name": s["skill_name"], "skill_raw": surf[n], "norm_key": norm_key(surf[n]),
                "skill_type": s["skill_type"], "category_l1": s["category_l1"], "emerging_group": blank(s["emerging_group"]) or "none",
                "level": lv, "evidence": evid[n], "grounded": 1, "extract_method": EX_METHOD, "model": EX_MODEL,
                "prompt_version": EX_PROMPT, "extract_run_id": EX_RUN, "alias_rule_id": rule, "review_status": "unreviewed",
                "is_effective": 1})
        mentions = [{"key": key, "norm_key": norm_key(raw), "raw": raw, "job_id": jid, "evidence": c, "job_category": cat}
                    for key, raw, c in cand_ev]
        return job, skill_rows, mentions

    def run(self):
        rng = self.rng
        # 城市抽样表：P(城市 | 类别) ∝ 基础权重 × 产业倾斜
        other_w = [1 / (i + 1) ** 0.4 for i in range(len(OTHER_CITIES))]
        other_base = {c: 30 * w / sum(other_w) for c, w in zip(OTHER_CITIES, other_w)}
        base = {**TIER1, **TIER2, **other_base}
        self.city_table = {}
        for cat in CATEGORY_SHARE:
            cities, cum, acc = [], [], 0.0
            for c, w in base.items():
                tilt = CITY_TILT.get(c, {}).get(cat, 1.0) if c not in other_base else OTHER_TIER_TILT.get(cat, 1.0)
                acc += w * tilt
                cities.append(c)
                cum.append(acc)
            self.city_table[cat] = (cities, cum)
        total = sum(c for _, c, _ in MONTHS)
        quota = [self.n * c / total for _, c, _ in MONTHS]
        counts = [math.floor(q) for q in quota]
        for i in sorted(range(len(quota)), key=lambda i: -(quota[i] - counts[i]))[: self.n - sum(counts)]:
            counts[i] += 1
        seq = [i for i, c in enumerate(counts) for _ in range(c)]
        rng.shuffle(seq)
        late = [k for k, m in enumerate(seq) if MONTHS[m][0] >= "2026-04"]
        overseas = set(rng.sample(late, min(len(late), round(self.n * 0.003))))
        jobs, skills, mentions = [], [], []
        for k, m in enumerate(seq):
            month, _, day_max = MONTHS[m]
            j, s, c = self.job(k + 1, month, m / (len(MONTHS) - 1), day_max, k in overseas)
            jobs.append(j)
            skills += s
            mentions += c
        return jobs, skills, mentions


# ============================================================ ADS 口径计算
def label_maps():
    lab = {("edu", r["education_level"]): (r["education_level"], int(r["sort_no"])) for r in D_EDU}
    lab |= {(r["bucket_type"], r["bucket_code"]): (r["bucket_label"], int(r["sort_no"])) for r in D_BUCKET
            if r["bucket_type"] in ("exp", "size")}
    lab |= {("category", r["category_code"]): (r["category_cn"], int(r["sort_no"])) for r in D_CATEGORY}
    lab |= {("city_tier", v): (v, i) for i, v in enumerate(TIERS, 1)}
    return lab


def top_skill_json(jobs_in_group: list[dict]) -> str | None:
    """城市/行业 Top 5 技能：pen = 含该技能岗位数 / 组内有技能岗位数（round 4）。"""
    n = sum(1 for j in jobs_in_group if j["_cnt"] > 0)
    cnt = Counter(s for j in jobs_in_group for s in j["_ids"])
    if not cnt:
        return None
    top = sorted(cnt.items(), key=lambda x: (-x[1], x[0]))[:5]
    return "[" + ",".join(f'{{"id":{jstr(s)},"name":{jstr(SK[s]["skill_name"])},"pen":{jnum(hround(c / n, 4))}}}'
                          for s, c in top) + "]"


def compute_ads(jobs, js_rows, mentions, raw_rows):
    out: dict[str, list[dict]] = {}
    eff = defaultdict(list)
    for r in js_rows:
        if r["is_effective"] == 1:
            eff[r["job_id"]].append(r)
    for j in jobs:
        rs = eff.get(j["job_id"], [])
        j["_ids"] = sorted({r["skill_id"] for r in rs})
        j["_set"] = set(j["_ids"])
        j["_req"] = sorted({r["skill_id"] for r in rs if r["level"] == "required"})
        j["_cnt"] = len(j["_ids"])
        eg = {r["emerging_group"] for r in rs}
        j["_has"] = {g: int(g in eg) for g in GROUPS}
        j["_sal"] = j["salary_avg"] if j["has_salary"] == 1 else None
    base = [j for j in jobs if j["is_overseas"] == 0]
    withsk = [j for j in base if j["_cnt"] > 0]
    n_base = len(base)
    lab = label_maps()

    def med(js):
        return percentile(sorted(j["_sal"] for j in js if j["_sal"] is not None), 0.5)

    def ratio(js, f):
        return hround(sum(j[f] for j in js) / len(js), 6)

    # ① KPI
    text_jobs = [j for j in base if j["has_text"] == 1]
    sal_cov = sum(j["has_salary"] for j in base) / n_base
    pdates = [j["posted_date"] for j in base if j["posted_date"]]
    kpi = [("raw_rows", raw_rows, None, 1), ("job_cnt", n_base, None, 2), ("dup_removed", raw_rows - len(jobs), "重复抓取去掉的行数", 3),
           ("overseas_cnt", len(jobs) - n_base, "境外岗位，不进分析口径", 16),
           ("city_cnt", len({j["city"] for j in base if j["province"] is not None}), None, 4),
           ("company_cnt", len({j["company_name"] for j in base if j["company_name"]}), None, 5),
           ("skill_cnt", len({r["skill_id"] for r in js_rows if r["is_effective"] == 1}), None, 6),
           ("skill_coverage", hround(sum(1 for j in text_jobs if j["_cnt"] > 0) / len(text_jobs), 6), "有文本岗位中抽出 >= 1 个有效技能的占比", 7),
           ("salary_coverage", hround(sal_cov, 6), None, 8), ("salary_median", med(base), "元/月", 9),
           ("fresh_ratio", ratio(base, "is_fresh_friendly"), None, 10), ("ai_ratio", ratio(base, "is_ai_related"), None, 11),
           ("llm_ratio", ratio(base, "is_llm_related"), None, 12),
           ("avg_skills", hround(sum(j["_cnt"] for j in withsk) / len(withsk), 3), "有技能岗位的平均技能数", 13),
           ("grounded_ratio", hround(sum(r["grounded"] for r in js_rows) / len(js_rows), 6), None, 14),
           ("posted_range", None, f"{min(pdates)} ~ {max(pdates)}", 15)]
    out["ads_overview_kpi"] = [{"metric_key": k, "metric_value": None if v is None else float(v), "metric_text": t, "sort_no": s}
                               for k, v, t, s in kpi]

    # ① 类别分布
    by_cat = defaultdict(list)
    for j in base:
        by_cat[j["job_category"]].append(j)

    def mix(js, f, order):
        c = Counter(j[f] for j in js)
        return "{" + ",".join(f"{jstr(k)}:{c[k]}" for k in sorted(c, key=order)) + "}"

    out["ads_category_dist"] = [{
        "job_category": cat, "category_cn": CAT[cat]["category_cn"], "sort_no": int(CAT[cat]["sort_no"]), "job_cnt": len(js),
        "share": hround(len(js) / n_base, 6), "salary_n": sum(j["has_salary"] for j in js), "salary_median": med(js),
        "fresh_ratio": ratio(js, "is_fresh_friendly"), "ai_ratio": ratio(js, "is_ai_related"), "llm_ratio": ratio(js, "is_llm_related"),
        "tier_mix": mix(js, "city_tier", TIERS.index), "edu_mix": mix(js, "education_level", lambda e: EDU_SORT[e])}
        for cat, js in sorted(by_cat.items())]

    # ② 薪资箱线图与散点样本
    sal_groups = defaultdict(list)
    for j in base:
        if j["has_salary"] != 1:
            continue
        for gt, gv in (("city", j["city"]), ("city_tier", j["city_tier"]), ("edu", j["education_level"]), ("exp", j["exp_bucket"]),
                       ("category", j["job_category"]), ("size", j["size_bucket"]), ("industry", j["industry_l1"]),
                       ("city_category", f'{j["city"]}|{j["job_category"]}' if j["city"] else None)):
            if gv is not None:
                sal_groups[(gt, gv)].append(j)
    boxes = []
    for (gt, gv), js in sal_groups.items():
        if len(js) < GROUP_N:
            continue
        v = sorted(j["salary_avg"] for j in js)
        if gt == "city_category":
            c, cat = gv.split("|")
            label = f"{c}·{CAT[cat]['category_cn']}"
        else:
            label = lab.get((gt, gv), (gv, None))[0]
        boxes.append({"group_type": gt, "group_value": gv, "group_label": label, "_sort": lab.get((gt, gv), (None, 999))[1],
                      "n": len(v), "p05": hround(percentile(v, .05), 1), "q1": hround(percentile(v, .25), 1),
                      "median": hround(percentile(v, .5), 1), "q3": hround(percentile(v, .75), 1), "p95": hround(percentile(v, .95), 1),
                      "mean": hround(sum(v) / len(v), 1), "_jobs": js})
    by_gt = defaultdict(list)
    for b in boxes:
        by_gt[b["group_type"]].append(b)
    samples = []
    for gt, bs in by_gt.items():
        for i, b in enumerate(sorted(bs, key=lambda b: (b["_sort"], -b["n"], b["group_value"])), 1):
            b["sort_no"] = i
            pick = sorted(b["_jobs"], key=lambda j: (hive_hash(j["job_id"]) % 1000003, j["job_id"]))[:200]
            samples += [{"group_type": gt, "group_value": b["group_value"], "job_id": j["job_id"], "salary_avg": j["salary_avg"]} for j in pick]
    out["ads_salary_box"] = [{k: v for k, v in b.items() if not k.startswith("_")} for b in boxes]
    out["ads_salary_sample"] = samples
    cross = defaultdict(list)
    for j in base:
        if j["has_salary"] == 1:
            cross[(j["education_level"], j["exp_bucket"])].append(j["salary_avg"])
    out["ads_salary_cross"] = [{
        "education_level": e, "edu_sort": EDU_SORT[e], "exp_bucket": x, "exp_label": BUCKET[("exp", x)]["bucket_label"],
        "exp_sort": int(BUCKET[("exp", x)]["sort_no"]), "n": len(v),
        "median": percentile(sorted(v), .5) if len(v) >= 10 else None, "small_sample": int(len(v) < PREM_N)}
        for (e, x), v in sorted(cross.items())]

    # ④ 城市机会指数
    by_city = defaultdict(list)
    for j in base:
        if j["province"] is not None:
            by_city[j["city"]].append(j)
    cstat = {c: (len(js), med(js), sum(j["is_fresh_friendly"] for j in js) / len(js)) for c, js in by_city.items()}
    big = [v for v in cstat.values() if v[0] >= CITY_N]

    def mstd(xs):
        m = sum(xs) / len(xs)
        return m, math.sqrt(sum((x - m) ** 2 for x in xs) / len(xs))

    (m1, s1), (m2, s2), (m3, s3) = mstd([v[0] for v in big]), mstd([v[1] for v in big if v[1] is not None]), mstd([v[2] for v in big])
    city_rows = []
    for c, js in by_city.items():
        n, smed, _ = cstat[c]
        fr = ratio(js, "is_fresh_friendly")
        oi = None
        if n >= CITY_N:
            oi = hround(0.4 * ((n - m1) / s1 if s1 > 0 else 0) + 0.3 * (((smed if smed is not None else m2) - m2) / s2 if s2 > 0 else 0)
                        + 0.3 * ((fr - m3) / s3 if s3 > 0 else 0), 4)
        ci = CITY[c]
        city_rows.append({"city": c, "province": max(j["province"] for j in js), "region": ci["region"], "city_tier": ci["city_tier"],
                          "lng": to_float(ci["lng"]), "lat": to_float(ci["lat"]), "job_cnt": n,
                          "tech_cnt": sum(j["is_tech_related"] for j in js), "salary_n": sum(j["has_salary"] for j in js),
                          "salary_median": smed, "fresh_ratio": fr, "ai_ratio": ratio(js, "is_ai_related"),
                          "opportunity_index": oi, "rank_no": None, "top_skills": top_skill_json(js)})
    ranked = sorted((r for r in city_rows if r["opportunity_index"] is not None), key=lambda r: -r["opportunity_index"])
    for r in ranked:  # rank()：并列同名次
        r["rank_no"] = 1 + sum(1 for x in ranked if x["opportunity_index"] > r["opportunity_index"])
    out["ads_city_opportunity"] = city_rows

    # ⑤ 行业分布
    by_ind = defaultdict(list)
    for j in base:
        by_ind[j["industry_l1"]].append(j)
    out["ads_industry_dist"] = [{
        "industry_l1": ind, "job_cnt": len(js), "share": hround(len(js) / n_base, 6), "salary_n": sum(j["has_salary"] for j in js),
        "salary_median": med(js), "ai_ratio": ratio(js, "is_ai_related"), "fresh_ratio": ratio(js, "is_fresh_friendly"),
        "top_skills": top_skill_json(js), "category_mix": mix(js, "job_category", lambda c: int(CAT[c]["sort_no"]))}
        for ind, js in sorted(by_ind.items())]

    # DWS：岗位群 × 技能（ALL / 类别 / 类别 × 城市档）
    groups = defaultdict(list)
    for j in withsk:
        groups[("ALL", "ALL")].append(j)
        groups[("category", j["job_category"])].append(j)
        groups[("category_tier", f'{j["job_category"]}|{j["city_tier"]}')].append(j)
    gs = {}
    for (gt, gk), js in groups.items():
        n = len(js)
        n_sal = sum(1 for j in js if j["_sal"] is not None)
        acc = defaultdict(lambda: [0, 0, []])
        for j in js:
            rq = set(j["_req"])
            for s in j["_ids"]:
                a = acc[s]
                a[0] += 1
                a[1] += s in rq
                if j["_sal"] is not None:
                    a[2].append(j["_sal"])
        stats = {}
        for s, (cnt, rc, sw) in acc.items():
            sw.sort()
            n_with = len(sw)
            m_with = percentile(sw, .5) if n_with > 0 else None
            m_wo, n_wo = None, n_sal - n_with
            if n_with >= PREM_N and n_sal - n_with >= PREM_N:
                wo = sorted(j["_sal"] for j in js if j["_sal"] is not None and s not in j["_set"])
                n_wo, m_wo = len(wo), percentile(wo, .5)
            pen, req = hround(cnt / n, 6), hround(rc / cnt, 6)
            prem = hround(m_with / m_wo - 1, 6) if m_wo and m_wo > 0 else None
            weight = hround(pen * (0.5 + 0.5 * req) * (1 + min(max(prem or 0.0, 0.0), 0.5)), 6)
            stats[s] = {"job_cnt": cnt, "required_cnt": rc, "pen": pen, "req_ratio": req, "salary_n_with": n_with,
                        "salary_n_without": n_wo, "median_with": m_with, "prem": prem, "weight": weight}
        cat, tier = (gk.split("|") if gt == "category_tier" else (gk, "ALL"))
        gs[(gt, gk)] = {"n": n, "cat": cat, "tier": tier, "stats": stats, "fresh": {}}
    out["_gs"] = gs  # 供自洽核对

    def scope_key(scope):
        return ("ALL", "ALL") if scope == "ALL" else ("category", scope)

    scopes = ["ALL"] + sorted(k for t, k in gs if t == "category")
    rank = []
    for sc in scopes:
        g = gs[scope_key(sc)]
        for i, (s, st) in enumerate(sorted(g["stats"].items(), key=lambda x: (-x[1]["pen"], -x[1]["job_cnt"], x[0]))[:200], 1):
            k = SK[s]
            rank.append({"scope_category": sc, "skill_id": s, "skill_name": k["skill_name"], "category_l1": k["category_l1"],
                         "emerging_group": k["emerging_group"] or "none", "job_cnt": st["job_cnt"], "n_scope": g["n"], "pen": st["pen"],
                         "req_ratio": st["req_ratio"], "salary_median_with": st["median_with"], "prem": st["prem"], "rank_no": i})
    out["ads_skill_rank"] = rank

    # ③ 共现关联规则 + 社区发现
    pairs = defaultdict(Counter)
    for j in withsk:
        if j["_cnt"] >= 2:
            pairs[j["job_category"]].update(combinations(j["_ids"], 2))
    pairs["ALL"] = sum(pairs.values(), Counter())
    co, comm = [], []
    for sc in scopes:
        g = gs[scope_key(sc)]
        st, n, thr = g["stats"], g["n"], PAIR_ALL if sc == "ALL" else PAIR_CAT
        rows = []
        for (a, b), pc in pairs[sc].items():
            ja, jb = st[a]["job_cnt"], st[b]["job_cnt"]
            if pc >= thr and pc * n > ja * jb:
                rows.append({"scope_category": sc, "skill_a": a, "skill_b": b, "a_name": SK[a]["skill_name"], "b_name": SK[b]["skill_name"],
                             "pair_cnt": pc, "support": hround(pc / n, 6), "conf_ab": hround(pc / ja, 6), "conf_ba": hround(pc / jb, 6),
                             "lift": hround(pc * n / (ja * jb), 4)})
        rows = sorted(rows, key=lambda r: (-r["pair_cnt"], r["skill_a"], r["skill_b"]))[:400]
        co += rows
        edges = [{**r, "a_pen": st[r["skill_a"]]["pen"], "b_pen": st[r["skill_b"]]["pen"]} for r in rows]
        comm += scope_rows(sc, edges, 120, 400, 42)
    out["ads_skill_cooccur"] = co
    out["ads_skill_community"] = comm

    # S1 技能市场画像
    city_cnt = defaultdict(Counter)
    for j in base:
        if j["province"] is not None:
            for s in j["_ids"]:
                city_cnt[s][j["city"]] += 1
    fresh_cnt = Counter(s for j in withsk if j["is_fresh_friendly"] == 1 for s in j["_ids"])
    neigh = defaultdict(list)
    for r in co:
        if r["scope_category"] == "ALL":
            neigh[r["skill_a"]].append((r["skill_b"], r["b_name"], r["lift"], r["pair_cnt"]))
            neigh[r["skill_b"]].append((r["skill_a"], r["a_name"], r["lift"], r["pair_cnt"]))
    profile = []
    for s, st in gs[("ALL", "ALL")]["stats"].items():
        k = SK[s]
        cats = sorted(((c, gs[("category", c)]["stats"][s]) for c in scopes[1:] if s in gs[("category", c)]["stats"]),
                      key=lambda x: (-x[1]["job_cnt"], -x[1]["pen"], x[0]))[:5]
        cities = sorted(city_cnt[s].items(), key=lambda x: (-x[1], x[0]))[:5]
        nb = sorted(neigh[s], key=lambda x: (-x[2], -x[3], x[0]))[:5]
        profile.append({
            "skill_id": s, "skill_name": k["skill_name"], "category_l1": k["category_l1"], "category_l1_cn": D_L1.get(k["category_l1"]),
            "emerging_group": k["emerging_group"] or "none", "learn_cost": to_int(k["learn_cost"]), "job_cnt": st["job_cnt"],
            "pen_all": st["pen"], "req_ratio": st["req_ratio"], "salary_median_with": st["median_with"], "prem_all": st["prem"],
            "fresh_ratio": hround(fresh_cnt[s] / st["job_cnt"], 6),
            "top_categories": "[" + ",".join(f'{{"code":{jstr(c)},"name":{jstr(CAT[c]["category_cn"])},"cnt":{x["job_cnt"]},'
                                             f'"pen":{jnum(x["pen"])}}}' for c, x in cats) + "]",
            "top_cities": "[" + ",".join(f'{{"city":{jstr(c)},"cnt":{n}}}' for c, n in cities) + "]",
            "top_cooccur": "[" + ",".join(f'{{"id":{jstr(o)},"name":{jstr(nm)},"lift":{jnum(lf)},"pair":{pc}}}' for o, nm, lf, pc in nb) + "]"})
    out["ads_skill_market_profile"] = profile

    # 学生服务：岗位群目标技能集（前 40）与岗位技能索引
    csp = []
    for (gt, gk), g in gs.items():
        if gt == "ALL" or g["n"] < PROFILE_N:
            continue
        top = sorted(g["stats"].items(), key=lambda x: (-x[1]["weight"], -x[1]["job_cnt"], x[0]))[:40]
        csp += [{"job_category": g["cat"], "region_scope": "ALL" if gt == "category" else g["tier"], "skill_id": s,
                 "skill_name": SK[s]["skill_name"], "category_l1": SK[s]["category_l1"], "n_group": g["n"], "pen": st["pen"],
                 "req_ratio": st["req_ratio"], "prem": st["prem"], "weight": st["weight"], "rank_no": i}
                for i, (s, st) in enumerate(top, 1)]
    out["ads_category_skill_profile"] = csp
    out["ads_job_skill_index"] = [{
        "job_id": j["job_id"], "job_title": j["job_title"], "company_name": j["company_name"], "job_category": j["job_category"],
        "city": j["city"], "province": j["province"], "city_tier": j["city_tier"], "edu_rank": j["edu_rank"],
        "education_level": j["education_level"], "experience_min": j["experience_min"], "is_fresh_friendly": j["is_fresh_friendly"],
        "salary_min": j["salary_min"], "salary_max": j["salary_max"], "salary_avg": j["_sal"], "posted_date": j["posted_date"],
        "skill_ids": ",".join(j["_ids"]), "required_ids": ",".join(j["_req"]), "skill_cnt": j["_cnt"]} for j in withsk]

    # ⑥ 新兴技能：自适应时间窗趋势 + 横截面
    windows = out["_windows"] = {r["window_id"]: r for r in WINDOW_ROWS if r["window_id"] != "WX"}
    trend = []
    by_win = defaultdict(list)
    for j in withsk:
        if j["window_id"] and j["window_id"] != "WX":
            by_win[j["window_id"]].append(j)
    for w, js in sorted(by_win.items()):
        n = len(js)
        rows = [(g, "_ALL_", "整体", sum(j["_has"][g] for j in js)) for g in GROUPS]
        cnt = Counter(s for j in js for s in j["_ids"] if (SK[s]["emerging_group"] or "none") != "none")
        rows += [(SK[s]["emerging_group"], s, SK[s]["skill_name"], c) for s, c in sorted(cnt.items())]
        for g, s, name, hit in rows:
            lo, hi = wilson(hit, n)
            trend.append({"window_id": w, "window_label": windows[w]["window_label"], "sort_no": windows[w]["sort_no"],
                          "emerging_group": g, "skill_id": s, "skill_name": name, "n_jobs": n, "hit_cnt": hit,
                          "pen": hround(hit / n, 6), "ci_low": hround(lo, 6), "ci_high": hround(hi, 6)})
    out["ads_emerging_trend"] = trend
    xlab = {("category", r["category_code"]): (r["category_cn"], int(r["sort_no"])) for r in D_CATEGORY}
    xlab |= {("salary_bucket", r["bucket_code"]): (r["bucket_label"], int(r["sort_no"])) for r in D_BUCKET if r["bucket_type"] == "salary"}
    xlab |= {("edu", r["education_level"]): (r["education_level"], int(r["sort_no"])) for r in D_EDU}
    xg = defaultdict(list)
    for j in withsk:
        for dt_, dv in (("category", j["job_category"]), ("city_tier", j["city_tier"]), ("salary_bucket", j["salary_bucket"]),
                        ("edu", j["education_level"])):
            xg[(dt_, dv)].append(j)
    cross_rows = []
    for (dt_, dv), js in sorted(xg.items()):
        lb, so = xlab.get((dt_, dv), (dv, 99))
        for g in GROUPS:
            hit = sum(j["_has"][g] for j in js)
            lo, hi = wilson(hit, len(js))
            hs = sorted(j["_sal"] for j in js if j["_has"][g] == 1 and j["_sal"] is not None)
            ns = sorted(j["_sal"] for j in js if j["_has"][g] == 0 and j["_sal"] is not None)
            cross_rows.append({"dim_type": dt_, "dim_value": dv, "dim_label": lb, "sort_no": so, "emerging_group": g, "n": len(js),
                               "hit_cnt": hit, "pen": hround(hit / len(js), 6), "ci_low": hround(lo, 6), "ci_high": hround(hi, 6),
                               "salary_median_hit": None if dt_ == "salary_bucket" else percentile(hs, .5),
                               "salary_median_nohit": None if dt_ == "salary_bucket" else percentile(ns, .5)})
    out["ads_emerging_cross"] = cross_rows

    # 新技能候选（只看大模型提及；本演示的候选词都不在字典里）
    by_key = defaultdict(list)
    for m in mentions:
        by_key[m["norm_key"]].append(m)
    keyname = {norm_key(raws[0]): k for k, (raws, *_) in CAND_INFO.items()}
    cands = []
    for nk, ms in sorted(by_key.items()):
        pick = sorted(ms, key=lambda m: (-len(m["evidence"]), m["job_id"]))[0]
        freq = len({m["job_id"] for m in ms})
        raws = Counter(m["raw"] for m in ms)
        row = {"norm_key": nk, "raw_examples": "[" + ",".join(jstr(r) for r, _ in raws.most_common(5)) + "]", "freq": freq,
               "mention_cnt": len(ms), "sample_evidence": pick["evidence"], "sample_job_id": pick["job_id"],
               "top_category": pick["job_category"], "suggested_skill_id": None, "suggest_type": None, "suggest_reason": None,
               "suggest_payload": None}
        key = keyname[nk]
        _, kind, info, conf, reason = CAND_INFO[key]
        if freq >= 3:  # LLM_SUGGEST_MIN_JOBS
            payload = {"model": SUGGEST_MODEL, "prompt_version": SUGGEST_PROMPT, "jobs": freq, "confidence": conf, "reason": reason[:40]}
            if kind == "block":
                row |= {"suggest_type": "block", "suggest_reason": reason}
            elif kind == "alias":
                sid = SK_BY_NAME[info]
                row |= {"suggested_skill_id": sid, "suggest_type": "alias", "suggest_reason": f"同 {SK[sid]['skill_name']}：{reason}"}
            else:
                payload |= {"name": CAND_INFO[key][0][0], **info}
                row |= {"suggest_type": "new", "suggest_reason": f"新技能：{payload['name']}（{info['l1'] or '未归类'}）"}
            row["suggest_payload"] = json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
        cands.append(row)
    out["skill_candidate"] = cands
    return out


# ============================================================ 评测、质量、调度日志
EVAL_SYS = {  # 系统: (模型, 提示词版本, 是否大模型, test 集指标 P/R/macro/覆盖/幻觉/JSON/level/类别, 自一致, P50, P95, 千条成本)
    "demo-rule-R0": ("rules", "rules.v1", False, (.69, .53, .47, .84, .018, None, .73, .79), None, None, None, None),
    "demo-model-A": ("demo-model-A", EX_PROMPT, True, (.89, .85, .80, .975, .021, .995, .87, .91), .93, 2350, 5400, 2.6),
    "demo-model-B": ("demo-model-B", EX_PROMPT, True, (.84, .80, .75, .965, .034, .988, .84, .88), .90, 1480, 3700, 1.1),
    "demo-hybrid": ("demo-model-A+demo-model-B", EX_PROMPT, True, (.92, .83, .81, .97, .008, 1.0, .88, .92), None, 3900, 8300, 3.7),
}


def eval_rows():
    rows = []
    for split, n, d in (("dev", 60, .012), ("test", 140, 0.0), ("all", 200, .0036)):
        block = []
        for sysname, (model, pv, is_llm, m, sc, l50, l95, cost) in EVAL_SYS.items():
            p, r = m[0] + d, m[1] + d / 2
            f1 = 2 * p * r / (p + r)
            w = 0.35 / math.sqrt(n)
            block.append({"run_id": "E-demo-01", "system": sysname, "model": model, "prompt_version": pv, "split": split, "n_jobs": n,
                          "precision_micro": round(p, 4), "recall_micro": round(r, 4), "f1": round(f1, 4),
                          "f1_ci_low": round(f1 - w, 4), "f1_ci_high": round(f1 + w, 4), "macro_f1": round(m[2] + d, 4),
                          "coverage": m[3], "halluc_rate": m[4], "json_valid": m[5], "level_acc": m[6], "self_consistency": sc,
                          "latency_p50": None if l50 is None else float(l50), "latency_p95": None if l95 is None else float(l95),
                          "cost_per_1k": cost, "composite_score": None, "category_acc": m[7],
                          "created_at": Raw("DATE_FORMAT(@t0 - INTERVAL 3 DAY + INTERVAL 3 HOUR, '%Y-%m-%dT%H:%i:%s')"), "_llm": is_llm})
        llm = [x for x in block if x["_llm"]]  # 综合分：同一 split 内成本、延迟在大模型系统间 min-max 归一（eval.add_composite）

        def norm(f):
            vals = [x[f] for x in llm]
            return {id(x): 1.0 if max(vals) == min(vals) else (max(vals) - x[f]) / (max(vals) - min(vals)) for x in llm}

        cs, ls = norm("cost_per_1k"), norm("latency_p50")
        for x in llm:
            x["composite_score"] = round(0.5 * x["f1"] + 0.2 * (1 - x["halluc_rate"]) + 0.15 * cs[id(x)] + 0.15 * ls[id(x)], 4)
        rows += [{k: v for k, v in x.items() if k != "_llm"} for x in block]
    return rows


def dq_rows(jobs, js_rows, ads, raw_rows):
    base = [j for j in jobs if j["is_overseas"] == 0]
    n = len(base)
    with_city = [j for j in base if j["city"] is not None]
    ind = [j for j in base if j["industry_raw"] is not None]
    text_jobs = [j for j in base if j["has_text"] == 1]
    gs = ads["_gs"]
    bad_prem = sum(1 for g in gs.values() for st in g["stats"].values()
                   if st["prem"] is not None and (st["salary_n_with"] < PREM_N or st["salary_n_without"] < PREM_N))
    win = sorted(ads["_windows"].values(), key=lambda r: r["sort_no"])
    demo = "（演示值：虚拟数据无旧 Python 解析可比，按典型结果填写）"
    checks = [
        ("ods_rows", "ODS", "ods_job_raw", "当批行数", raw_rows, raw_rows, "=", "block", "与源 SQLite 行数一致"),
        ("dwd_dedup_ratio", "DWD", "dwd_job_detail", "去重后/入仓", hround(len(jobs) / raw_rows, 6), 0.9, ">=", "warn", "低于 0.9 说明重复抓取异常多"),
        ("dwd_vs_prev", "DWD", "dwd_job_detail", "与上一批行数相对差", 0.0, 0.01, "<=", "warn", f"上一批 {len(jobs)} 行"),
        ("category_valid", "DWD", "dwd_job_detail", "类别合法率", hround(sum(1 for j in base if j["job_category"] in CAT) / n, 6), 1.0, "=", "block", "11 个冻结枚举"),
        ("salary_coverage", "DWD", "dwd_job_detail", "薪资覆盖率", hround(sum(j["has_salary"] for j in base) / n, 6), float(HV["min_salary_cov"]),
         ">=", "block", "有效月薪（剔除异常值）占比"),
        ("city_resolved", "DWD", "dwd_job_detail", "城市解析率", hround(sum(1 for j in with_city if j["province"]) / len(with_city), 6), 0.95,
         ">=", "warn", "有城市的岗位中解析出省份的占比"),
        ("industry_unmapped", "DWD", "dwd_job_detail", "行业未分类率", hround(sum(1 for j in ind if j["industry_l1"] == "未分类") / len(ind), 6),
         0.05, "<=", "warn", "有行业原值但未命中规则；补 dims/industry_rules.csv"),
        ("bucket_codes", "DWD", "dwd_job_detail", "分档编码不在 dim_bucket 的行数",
         float(sum(1 for j in base if ("salary", j["salary_bucket"]) not in BUCKET or ("exp", j["exp_bucket"]) not in BUCKET
                   or ("size", j["size_bucket"]) not in BUCKET)), 0.0, "=", "block", "SQL 分档阈值须与 dim_bucket.csv 同步"),
        ("consistency_salary", "DWD", "dwd_job_base", "薪资解析与旧 Python 一致率", 0.9962, 0.98, ">=", "block", "不一致样例：bin/dq_diff.sh salary" + demo),
        ("consistency_exp", "DWD", "dwd_job_base", "经验解析与旧 Python 一致率", 0.9931, 0.98, ">=", "block", "不一致样例：bin/dq_diff.sh exp" + demo),
        ("consistency_edu", "DWD", "dwd_job_base", "学历解析与旧 Python 一致率", 1.0, 0.98, ">=", "block", "中专及以下/未注明 对应旧值空串" + demo),
        ("consistency_city", "DWD", "dwd_job_base", "城市与旧 Python 一致率", 0.9473, 0.95, ">=", "warn", "已知差异：补齐的地级市旧代码保留原写法" + demo),
        ("grounded_ratio", "DWD", "dwd_job_skill", "证据可在原文定位的技能占比", hround(sum(r["grounded"] for r in js_rows) / len(js_rows), 6), 0.95,
         ">=", "block", "grounded=0 的技能不进指标"),
        ("skill_coverage", "DWD", "dwd_job_skill", "有文本岗位的技能覆盖率", hround(sum(1 for j in text_jobs if j["_cnt"] > 0) / len(text_jobs), 6),
         float(HV["min_skill_cov"]), ">=", HV["skill_cov_severity"], "旧规则基线约 0.445；接入大模型后目标 0.90"),
        ("dws_reconcile", "DWS", "dws_job_agg", "DWS 岗位数 - DWD 岗位数", 0.0, 0.0, "=", "block", "汇总与明细对账"),
        ("pen_range", "ADS", "ads_skill_rank", "渗透率/必备占比越界行数",
         float(sum(1 for r in ads["ads_skill_rank"] if not (0 <= r["pen"] <= 1 and 0 <= r["req_ratio"] <= 1))), 0.0, "=", "block", "取值须在 [0,1]"),
        ("category_share_sum", "ADS", "ads_category_dist", "类别占比之和与 1 的差",
         hround(abs(sum(r["share"] for r in ads["ads_category_dist"]) - 1), 6), 0.001, "<=", "block", ""),
        ("box_monotonic", "ADS", "ads_salary_box", "分位数不单调的分组数",
         float(sum(1 for b in ads["ads_salary_box"] if not (b["p05"] <= b["q1"] <= b["median"] <= b["q3"] <= b["p95"]))), 0.0, "=", "block",
         "P5<=Q1<=中位数<=Q3<=P95"),
        ("prem_min_sample", "DWS", "dws_group_skill_stat", "样本不足却给出溢价的行数", float(bad_prem), 0.0, "=", "block", "两侧薪资样本都须 >= min_prem_n"),
        ("window_min_n", "DIM", "dim_window", "最小窗口岗位数", float(min(r["n_jobs"] for r in win)), float(WINDOW_N), ">=", "warn",
         " | ".join(f"{r['window_id']}:{r['window_label']}:{r['n_jobs']}" for r in win)),
    ]
    for t in ("ads_overview_kpi", "ads_category_dist", "ads_salary_box", "ads_salary_cross", "ads_skill_rank", "ads_skill_cooccur",
              "ads_skill_community", "ads_city_opportunity", "ads_industry_dist", "ads_emerging_trend", "ads_emerging_cross",
              "ads_skill_market_profile", "ads_category_skill_profile", "ads_job_skill_index"):
        checks.append((f"rows_{t}", "ADS", t, "当批行数", float(len(ads[t])), 1.0, ">=", "warn" if t == "ads_skill_community" else "block", ""))

    def passed(v, t, op):
        return int(v is not None and (v >= t if op == ">=" else v <= t if op == "<=" else abs(v - t) < 1e-9))

    return [{"check_id": c, "layer": la, "table_name": tb, "metric": me, "value": float(v), "threshold": float(t), "op": op,
             "severity": sev, "passed": passed(v, t, op), "note": note} for c, la, tb, me, v, t, op, sev, note in checks]


NODE_SECS = {"check_env": 4, "ingest_ods": 68, "dim_load": 52, "dwd_job_base": 126, "dwd_text_enrich": 248, "build_window": 6,
             "llm_input": 38, "llm_extract": 140, "llm_ground": 57, "skill_suggest": 21, "dwd_job_detail": 97, "dwd_job_skill": 118,
             "dws_build": 164, "ads_market": 131, "ads_skill": 142, "skill_community": 14, "ads_community": 29, "ads_emerging": 63,
             "ads_student": 76, "dq_check": 71, "export_mariadb": 186, "report_and_refresh": 5}


def run_log_rows(raw_rows: int, n_checks: int):
    """主 Flow 最近 3 个 dt 的 start/done：节点与依赖取自 azkaban/jobinsight_main.flow，时间相对初始化时刻（@t0）。"""
    flow = yaml.safe_load((REPO / "azkaban/jobinsight_main.flow").read_text(encoding="utf-8"))
    nodes = {n["name"]: n for n in flow["nodes"]}
    rng = random.Random(SEED + 7)
    rows, batch_done = [], 0
    for back in (2, 1, 0):
        done: dict[str, int] = {}
        pending = list(nodes)
        while pending:
            for name in pending:
                deps = nodes[name].get("dependsOn", [])
                if all(d in done for d in deps):
                    break
            pending.remove(name)
            start = max((done[d] for d in deps), default=0) + rng.randint(1, 3)
            secs = max(1, round(NODE_SECS.get(name, 30) * rng.uniform(0.9, 1.12)))
            done[name] = start + secs
            cmd = nodes[name]["config"]["command"]
            hive = re.search(r"run_hive\.sh (\S+\.sql)", cmd)
            py = re.search(r"run_py\.sh (\S+)", cmd)
            llm = re.search(r"llm_stage\.sh (\w+)", cmd)
            day = f"@t0 - INTERVAL {back} DAY"
            batch = f"CONCAT('demo-', DATE_FORMAT({day}, '%Y%m%d'))"
            if hive:
                d0, d1 = f"'{hive.group(1)}'", f"'{hive.group(1)} {secs}s'"
            elif py:
                d0, d1 = f"'py {py.group(1)}'", f"'py {py.group(1)} {secs}s'"
            elif llm:
                d0, d1 = f"'llm {llm.group(1)}'", f"'llm {llm.group(1)} {secs}s'"
            else:
                d0, d1 = {"ingest_ods": ("'datax ingest_job_raw'", f"'ingest: {raw_rows} rows'"),
                          "dq_check": ("'dq'", f"'dq: {n_checks} checks, 0 block failures'"),
                          "export_mariadb": ("'export'", f"CONCAT('export: batch ', {batch})"),
                          "report_and_refresh": ("'report'", "'cache refresh 200'")}.get(name, (f"'{name}'", f"'{name} {secs}s'"))
            for ev, at, det in (("start", start, d0), ("done", done[name], d1)):
                ts = f"{day} + INTERVAL {at} SECOND"
                dt = f"DATE_FORMAT({day}, '%Y-%m-%d')"
                rows.append({"host": "demo", "logged_at": Raw(ts), "dt": Raw(dt), "node": name, "event": ev, "detail": Raw(det),
                             "line_hash": Raw(f"SHA1(CONCAT_WS('\\t', 'demo', {ts}, {dt}, '{name}', '{ev}', {det}))")})
            if back == 0 and name == "export_mariadb":
                batch_done = done[name]
    return rows, batch_done


# ============================================================ SQL 输出
class Raw(str):
    """原样写入的 SQL 表达式（相对初始化时刻的时间等）。"""


def lit(v) -> str:
    if v is None:
        return "NULL"
    if isinstance(v, Raw):
        return str(v)
    if isinstance(v, bool):
        return str(int(v))
    if isinstance(v, int):
        return str(v)
    if isinstance(v, float):  # 含 numpy.float64（networkx 产出）
        return "NULL" if math.isnan(v) or math.isinf(v) else repr(float(v))
    s = str(v).replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "\\r").replace("\0", "\\0")
    return f"'{s}'"


def emit(fh, table: str, cols: list[str], rows: list[dict], limit: int = 900_000) -> None:
    fh.write(f"\n-- {table}: {len(rows)} 行\nTRUNCATE TABLE `{table}`;\n")
    head = f"INSERT INTO `{table}` ({', '.join(f'`{c}`' for c in cols)}) VALUES\n"
    buf, size = [], len(head.encode())
    for r in rows:
        if set(r) != set(cols):
            raise SystemExit(f"{table} 列不一致：多 {sorted(set(r) - set(cols))} 少 {sorted(set(cols) - set(r))}")
        v = "(" + ",".join(lit(r[c]) for c in cols) + ")"
        n = len(v.encode()) + 2
        if buf and size + n > limit:  # 每条语句控制在约 1MB 以内
            fh.write(head + ",\n".join(buf) + ";\n")
            buf, size = [], len(head.encode())
        buf.append(v)
        size += n
    if buf:
        fh.write(head + ",\n".join(buf) + ";\n")


def dim_rows(windows):
    return {
        "dim_category": [{"category_code": r["category_code"], "category_cn": r["category_cn"], "is_tech": int(r["is_tech"]),
                          "sort_no": int(r["sort_no"])} for r in D_CATEGORY],
        "dim_education": [{"education_level": r["education_level"], "edu_rank": int(r["edu_rank"]), "sort_no": int(r["sort_no"]),
                           "note": blank(r["note"])} for r in D_EDU],
        "dim_bucket": [{"bucket_type": r["bucket_type"], "bucket_code": r["bucket_code"], "bucket_label": r["bucket_label"],
                        "lo": to_int(r["lo"]), "hi": to_int(r["hi"]), "sort_no": int(r["sort_no"])} for r in D_BUCKET],
        "dim_city": [{"city": r["city"], "province": blank(r["province"]), "region": blank(r["region"]), "city_tier": blank(r["city_tier"]),
                      "lng": to_float(r["lng"]), "lat": to_float(r["lat"]), "source": blank(r["source"])} for r in D_CITY],
        "dim_window": windows,
        "dim_skill": [{"skill_id": r["skill_id"], "skill_name": r["skill_name"], "skill_type": r["skill_type"], "category_l1": r["category_l1"],
                       "category_l1_cn": D_L1.get(r["category_l1"], r["category_l1"]), "category_l2": blank(r["category_l2"]),
                       "emerging_group": blank(r["emerging_group"]) or "none", "learn_cost": to_int(r["learn_cost"]),
                       "domain": blank(r["domain"]) or "it", "status": blank(r["status"]) or "active", "source": blank(r["source"]),
                       "rule_trusted": to_int(r["rule_trusted"]) or 0, "taxonomy_version": blank(r["taxonomy_version"]) or "v1"} for r in D_SKILL],
        "dim_skill_alias": [{"rule_id": r["rule_id"], "norm_key": blank(r["norm_key"]), "pattern": blank(r["pattern"]), "skill_id": r["skill_id"],
                             "rule_type": r["rule_type"], "priority": to_int(r["priority"]), "approved_by": blank(r["approved_by"]),
                             "approved_at": blank(r["approved_at"])} for r in D_ALIAS],
        "dim_skill_relation": [{"skill_a": r["skill_a"], "skill_b": r["skill_b"], "relation": r["relation"], "confidence": to_float(r["confidence"]),
                                "source": blank(r["source"]), "reviewed": to_int(r["reviewed"])} for r in D_REL],
        "dim_skill_blocklist": [{"norm_key": r["norm_key"], "reason": blank(r["reason"]), "source": blank(r["source"])} for r in D_BLOCK],
    }


WINDOW_ROWS: list[dict] = []


def main() -> None:
    if os.environ.get("PYTHONHASHSEED") != "0":  # 社区发现里有字符串集合的遍历，固定哈希种子才能逐字节复现
        os.environ["PYTHONHASHSEED"] = "0"
        os.execv(sys.executable, [sys.executable, *sys.argv])
    ap = argparse.ArgumentParser(description="生成 ji_ads 演示数据（gzip SQL）")
    ap.add_argument("--jobs", type=int, default=20000)
    ap.add_argument("--out", type=Path, default=REPO / "deploy/mariadb/demo/50_ji_demo.sql.gz")
    args = ap.parse_args()
    check_config()
    jobs, js_rows, mentions = Gen(args.jobs).run()
    raw_rows = len(jobs) + round(len(jobs) * 0.068)  # 入仓行数 = 去重后 + 重复抓取
    counts = Counter(j["posted_month"] for j in jobs if j["is_overseas"] == 0)
    WINDOW_ROWS[:] = build_window(dict(counts), WINDOW_START, WINDOW_N)
    wmap = {r["month"]: r["window_id"] for r in WINDOW_ROWS}
    for j in jobs:
        j["window_id"] = wmap.get(j["posted_month"])
    ads = compute_ads(jobs, js_rows, mentions, raw_rows)
    tables = {t.mysql: [c[0] for c in t.cols] for t in load_tables(REPO)}
    data = dim_rows(WINDOW_ROWS)
    data["srv_job_detail"] = [{k: v for k, v in j.items() if not k.startswith("_")} for j in jobs]
    data["srv_job_skill"] = js_rows
    data |= {k: v for k, v in ads.items() if not k.startswith("_")}
    data["ads_llm_eval"] = eval_rows()
    data["ads_data_quality"] = dq_rows(jobs, js_rows, ads, raw_rows)
    if set(data) != set(tables):
        raise SystemExit(f"表不一致：多 {sorted(set(data) - set(tables))} 少 {sorted(set(tables) - set(data))}")
    runlog, export_done = run_log_rows(raw_rows, len(data["ads_data_quality"]))
    finished = Raw(f"@t0 + INTERVAL {export_done} SECOND")
    batch = [{"batch_id": Raw("CONCAT('demo-', DATE_FORMAT(@t0, '%Y%m%d'))"), "dt": Raw("DATE_FORMAT(@t0, '%Y-%m-%d')"), "table_name": t,
              "row_count": len(data[t]), "export_mode": "demo", "finished_at": finished} for t in tables]

    args.out.parent.mkdir(parents=True, exist_ok=True)
    with open(args.out, "wb") as raw, gzip.GzipFile(filename="", mode="wb", fileobj=raw, mtime=0, compresslevel=9) as gz:
        fh = io.TextIOWrapper(gz, encoding="utf-8", newline="\n")
        fh.write("-- 智岗罗盘 ji_ads 演示数据：全部为 dev/demodata/gen_demo.py 随机生成的虚拟数据（source='demo'，公司名虚构），"
                 "不是真实招聘信息。\n-- 由 MariaDB 初始化目录执行；数仓真实回流（load_mariadb / DataX）会整体替换这些表。\n"
                 "SET NAMES utf8mb4;\nUSE ji_ads;\nSET @t0 = NOW() - INTERVAL 1 HOUR;  -- 最近一次（虚拟）主 Flow 的开始时刻\n"
                 "SET unique_checks = 0;\n")
        for t in tables:
            emit(fh, t, tables[t], data[t])
        emit(fh, "ads_sync_batch", ["batch_id", "dt", "table_name", "row_count", "export_mode", "finished_at"], batch)
        emit(fh, "pipeline_run_log", ["host", "logged_at", "dt", "node", "event", "detail", "line_hash"], runlog)
        fh.write("\nSET unique_checks = 1;\n")
        fh.flush()
        fh.detach()
    report(jobs, data, args.out)


def report(jobs, data, out: Path) -> None:
    base = [j for j in jobs if j["is_overseas"] == 0]
    n = len(base)
    print("== 各表行数")
    for t in sorted(data):
        print(f"  {t:<28} {len(data[t]):>7}")
    cat = Counter(j["job_category"] for j in base)
    print("== 类别占比  " + "  ".join(f"{CAT[c]['category_cn']} {cat[c] / n:.1%}" for c in sorted(cat, key=lambda c: -cat[c])))
    tier = Counter(j["city_tier"] for j in base)
    print("== 城市档占比  " + "  ".join(f"{t} {tier[t] / n:.1%}" for t in TIERS if tier[t]) + f"  （境外另 {len(jobs) - n}）")
    sal = sorted(j["salary_avg"] for j in base if j["has_salary"] == 1)
    print(f"== 薪资覆盖 {len(sal) / n:.1%}  中位数 {percentile(sal, .5):.0f} 元/月；本科 {sum(j['education_level'] == '本科' for j in base) / n:.1%}；"
          f"应届友好 {sum(j['is_fresh_friendly'] for j in base) / n:.1%}")
    kpi = {r["metric_key"]: r for r in data["ads_overview_kpi"]}
    print(f"== KPI  job_cnt {kpi['job_cnt']['metric_value']:.0f}  skill_coverage {kpi['skill_coverage']['metric_value']}  "
          f"avg_skills {kpi['avg_skills']['metric_value']}  posted {kpi['posted_range']['metric_text']}")
    print("== 时间窗  " + "  ".join(f"{r['window_id']} {r['window_label']} n={r['n_jobs']}" for r in data["dim_window"]
                                  if r["month"] == r["start_month"]))
    print("== 新兴技能组渗透率（窗口：pen [ci]）")
    for g in GROUPS:
        rows = sorted((r for r in data["ads_emerging_trend"] if r["emerging_group"] == g and r["skill_id"] == "_ALL_"), key=lambda r: r["sort_no"])
        print(f"  {g:<13}" + "  ".join(f"{r['window_id']} {r['pen']:.3f} [{r['ci_low']:.3f},{r['ci_high']:.3f}]" for r in rows))
    dq = data["ads_data_quality"]
    print(f"== 质量检查 {len(dq)} 项，未通过：{[r['check_id'] for r in dq if not r['passed']]}")
    print(f"== 输出 {out}  {out.stat().st_size / 1024 / 1024:.2f} MB")


if __name__ == "__main__":
    main()
