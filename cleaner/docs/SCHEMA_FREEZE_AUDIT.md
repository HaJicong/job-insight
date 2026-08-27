# Schema Freeze Audit

审计时间：2026-06-24

审计范围：

- 主项目协作规则与数据链路文档。
- `docs/data/RAW_SCHEMA.md`、`docs/data/CLEAN_SCHEMA.md`、`docs/data/CLEANING_RULES.md`。
- `sql/schema.sql`、`docs/api/openapi.yaml`。
- 开发阶段采集模块的结构化岗位记录、SQLite 存储和导出字段。
- `cleaner/` 的读取、pipeline、最终 clean schema exporter、测试和样例输出。
- 混合原始样本 SQLite：`job-insight-local-data/raw/jobs_mixed_sample_20000.sqlite3`。

## 结论

字段层面的 clean schema 已进入冻结状态。当前 `cleaner` 能稳定输出 34 字段 clean 明细层，且在 20000 条混合样本上通过基础数据质量审计。

2026-06-29 总控复核结论：

1. `docs/data/CLEAN_SCHEMA.md` 和 `docs/data/CLEANING_RULES.md` 已同步当前实现的“加权分类 + 强 LLM 词优先”规则。
2. `sql/schema.sql` 的 `clean_jobs` 表已对齐 34 字段 clean 明细合同。
3. `docs/api/openapi.yaml` 已按 Spark/MariaDB 指标表和产品化系统接口补齐字段级契约。

## 项目整体匹配情况

当前主链路为：

```text
crawler -> raw -> cleaner -> clean -> Flume -> HDFS -> Spark -> DataX -> MariaDB -> backend API -> frontend ECharts
```

清洗模块输出适合作为 Spark 明细输入：

- JSON/JSONL：`skills` 为数组。
- CSV：`skills` 用英文分号 `;` 拼接。
- 字段总数：34。
- 一行表示一个标准化岗位。

后端、前端和 Spark 已基于该 clean 合同完成正式联调；当前冻结重点是保持 clean 明细字段、SQL 明细表、Spark 聚合指标、后端 API 和前端图表口径一致。

## Crawler 与 Cleaner 字段对齐

开发阶段采集模块当前导出字段包含：

- `source`
- `source_job_id`
- `job_url`
- `title`
- `company_name`
- `city`
- `district`
- `location_text`
- `company_url`
- `company_size`
- `industry_name`
- `salary_text`
- `experience_text`
- `education_text`
- `responsibility_text`
- `requirement_text`
- `description_text`
- `posted_at_raw`
- `posted_at_date`
- `tags`
- `skill_tags`
- `welfare_tags`
- `is_active`
- `crawled_at`
- `content_hash`

`cleaner/src/jobclean/io.py` 已能只读读取 SQLite，并保留混合样本库中的抽样辅助字段：

- `sample_id`
- `source_dataset`
- `sample_category`
- `is_tech_related_seed`
- `is_ai_related_seed`
- `is_llm_related_seed`
- `is_fresh_graduate_friendly_seed`

结论：crawler 和 cleaner 的核心字段已对齐。

## 20000 条样本审计结果

样本来源：

| source | count |
|---|---:|
| zhilian | 17366 |
| tencent | 2634 |

最终 clean 输出：

- 行数：20000。
- 字段数：34。
- `job_id` 缺失：0。
- `job_id` 重复：0。
- 薪资上下限反转：0。
- 经验上下限反转：0。
- 日期格式异常：0。

主要缺失率：

| field | missing | rate |
|---|---:|---:|
| city | 85 | 0.43% |
| district | 3177 | 15.88% |
| province | 1421 | 7.11% |
| salary_text | 2634 | 13.17% |
| salary_avg | 3274 | 16.37% |
| experience_text | 400 | 2.00% |
| experience_min | 4124 | 20.62% |
| experience_max | 6484 | 32.42% |
| education_text | 2634 | 13.17% |
| education_level | 3066 | 15.33% |
| company_size | 2650 | 13.25% |
| industry | 2643 | 13.21% |
| skills | 11094 | 55.47% |
| responsibility_text | 449 | 2.25% |
| requirement_text | 6818 | 34.09% |

