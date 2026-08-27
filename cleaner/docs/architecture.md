# JobClean 总体设计框架

Version: **0.1.0** · 最后更新：2026-05-31（见 §14 本轮更新）

## 1. 文档目的

本文是 JobClean 的设计骨架，参考 [`jobclaw/docs/overall-design-framework.md`](../../jobclaw/docs/overall-design-framework.md) 的写法。

它不是实现细节清单，而是后续实现必须遵守的边界。

JobClean 只服务一个目标：把 `jobclaw` 产出的多源异构招聘数据，洗成下游
（知识图谱 / 大模型抽取 / 人岗匹配 / 动态演化）可直接消费的中间产物。

赛题 100 分制评分里，JobClean 不直接背 90% 准确率，但它影响：

- **作品完整性 30 分**：闭环里"数据采集 → 数据清洗 → 图谱构建 → ..."的中间一段
- **实用价值 30 分**：JD 解析 / 简历提取 / 匹配三项准确率的输入质量
- **技术创新性 25 分**：时滞 / 噪声 / 抄袭 应对方案 + 大模型幻觉防控的事实校验入口
- **单元测试覆盖率 ≥ 60%**：本仓直接持有这条硬指标

## 2. 设计原则

### 2.1 输入只来自 jobclaw 的统一结构

- JobClean 不重新做"字段对齐"——`jobclaw` 已经把腾讯/智联/Boss 等来源的原始字段
  映射成了同一套结构化 `JobRecord`（早期 17 列，接入智联后扩展到 23 列）。
- 因此 JobClean 的核心责任是**字段内的语义清洗**，而不是字段间的归一。

### 2.2 单一职责的清洗器

- 每个 cleaner 只做一件事，文件 ≤ 100 行，配一个测试文件。
- 当某条规则需要多个字段共同决定（如 `in_scope` 看 `job_family + title + description`），
  在 `pipeline.py` 这一层把这些字段串接传入 cleaner，而不是让 cleaner 反向去摸完整记录。

### 2.3 规则优先，模型其次

- L1 阶段不允许调网络/大模型。原因：
  - 规则版可重现、跑得快、可写测试
  - 大模型抽取出的字段必须能在原文里找到证据（防幻觉），所以规则版本身就是
    L2 的"事实基线"
- L2 之后接讯飞星火，但仍由 L1 的清洗结果作为 prompt 的输入。

### 2.4 输出"原始列 + 增量列"

- 不删除、不改写 `jobclaw` 的任何原列（除非显式修复明显错误）。
- 所有清洗结果都以**新增列**出现，便于下游做 A/B 对比与回溯。
- `content_hash` 透传，作为跨层对齐的天然 key。

### 2.5 数据体检与处理本身同等重要

- 每次运行都产出一份 JSON 报告（`reports.py`），包含覆盖率、分布、空值、月度跨度。
- 体检报告本身就是给评委看的"数据可观测性证据"。

## 3. 系统分层

JobClean 的层次结构：

```
                       jobclaw (上游)
                            │
                            │  JobRecord（JSON / SQLite，最多 23 列）
                            ▼
     ┌────────────────────────────────────────────┐
     │                io.py                       │  读输入 / 写输出
     └────────────────────────────────────────────┘
                            │
                            ▼
     ┌────────────────────────────────────────────┐
     │             pipeline.py                    │  把 cleaner 串起来
     │   clean_record(raw) -> enriched record     │
     └────────────────────────────────────────────┘
        │     │     │     │     │     │     │     │
        ▼     ▼     ▼     ▼     ▼     ▼     ▼     ▼
     title  exp  salary edu  city tags skills desc/scope
                            │
                            ▼
     ┌────────────────────────────────────────────┐
     │       reports.py  /  exporters/ai_ready    │  体检 + AI-ready 投影
     └────────────────────────────────────────────┘
                            │
                            ▼
                       下游（图谱 / 大模型 / 匹配）
```

每个 cleaner 都是 pure function，不持状态、不 IO；这意味着它们可以：

- 并行运行（如果未来数据量大）
- 单独 benchmark
- 单独打补丁，不影响其它 cleaner

## 4. 输入字段

来自 `jobclaw` 的结构化列（早期 17 列，接入智联后扩展到 23 列）：

