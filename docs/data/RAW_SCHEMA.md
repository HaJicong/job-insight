# Raw 岗位数据 Schema

状态：已根据前期采集模块的结构化导出字段冻结，作为清洗入口的 raw 字段合同。本仓库不包含爬虫源码和完整 raw 数据，但保留本字段合同和 `data/sample/` 下的脱敏样本。

## 说明

raw 层保留源站字段的原始文本和必要追溯信息，不在该层做薪资、学历、经验、城市和技能的强标准化。字段清洗、枚举归一和分析标志位统一在 clean 层完成，详见 `docs/data/CLEAN_SCHEMA.md`。

当前主项目使用 2 万条混合样本 SQLite 作为正式分析 raw 输入（存放在仓库外的本地数据目录，不随 Git 分发）：

```text
<local-data-dir>/raw/jobs_mixed_sample_20000.sqlite3
```

样本组成：

```text
total = 20000
zhilian = 17366
tencent = 2634
```

开发仓库不将完整 SQLite 数据库纳入 Git；由于上传文件大小限制，课程提交包只随包附带随机 1000 条 raw 样本 `data/raw/jobs_mixed_sample_1000.sqlite3`，用于老师查看项目数据结构。

## 结构化岗位记录

| 序号 | 字段 | 类型 | 说明 |
| --- | --- | --- | --- |
| 1 | `source` | string | 数据来源，例如 `zhilian`、`tencent`。 |
| 2 | `source_job_id` | string | 源站岗位 ID。 |
| 3 | `job_url` | string | 岗位详情页链接。 |
| 4 | `title` | string | 源站岗位标题。 |
| 5 | `company_name` | string | 公司名称。 |
| 6 | `city` | string | 城市原始文本或源站解析城市。 |
| 7 | `district` | string | 区县原始文本。 |
| 8 | `location_text` | string | 完整地点文本，可能包含城市、区县、办公地等。 |
| 9 | `company_url` | string | 公司页链接。 |
| 10 | `company_size` | string | 公司规模原始文本。 |
| 11 | `industry_name` | string | 行业原始文本。 |
| 12 | `salary_text` | string | 薪资原始文本。 |
| 13 | `experience_text` | string | 经验要求原始文本。 |
| 14 | `education_text` | string | 学历要求原始文本。 |
| 15 | `responsibility_text` | string | 岗位职责原文或解析文本。 |
| 16 | `requirement_text` | string | 任职要求原文或解析文本。 |
| 17 | `description_text` | string | 岗位描述全文。 |
| 18 | `posted_at_raw` | string | 发布时间原始文本。 |
| 19 | `posted_at_date` | string | 发布时间日期文本，可为空。 |
| 20 | `tags` | string | 通用标签，导出为英文分号分隔。 |
| 21 | `skill_tags` | string | 技能标签，导出为英文分号分隔。 |
| 22 | `welfare_tags` | string | 福利标签，导出为英文分号分隔。 |
| 23 | `is_active` | string | 源站岗位状态标记，保留源文本或布尔文本。 |
| 24 | `crawled_at` | string | 采集时间，UTC ISO-8601 格式。 |
| 25 | `content_hash` | string | 基于内容字段生成的 SHA-256 哈希，用于去重和追溯。 |

导出格式：

- CSV：字段顺序与上表一致，标签字段用英文分号拼接。
- JSON：列表形式，字段名与上表一致。
- SQLite：主表 `job_records` 保存结构化岗位记录，视图用于抽样与覆盖核查。

## 原始快照记录

爬虫模块还支持保存源站快照，用于复现解析和排查源站字段变化。快照不进入 clean 主链路，但可以辅助追溯。

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `source` | string | 数据来源。 |
| `source_job_id` | string | 源站岗位 ID。 |
| `job_url` | string | 岗位详情页链接。 |
| `snapshot_type` | string | 快照类型，例如列表响应、详情响应或 HTML 页面。 |
| `snapshot_format` | string | 快照格式，例如 `json`、`html`、`text`。 |
| `snapshot_content` | string | 快照正文。 |
| `captured_at` | string | 快照采集时间。 |
| `snapshot_hash` | string | 快照内容哈希。 |

## 与 clean 层的映射

- `title` -> `job_title`
- `source`、`source_job_id`、`job_url` 进入追溯字段。
- `city`、`district`、`location_text` -> 标准化 `city`、`district`、`province`、`country`。
- `salary_text` -> `salary_min`、`salary_max`、`salary_avg`、`salary_unit`。
- `experience_text` -> `experience_min`、`experience_max`。
- `education_text` -> `education_level`。
- `industry_name` -> `industry`。
- `tags`、`skill_tags`、`description_text`、`requirement_text` -> `skills`、`job_category` 和 AI/LLM/应届友好标志位。
- `posted_at_date` / `posted_at_raw` -> `posted_date`。
- `crawled_at` -> `crawl_date`。

## 约束

- raw 层不覆盖原始数据，不做不可逆清洗。
- raw 层不保存真实 Cookie、Token 或账号信息。
- 完整 raw SQLite 不提交 Git；本次课程提交包只附带随机 1000 条 raw 样本，源站快照和敏感采集上下文不随包提交。
- 下游分析必须以 clean 34 字段合同为准，不能绕过 clean 层直接从 raw 字段推导图表口径。