说明：

- 腾讯无薪资、无学历是来源特性，不应补假值。
- `skills` 缺失率较高，当前规则偏保守，适合 v1；后续可以作为增强项扩词典或做同义词归一。
- `requirement_text` 缺失率较高，但 `description_cleaned` 覆盖为 100%，不影响基础展示和二次抽取。

## 分类和标志位分布

`job_category` 分布：

| category | count |
|---|---:|
| product_ops_design | 3648 |
| hardware_chip_embedded | 2970 |
| test_ops_security | 2704 |
| sales_marketing_support | 2478 |
| ai_algorithm | 2233 |
| backend_dev | 1885 |
| llm_aigc | 1090 |
| frontend_dev | 923 |
| data_bigdata | 825 |
| other | 641 |
| mobile_client_dev | 603 |

标志位：

| flag | count |
|---|---:|
| is_tech_related | 14120 |
| is_ai_related | 6698 |
| is_llm_related | 2413 |
| is_fresh_graduate_friendly | 4403 |

AI 识别复核：

- 修复前，标题含裸 `AI` 但未识别为 AI 的记录约 115 条。
- 修复后仅剩 7 条，均为 `Maintenance`、`Raiders`、`Affairs`、`Trainer` 等英文单词中包含 `ai`，不应识别为 AI。

结论：当前 AI/LLM 识别规则可以作为 v1 冻结。

## 全局契约差异

### `docs/data/CLEAN_SCHEMA.md`

已包含 34 字段 clean schema，并已同步当前实现细节：

- `job_category` 当前不是单纯顺序匹配，而是加权打分。
- 标题、结构化标签、技能标签的权重大于 JD 全文。
- 标题或结构化标签命中强 LLM 词时优先归为 `llm_aigc`。
- AI 关键词已包含 `AI`、`AIops`、`AIOT`。
- LLM 关键词已补充模型推理、模型训练、模型部署、模型优化等。
- 英文短词需要边界匹配，避免 Maintenance、Raiders、Affairs 等误报。

### `docs/data/CLEANING_RULES.md`

岗位类别分类章节已同步上述加权分类规则。

### `sql/schema.sql`

`clean_jobs` 表已补齐 34 字段 clean schema。此前缺失字段包括：

- `source_dataset`
- `source_job_id`
- `job_url`
- `district`
- `province`
- `country`
- `salary_text`
- `experience_text`
- `education_text`
- `is_tech_related`
- `posted_date`
- `description_cleaned`
- `responsibility_text`
- `requirement_text`

`finance_stage` 不进入 v1 clean 明细层，后续如需融资阶段分析，应放入企业画像扩展表或独立分析表。

### `docs/api/openapi.yaml`

已扩展为产品化 API 契约，覆盖指标查询、数据质量、岗位明细、对比分析、链路监控、日志、用户管理、保存视图和智能问答。

## 是否可以冻结

建议冻结：

- clean schema 34 个字段名。
- 字段类型与缺失值口径。
- `job_id` 生成规则。
- `job_category` 枚举值。
- `salary_*`、`experience_*`、`education_level` 的标准化规则。
- `is_tech_related`、`is_ai_related`、`is_llm_related`、`is_fresh_graduate_friendly` 的 v1 规则。

建议暂不冻结：

- Spark 聚合指标表结构。
- 后端 API 返回结构。
- 技能词典的完整覆盖范围。
- `job_category` 规则权重的长期版本。当前可标记为 `v1`，后续允许小幅调参，但不改字段名和枚举值。

## 总控同步结果

1. 已同步 `docs/data/CLEAN_SCHEMA.md` 和 `docs/data/CLEANING_RULES.md` 的加权分类规则。
2. 已更新 `sql/schema.sql`，让 `clean_jobs` 对齐 34 字段。
3. Spark 模块已基于 34 字段产出 11 张分析指标表。
4. 后端已根据 Spark/MariaDB 表补齐 `openapi.yaml` response schema 并实现真实 API。
5. 前端图表文案使用标准化口径：薪资为人民币月薪，`13薪/14薪` 不折算进月薪。