```text
source, source_job_id, job_url,
title, company_name,
city, location_text, district,
salary_text, experience_text, education_text,
description_text,
posted_at_raw, posted_at_date,
tags, skill_tags, welfare_tags,
company_url, company_size, industry_name,
is_active, crawled_at, content_hash
```

老的 17 列导出仍可直接读，`pipeline` 给缺失列补空串（向后兼容）。
字段口径见 [`jobclaw/src/jobclaw/models.py`](../../jobclaw/src/jobclaw/models.py)，本文不再赘述。

## 5. 各 cleaner 契约

### 5.1 `cleaners/title.py`

| 入参 | 出参 |
|---|---|
| `raw: str` | `str`（规范化后的标题） |

规则：

1. NFKC 归一（全角 → 半角）
2. 去 `#xxx#` 包裹
3. 去 `27260-` 这样的数字前缀
4. 折叠多余空白

不做：去括号注释、翻译、统一大小写（这些会改变信息含量）。

### 5.2 `cleaners/experience.py`

| 入参 | 出参 |
|---|---|
| `raw: str` | `(min: int \| None, max: int \| None)` |

支持：

- 中文经验短语：`三年以上工作经验` → `(3, None)`
- 中英文数字：阿拉伯数字与"一二三...十"
- 数字范围：`3-5年`、`3~5年` → `(3, 5)`
- 入门级下限：`1年以下`、`一年以下` → `(0, N)`（与"经验不限"区分：后者无数字信号）
- 不限/空：`(None, None)`

不做：解析"应届/实习"等非年限语义。

### 5.3 `cleaners/city.py`

| 入参 | 出参 |
|---|---|
| `raw_city: str` | `{city, district, province, country, is_china}` |

口径：

- 中国大陆 → `country="中国"`、`is_china=1`，并尽量拆出城市/区/省
- 港澳台 → `is_china=0`（赛题侧重大陆数字经济，港澳台单列）
- 其它已知海外城市 → 对应国名、`is_china=0`
- 未知 → `country="未知"`、`is_china=0`

`is_china` 是 AI-ready"仅中国境内"过滤的依据；`pipeline` 同时以
`is_domestic` 别名透传该值，保持对旧消费方的向后兼容。

### 5.4 `cleaners/tags.py`

| 入参 | 出参 |
|---|---|
| `tags: str`（分号分隔） | `{org_unit, job_family, product}` |

腾讯专用三元结构：`BG;职类;产品名`。

- `org_unit` 必须是已知 BG（IEG/CSIG/WXG/TEG/CDG/PCG/S1/S2/S3），否则留空
- `job_family` 必须是已知职类（技术/产品/设计/...），否则留空
- `product` 第三段，原样保留

非腾讯来源（智联、Boss）的 tags 语义是技能/福利标签，**不应**走这个 cleaner。
等接入第二个数据源时，会按 `source` 分流。

### 5.5 `cleaners/description.py`

| 入参 | 出参 |
|---|---|
| `raw: str` | `{cleaned, responsibility, requirement, extra, _seg_method, _seg_confidence}` |

- 先做空白与换行规范化（`\r\n` → `\n`、过多空行折叠）
- 按 `\n\n` 切段，再用 `_explode` 在段内的标题行处二次切分
  （救回智联那种"职责/要求"挤在单段里、靠 `\n` 分行的描述）
- 启发式分配：
  1. 段头出现"职责/工作内容/Responsibilities/Role" → 职责
  2. 段头出现"要求/任职/岗位要求/Qualifications" → 要求
  3. 剩下的无标题段按文档顺序填空槽，再多就进 `extra`
- **同类标题段取最长**：若有多段都判为"要求"（常见情形是一个被空行挤出正文的
  光标题 `任职要求:` 加上真正承载内容的段），取最长的那段占槽，落选段进 `extra`，
  内容绝不静默丢弃。
- **切分自检**（`_segment_quality`）：给规则切分打 `[0,1]` 分。空要求段、过短、
  只有标题没正文、缺要求信号词、命中企业套话都会扣分。判断"只有标题"时，用
  `_strip_leading_title_line` **剥掉标题词后的正文长度**来判，所以
  `Qualifications:` / `岗位要求` 这类光标题不再蒙混过 0.6 阈值。
  `_strip_leading_title_line` 只剥标题词本身（含尾随包裹符 `】：·` 等），
  保留同一行内标题后的正文（`任职要求:本科以上学历…`），且只在第一行判定，
  不影响正文里的编号行。
- **LLM 兜底（默认关）**：仅当传入 `llm_client` 且规则切分自检不过关时，才调模型
  重切；返回的两段必须能在原文里定位（grounding 校验）才采纳，杜绝幻觉污染。
  不传客户端时全程纯规则、不碰网络。

为什么不直接调大模型：因为这一层要保证可在毫秒级跑万级数据，并且
为 L2 的事实校验提供"原文段落 + 偏移"的稳定基线。

### 5.6 `cleaners/scope.py`

| 入参 | 出参 |
|---|---|
| `job_family, title, description, source` | `int`（1/0） |

**按源分策略**（见 §14 本轮更新）：上游各爬虫撒网范围不同，
scope 必须按 `source` 分别处理，不能一刀切。

1. **预筛源**（`_PRE_FILTERED_SOURCES`，目前含 `zhilian`）→ 直接 in_scope。
   智联爬虫在上游已按 IT 职业类别码（`S_SOU_JD_JOB_LEVEL3`）抓取，每条几乎都是
   数字技术岗；再套腾讯式关键词过滤会误杀大量 `.NET / 半导体 / 通信 / 嵌入式` 岗位。
2. **广撒源**（如 `tencent`，逐家职类全量抓）→ 沿用两段式：
   - `job_family == "技术"` → 直接 in_scope
   - 其他职类下，标题/描述命中赛题关键词 → in_scope
3. **未知源** → 回落到广撒源逻辑（不给免检通行证）。

关键词分两类：

- **中文词**：作为子串匹配（`大模型`、`大数据`、`知识图谱` 等）
- **拉丁词**：用 ASCII 边界保护（`(?<![A-Za-z0-9])AI(?![A-Za-z0-9])`）

为什么不用普通 `\b`：Python 正则的 `\W` 把中文当作 word character，导致
`AI产品` 中 `AI` 后面的 `产` 不算边界。改用 ASCII-only lookahead/lookbehind
让中文字符也算边界，这样 `AI产品` 命中、Photoshop 的 `Sai` 不命中。

这两条（按源分策略、AI 边界）都是真实数据上踩到的坑，已在
[tests/test_scope.py](../tests/test_scope.py) 留回归测试。

## 6. pipeline 编排

`pipeline.clean_record(raw)`：

1. 先跑可独立的 cleaner（title / city / experience / tags）
2. 再跑 description（拿到段落结构）
3. 最后跑 scope（依赖 family + title + description.cleaned）
4. 把所有原列与新列合并返回

`pipeline.clean_records(records)` 仅做循环；如未来需要并行，可在此处替换。

## 7. 一条记录的旅程（端到端走查）

下面用一条**真实的腾讯样本**贯穿全流程，把抽象的"分层"落到一条具体记录上。

### 7.1 选样

```json
{
  "source": "tencent",
  "source_job_id": "2036004133923876864",
  "title": "#QQ游戏中心-发行运营#",
  "city": "深圳",
  "experience_text": "一年以上工作经验",
  "education_text": "",
  "salary_text": "",
  "tags": "PCG;产品;QQ游戏",
  "description_text": "1.负责腾讯精品游戏的QQ发行...\n\n1.本科及以上学历...\n\n用户为本...",
  "posted_at_date": "2026-05-22",
  "content_hash": "0178aa70...",
  ...（共 17 个字段）
}
```

### 7.2 流程总览

```text
你敲命令
   │
   ▼
cli.py 解析参数  ──►  io.py 读文件  ──►  pipeline.py 逐条加工
                                                  │
                                                  ▼
                                       9 个 cleaner 依次跑
                                                  │
                                                  ▼
                                       合并成"原始列 + 派生列"
                                                  │
                                                  ▼
                            io.py 写盘  ◄──  reports.py 算体检
                                                  │
                                                  ▼
                                            终端打印报告
```

### 7.3 第 1 步 — 命令解析

```bash
python -m jobclean clean \
  --input  ../jobdata-raw/岗位数据/tencent-jobs-all.json \
  --output data/cleaned_tencent_jobs.json \
  --in-scope-output data/cleaned_tencent_in_scope.json \
  --report data/cleaned_tencent_report.json
```

- Python 找到 `src/jobclean/__main__.py`，转发给 `cli.main()`
- argparse 解析参数，路由到 `handle_clean(args)`

到这一步还**没碰任何数据**，只是把"用户要做什么"读懂了。

### 7.4 第 2 步 — io.py 把 JSON 文件读成内存列表

`read_export_json` 做的事就一句：

```python
with path.open("r", encoding="utf-8") as f:
    data = json.load(f)
return [dict(item) for item in data]
```

- 输入：17 MB 的 JSON
- 输出：长度 2662 的 Python 列表，每个元素是 17 键的 dict

### 7.5 第 3 步 — pipeline 逐条进 clean_record

`clean_records` 只是个循环：

```python
def clean_records(records):
    return [clean_record(item) for item in records]
```

下面看单条记录在 `clean_record` 里被怎样加工。

### 7.6 第 4 步 — 各 cleaner 依次跑

> 下面挑几个代表性的 cleaner 走查；salary/education/skills 等同理，按"raw → 规则 → 派生列"展开。

#### 4.1 标题规范化

```text
"#QQ游戏中心-发行运营#"
   ↓ NFKC（全角→半角）
   ↓ 去 #...# 包裹
   ↓ 去数字前缀（这条没有）
   ↓ 折叠空白
"QQ游戏中心-发行运营"
```

→ `title_normalized = "QQ游戏中心-发行运营"`

#### 4.2 城市 → 国家 / 是否境内

```text
"深圳"  →  查内置字典  →  city=深圳, province=广东, country=中国, is_china=1
```

→ `city_normalized = "深圳"`、`country = "中国"`、`is_china = 1`（`is_domestic` 同值别名）

#### 4.3 中文经验短语 → 年限

```text
"一年以上工作经验"
   ↓ 正则匹配 "一年以上"
   ↓ "一" 转数字 1
   ↓ 因含"以上"，上限留空
(1, None)
```

→ `exp_min_years = 1`、`exp_max_years = ""`

#### 4.4 拆 tags

```text
"PCG;产品;QQ游戏"
   ↓ 按 ; 切
   ↓ "PCG" 在 BG 白名单 → org_unit
   ↓ "产品" 在职类白名单 → job_family
   ↓ 第 3 段 → product
{org_unit: "PCG", job_family: "产品", product: "QQ游戏"}
```

#### 4.5 切描述段（信息量最大的一步）

```text
原文：3 段中文，用 \n\n 分隔
   ↓ \r\n 统一成 \n
   ↓ 折叠 3 个以上换行
   ↓ 按 \n\n 切，再在段内标题行处二次切分
   ↓ 段头关键词命中？无 → 待定
   ↓ 按文档顺序填空槽（同类标题段取最长，落选进 extra）：
       第 1 段 → desc_responsibility
       第 2 段 → desc_requirement
       第 3 段 → desc_extra
   ↓ 切分自检打分；不过关且开了 LLM 才兜底（带 grounding 校验）
```

→ `desc_responsibility = "1.负责腾讯..."`、`desc_requirement = "1.本科及以上..."`、`desc_extra = "用户为本..."`

#### 4.6 赛题相关性判断（依赖前面两个 cleaner）

```text
job_family="产品"（来自 4.4）
desc_cleaned=...（来自 4.5）
   ↓ 第 1 关：职类是不是"技术"？  否
   ↓ 第 2 关：标题/描述命中赛题关键词？
       "大数据"、"机器学习"、"AI"（带边界）等都没命中
   ↓
0
```

→ `in_scope = 0`

### 7.7 第 5 步 — 合并成"原 17 + 新 13"

```python
cleaned = dict(raw)            # 拷一份原始列，一字不改
cleaned.update({               # 追加派生列
    "title_normalized": ...,
    "city_normalized": ..., "district": ..., "province": ...,
    "country": ..., "is_china": ..., "is_domestic": ...,
    "exp_min_years": ..., "exp_max_years": ...,
    "salary_min_month": ..., "salary_max_month": ...,
    "education_level": ...,
    "org_unit": ..., "job_family": ..., "product": ...,
    "desc_cleaned": ..., "desc_responsibility": ...,
    "desc_requirement": ..., "desc_extra": ...,
    "seg_method": ..., "seg_confidence": ...,
    "skill_candidates": ..., "skill_sources": ...,
    "in_scope": ...,
})
return cleaned
```

样本现在长这样（原始列 + 派生列）：

```python
{
  # 原始列原封不动
  "source": "tencent", "title": "#QQ游戏中心-发行运营#",
  "city": "深圳", "tags": "PCG;产品;QQ游戏",
  "content_hash": "0178aa70...", ...

  # 追加的派生列（节选）
  "title_normalized": "QQ游戏中心-发行运营",
  "city_normalized": "深圳", "province": "广东",
  "country": "中国", "is_china": 1, "is_domestic": 1,
  "exp_min_years": 1, "exp_max_years": "",
  "org_unit": "PCG", "job_family": "产品", "product": "QQ游戏",
  "desc_cleaned": "...", "desc_responsibility": "...",
  "desc_requirement": "...", "desc_extra": "...",
  "in_scope": 0,
}
```

### 7.8 第 6 步 — 落盘 + 算报告

```text
io.write_json(cleaned, "cleaned_tencent_jobs.json")        # 2662 条全量
iter_in_scope(cleaned) → io.write_json(...)                # 1908 条相关子集
build_report(cleaned) → write_report + report_to_text      # 体检报告 + 终端摘要
```

`build_report` 做的事是**纯统计**：数 `in_scope==1` 的有多少、按 `country` 计数、按 `posted_at_date[:7]` 分桶。它不改任何记录。

### 7.9 一张图总结

```text
JSON 文件里这条原始记录
        │
        ▼
[ io.read_export_json ]                  dict(17 keys)
        │
        ▼
[ pipeline.clean_record ]
   │
   ├── title         "#QQ..."        → "QQ..."
   ├── city          "深圳"          → 深圳/广东/中国, is_china=1
   ├── experience    "一年以上..."    → (1, None)
   ├── salary/edu    (智联才有值)     → 月薪区间 / 学历枚举
   ├── tags          "PCG;产品;QQ"   → {org_unit, family, product}
   ├── skills        requirement+tag → skill_candidates
   ├── description   "...\n\n..."    → {resp, req, extra}
   └── scope         family + desc   → 0
        │
        ▼
合并 → dict(原始列 + 派生列)
        │
        ├──► io.write_json     全量 → cleaned_tencent_jobs.json
        ├──► iter_in_scope     子集 → cleaned_tencent_in_scope.json
        ├──► build_ai_ready    紧凑 → cleaned_tencent_ai_ready.json
        └──► build_report      统计 → cleaned_tencent_report.json
                                  ↓
                              终端打印
```

### 7.10 几个常见疑问

- **cleaner 为什么是这个顺序？** 大多数（title/city/experience/salary/education/tags/skills）互不依赖，顺序无所谓；description 必须在 scope 之前；scope 必须最后，因为它要用 `job_family`（来自 tags）和 `desc_cleaned`（来自 description）。
- **一条记录在内存里被改了几次？** 只创建 1 个新 dict（`dict(raw)` 那一下），后续所有 cleaner 的输出都是 `update()` 加键。原始 raw dict 自始至终没动。
- **几千条数据要花多久？** 本机数百毫秒。默认全是字符串处理 + 正则，没 IO 没网络（除非显式开 LLM 兜底）。
- **某条 cleaner 报错怎么办？** 当前直接抛出，一条坏数据停整个 batch。这是有意的：第一版要让 bug 显形而不是悄悄吞掉。等数据量更大、错误模式更明确后，再考虑 try/except + 错误队列。

## 8. 输出

### 8.1 文件

- `cleaned_tencent_jobs.json` — 全量清洗结果
- `cleaned_tencent_in_scope.json` — 只保留 `in_scope == 1` 的子集
- `cleaned_tencent_ai_ready.json` — 紧凑 AI-ready 子集（见下）
- `cleaned_tencent_report.json` — 体检报告

格式都是 UTF-8、`indent=2` 的 JSON 数组（或对象）。
未来如果数据量增长，会切到 Parquet（pandas 已是依赖）。

#### AI-ready 子集（`exporters/ai_ready.py`）

把 30 多列冗长记录投影成下游（技能抽取 / 人岗匹配 / 图谱构建）直接可消费的
紧凑 schema，每条通常 < 1 KB，带稳定 `job_id` + `content_hash` 可回溯。

默认口径是 **`in_scope == 1` 且 `is_china == 1`**：
`in_scope_only` 滤掉赛题范围外，`china_only` 再滤掉海外岗（否则会漏进约 200 条
新加坡/美国/日本等"主题相关但不在中国境内"的记录）。两者都可传 `False`
放宽到全集（调试或全球分析时用）。

各源都缺的字段（如薪资/学历在智联 100% 有、在腾讯多为空）一律以 `null` 输出而非省略，
保证 schema 跨源统一。

### 8.2 体检报告字段

```text
total_records           总条数
in_scope_records        赛题相关条数
domestic_records        中国大陆条数
field_coverage          关键派生字段的覆盖率
top_countries           国家 Top 15
top_cities              城市 Top 20（仅 in_scope 且中国境内，对应 AI-ready 口径）
top_org_units           腾讯 BG Top 15
top_job_families        职类 Top 15
posted_months           月度发布量分布（用于动态演化分析）
```

## 9. CLI

```bash
python -m jobclean clean
  --input  <jobclaw export json> | --db <jobclaw sqlite>
  --source <name>                # SQLite 时按来源过滤
  --all-versions                 # SQLite 时含历史版本
  --output <path.json>           # 必填
  --in-scope-output <path.json>  # 可选
  --ai-ready-output <path.json>  # 可选：紧凑 AI-ready 子集
  --report <path.json>           # 可选
  --use-llm                      # 可选：低质量切分时调 LLM 兜底（默认关，读环境变量）
```

## 10. 测试策略

- 每个 cleaner 一个 `tests/test_*.py`，覆盖正常路径 + 至少一条边界
- pipeline 测试覆盖"原列保留 + 新列追加"
- CLI 测试用 tmp_path 写一份小样本，跑端到端
- 真实数据上踩到的 bug，一律先加测试再改代码（已有回归案例：`Sai` 误匹配 AI、
  CRLF 换行处理、`任职要求:正文` 单行标题不被整行删空、光标题被自检正确拦截）

当前 143 个用例，覆盖率 96%。

## 11. 路线图

L1–L4 是本项目自定的阶段划分（L = 阶段），不是赛题或行业标准。
下表如实标注每层做到哪了，避免"文档说待开、代码已做"的错位。

| 层 | 目标 | 主要产物 | 状态 |
|---|---|---|---|
| **L1** | 字段级规则清洗 + 体检 | enriched JSON（原列 + 派生列）、AI-ready 子集、体检报告 | ✅ 本版本 |
| **L2** | 从 `desc_requirement` 抽技能 | `skill_candidates` / `skill_sources`（词典版）→ 后续加 LLM 版 + evidence 偏移 | 🟡 词典版已落地，LLM 版 / 偏移待开 |
| **L3** | 同义词归一 | `skills_master(skill_id, canonical, aliases)`（K8s/Kubernetes/k8s 合一） | 待开 |
| **L4** | 抄袭检测 + 时序快照 | 跨平台查重（SimHash/MinHash）、月度供给快照 `fact_skill_demand_monthly` | 待开 |

各层的接力点：

- L1 → L2：`desc_requirement` 提供高信号密度文本，cleaner 已把它从噪音里切出来；
  `skills.py` 的词典版已经在这段上跑，输出去重后的 `skill_candidates`（带 requirement/tag 来源）。
- L2 词典版 → LLM 版：词典命中是高精度低召回的基线，LLM 版用来补召回，
  并补上每个技能词在原文的 evidence 偏移（词典版当前只给 surface form，未给偏移）。
- L2 → L3：每条技能词都带 surface form，方便归一聚合。
- L3 → L4：同义词归一后，时序快照才有意义（不然一个技能会被拆成多个）。

## 12. 一句话结论

JobClean 不应长成"一个会调大模型的复杂 ETL 框架"。
它应长成"一组单一职责、可单测、可追溯的规则清洗器，
为 L2/L3/L4 准备**可验证的事实基线**"。

- 上层是清洗结果（可被任何下游消费）
- 下层是 jobclaw 的统一结构（不假设来源）
- 中间靠 cleaner 解耦
- 体检报告是这一层的"门面"

## 13. 文件清单（每个文件干什么）

### 13.1 仓库根

| 路径 | 作用 |
|---|---|
| `README.md` | 项目门户。5 分钟读完知道是什么、怎么跑、看哪。给队友/评委用。 |
| `pyproject.toml` | Python 包描述。声明依赖（pandas）、CLI 入口（`jobclean = jobclean.cli:main`）、pytest 配置、构建后端（hatchling）。 |
| `.gitignore` | 排除 `data/`（运行产物，可重生成）、`__pycache__/`、`.coverage` 等。源码与文档照常入库。 |
| `docs/architecture.md` | 本文。设计骨架与文件清单。给深读者用。 |

### 13.2 `src/jobclean/` 包

| 路径 | 作用 | 状态/规模 |
|---|---|---|
| `__init__.py` | 包标识 + `__version__ = "0.1.0"`。无业务逻辑。 | 1 行 |
| `__main__.py` | 让 `python -m jobclean` 可用。委派给 `cli.main`。 | 4 行 |
| `cli.py` | 命令行入口。解析 `clean` 子命令、串起 `io → pipeline → reports`、把结果打印到终端。 | argparse 一层薄壳 |
| `io.py` | 输入输出。读 `jobclaw` 的 JSON 导出 (`read_export_json`) 和 SQLite (`read_sqlite`)；写清洗结果 (`write_json`)。同时定义输入字段常量 `JOBCLAW_EXPORT_FIELDS`。 | 标准库 + sqlite3 |
| `pipeline.py` | 编排器。`clean_record(raw)` 把所有 cleaner 的输出合并成"原列 + 派生列"，并把 `source` 透传给 scope/tags、把 `llm_client` 透传给 description；`clean_records(iter)` 仅做循环。是 cleaner 唯一的调用方。 | 纯函数 |
| `reports.py` | 体检报告。`build_report(records)` 算 total/in_scope/domestic/各 Top（含 `top_cities`）/月度分布；`write_report` 落 JSON；`report_to_text` 渲染终端摘要；`iter_in_scope` 过滤子集。 | 纯统计 |
| `llm.py` | LLM 兜底基础设施：客户端、缓存、prompt 哈希、`safe_chat`。仅 description 在自检不过关时按需调用。 | 默认不启用 |
| `exporters/ai_ready.py` | 把 enriched 记录投影成紧凑 AI-ready schema。`build_ai_ready` 默认只留 `in_scope==1 且 is_china==1`（`in_scope_only` / `china_only` 可关）。 | 纯投影 |

### 13.3 `src/jobclean/cleaners/` —— 9 个单一职责清洗器

| 路径 | 职责 | 入参 | 出参 |
|---|---|---|---|
| `__init__.py` | 包标识。无逻辑。 | — | — |
| `text_utils.py` | 公共文本工具：`clean_text`（换行/空白规范化）、`strip_leading_bullets`（剥行首项目符号/编号）。被 description 等复用。 | `str` | `str` |
| `title.py` | 标题规范化（去 `#xxx#` 包裹、`27260-` 数字前缀、全角转半角、折叠空白）。 | `raw: str` | `str` |
| `experience.py` | 中文经验短语 → 年限范围。覆盖"三年以上工作经验"、"3-5年"、"不限"、"1年以下"→(0,1) 等。 | `raw: str` | `(min: int\|None, max: int\|None)` |
| `salary.py` | 中文薪资串 → 月薪范围（RMB 元）。`4-6万`→(40000,60000)；按天/时计酬（`元/天`）置空避免污染月薪口径。 | `text: str` | `(min: int\|None, max: int\|None)` |
| `education.py` | 学历短语归一到固定枚举：`不限/大专/本科/硕士/博士`，未知/空归 `""`。 | `text: str` | `str` |
| `city.py` | 城市 → 城市/区/省/国家 + `is_china`。维护内置字典；港澳台单列；未知归 `("未知", 0)`。 | `city: str` | `dict` |
| `tags.py` | 拆腾讯三元 tag (`BG;职类;产品`)；按 `source` 分流，非腾讯源不误拆。`org_unit`/`job_family` 走白名单，未知留空。 | `raw_tags, source` | `{org_unit, job_family, product}` |
| `skills.py` | 词典法技能抽取：种子词典 `data/skills_seed.txt` 进程级缓存，从 requirement 文本 + skill_tags 命中技能，带来源。 | `requirement, skill_tags` | `list[dict]` |
| `description.py` | 描述清洗 + 切段。规范换行、按 `\n\n`+段内标题切，关键词启发式分职责/要求段（**同类取最长**，落选进 `extra`）；切分自检按去标题后正文长度判分；可选 LLM 兜底（grounding 校验）。 | `raw, llm_client` | `{cleaned, responsibility, requirement, extra, _seg_method, _seg_confidence}` |
| `scope.py` | 赛题相关性判断。**按源分策略**：预筛源（智联）直通；广撒源（腾讯）走两段式（技术职类直通，其它需命中关键词）；未知源回落广撒逻辑。中文词作子串匹配，拉丁词用 ASCII 边界保护（解决"AI" 误匹配 "Sai" 的真实坑）。 | `job_family, title, description, source` | `int` (1/0) |

### 13.4 `tests/` —— 与模块一一对应

每个 cleaner / 导出器对应一个 `tests/test_*.py`，加上 pipeline 与 CLI 的端到端测试，
当前合计 **143 个用例、覆盖率 96%**。真实数据踩坑的回归案例（`Sai` 误匹配 AI、CRLF 换行、
单行标题 `任职要求:正文` 不被整行删空、光标题被自检拦截、按源 in_scope 策略等）都有专门用例锁死。

### 13.5 `data/`（运行产物，不入库）

| 路径 | 作用 |
|---|---|
| `cleaned_tencent_jobs.json` | 全量清洗结果（2662 条，约 17 MB） |
| `cleaned_tencent_in_scope.json` | `in_scope==1` 子集（~1908 条） |
| `cleaned_tencent_ai_ready.json` | 紧凑 AI-ready 子集（in_scope 且中国境内，~1687 条） |
| `cleaned_tencent_report.json` | 本次运行的体检报告，给评委看的"数据可观测性证据" |

> 这三份文件由 `python -m jobclean clean ...` 产出，可随时重生成，所以放进 `.gitignore`。
> 想留作汇报材料时，单独拷贝到仓外或上传到团队网盘。


## 14. 本轮更新（2026-05-31）

针对两份真实数据（`zhilian-shanghai.json` 1627 条、`tencent-jobs-all.json` 2662 条）
的处理，本轮对 5 个模块做了如下更新。更新后：143 测试通过、ruff clean、覆盖率 96%。

| 模块 | 更新内容 | 实测口径 |
|---|---|---|
| `scope.py` | `in_scope()` 改为**按源分策略**：新增 `source` 参数，`_PRE_FILTERED_SOURCES={"zhilian"}` 内的预筛源直通，腾讯等广撒源走两段式，未知源回落广撒逻辑。 | 智联 in_scope 100%（1627/1627），腾讯 in_scope 1908/2662 |
| `exporters/ai_ready.py` | `build_ai_ready()` 新增 `china_only=True`：在 `in_scope==1` 基础上再要求 `is_china==1`，AI-ready 只保留中国境内岗位。 | 腾讯 AI-ready 1687（排除 221 海外） |
| `description.py` | `_rule_segment` 同类标题段**取最长**而非第一个（落选段进 `extra`，内容不丢）；`_segment_quality` 新增 `_strip_leading_title_line`，按去掉标题后的正文长度判分，光标题不再越过 0.6 阈值。 | 光标题 requirement 判分 0.20（低于阈值，交 LLM 补救） |
| `experience.py` | 新增 `_BELOW_PATTERN`，`N年以下` → `(0, N)`，与"经验不限"区分。 | 智联 36 条入门级 `(0,1)` 信号 |
| `reports.py` | `build_report` 新增 `top_cities`（仅统计 `in_scope==1 且 is_china==1` 行），文本渲染同步。 | 报告含城市 Top 分布 |

### 14.1 去标题保留同行正文

`_strip_leading_title_line` 只剥离**标题词本身**（含尾随的包裹/分隔符 `】：·` 等），
保留同一行内标题后的正文（如 `任职要求:本科以上学历…`）；判定只在第一行进行，
不让 `strip_leading_bullets` 的 MULTILINE 行为影响正文里的编号行。
`test_description.py` 的 `test_quality_keeps_inline_title_and_body_requirement` 覆盖这一点。

### 14.2 最终产物口径

**AI-ready = 在赛题范围内 + 中国境内 + 每条带干净城市。** 双源合计约
**3314 条**（智联 1627 + 腾讯 1687），是下游图谱/抽取/匹配可直接消费的分析子集。
