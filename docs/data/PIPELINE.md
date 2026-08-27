# 数据链路

## 数据采集说明

本仓库不含爬虫源码和完整 raw 数据。正式分析使用的 2 万条 raw 混合样本来自两个公开招聘站点：

```text
raw total = 20000
zhilian（智联招聘）= 17366   # 薪资/学历/经验/城市/技能主数据源
tencent（腾讯招聘）= 2634    # 大厂岗位、技术栈补充，薪资学历字段为空
```

- 智联：`search/positions` 列表接口优先，详情页 HTML 兜底；`salary_text`、`education_text`、`experience_text`、`city`、`company_name`、`description_text` 覆盖率 100%，`skill_tags` 约 83%。
- 腾讯：公开职位列表和详情 JSON 接口；`salary_text`、`education_text`、`company_size`、`industry_name` 为空，不作为薪资/学历统计分母。
- raw 字段合同见 `docs/data/RAW_SCHEMA.md`；仓库跟踪的脱敏样本为 `data/sample/jobs_sample_balanced_600.jsonl/.csv`（600 条按类别均衡抽样）。

## 完整链路

```text
智联/腾讯岗位数据集 + 已采集 raw SQLite
  -> raw 原始数据
  -> cleaner 清洗标准化
  -> clean 明细数据
  -> Flume spooldir source
  -> HDFS
  -> Spark 批处理分析
  -> DataX 同步分析结果和 clean 明细
  -> master MariaDB 指标库
  -> backend API
  -> frontend ECharts
  -> AI chat 固定意图问答
```

## 本地开发闭环

```text
local raw SQLite
  -> cleaner
  -> data/clean
  -> backend API
  -> frontend ECharts
```

本地闭环用于快速验证字段、接口和图表，不依赖 CentOS7 VM。正式分析口径以 master MariaDB 中由 Spark/DataX 产出的数据为准。

## 大数据运行闭环

```text
data/clean/clean_jobs_mixed_20000.jsonl
  -> VM 本地 staging 目录
  -> Flume spooldir source
  -> HDFS: /job-insight/clean/v1/jobs_jsonl
  -> Spark: /job-insight/analysis/v1 和 /job-insight/analysis_tabular/v1
  -> DataX 同步到 master MariaDB
  -> backend API
  -> frontend ECharts
```

大数据闭环在 CentOS7 VM 中执行 Hadoop、Flume、Spark、DataX 命令。`hdfs dfs -put` 只作为调试、排障或 Flume 不可用时的兜底方案，不作为正式验收主链路。

## 当前正式数据规模

```text
raw total = 20000
zhilian = 17366
tencent = 2634
clean rows = 20000
clean fields = 34
distinct job_id = 20000
salary_avg_non_null = 16726
city_non_null = 19915
education_level_non_null = 16934
is_ai_related = 6698
is_llm_related = 2413
is_fresh_graduate_friendly = 4403
```

## 分析输出分层

- raw 原始层：保留源站字段、结构化岗位记录和必要快照，字段见 `docs/data/RAW_SCHEMA.md`。
- clean 明细层：一行对应一个标准化岗位，保留岗位名称、岗位类别、城市、薪资、经验、学历、公司、行业、技能词、来源和链接；`finance_stage` 不进入 v1 clean 明细层，后续可作为公司画像扩展表。
- analysis 指标层：Spark 产出可直接入库和可视化的聚合结果，例如城市薪资、岗位类别、学历经验分布、技能词频、薪资区间、城市-岗位矩阵和技能共现。
- api 展示层：后端正式读取 master MariaDB `job_insight` 中的指标表，向前端提供稳定 JSON 接口；Windows MySQL 镜像库只作为离线开发备用。
- chat 问答层：第一版使用后端固定意图和 SQL 模板查询 MariaDB 指标，不让大模型自由生成 SQL。

## MariaDB 表

明细和分析表：

```text
clean_jobs
analysis_run_summary
analysis_job_category_summary
analysis_city_salary_summary
analysis_education_summary
analysis_experience_summary
analysis_source_summary
analysis_skill_frequency
analysis_data_quality_summary
analysis_salary_distribution
analysis_city_category_matrix
analysis_skill_cooccurrence
```

系统表：

```text
sys_user
sys_role
sys_user_role
sys_login_log
sys_operation_log
user_saved_view
data_pipeline_run_log
agent_chat_session
agent_chat_message
```

## 可视化验收基准

- 薪资分析：城市、岗位、学历、经验和薪资区间分布。
- 企业招聘特征：公司规模、行业与岗位数量、薪资的关系；融资阶段作为二期公司画像扩展，不在 v1 clean 明细层直接承诺。
- 地域分布分析：重点城市岗位数量、平均薪资和新兴城市机会。
- 技能组合挖掘：高频技能、技能共现和 AI/LLM 岗位技能画像。
- 数据质量：字段覆盖率、重复率、薪资解析成功率、AI/LLM/应届友好记录数。
- 智能问答：基于上述指标回答城市机会、薪资对比、技能需求和岗位明细查询类问题。

## 当前状态

- raw schema 已根据爬虫导出字段冻结。
- clean schema 和清洗规则已冻结为 34 字段 v1 合同。
- `sql/schema.sql` 中的 `clean_jobs` 明细表已对齐 34 字段 clean schema。
- 2 万正式样本已完成 `clean JSONL -> Flume -> HDFS -> Spark -> DataX -> master MariaDB` 验证。
- HDFS clean 明细目录为 `hdfs:///job-insight/clean/v1/jobs_jsonl`，已验证 20000 行。
- Spark 已验证读取 34 字段，`skills` 为 `array<string>`。
- Spark 输出目录为 `hdfs:///job-insight/analysis/v1`、`hdfs:///job-insight/analysis_tabular/v1` 和 `hdfs:///job-insight/clean_tabular/v1`。
- DataX 已同步到 master MariaDB `job_insight`，后端正式读取 master MariaDB。
- 前端页面已覆盖工作台、分析中心、数据质量、岗位明细、对比分析、链路监控、日志、用户管理和智能问答。

## 数据边界说明

- 本仓库不包含爬虫采集源码和完整 raw 数据，只保留 raw 字段合同、脱敏样本和清洗结果说明。
- 仓库跟踪的样例数据为 `data/sample/jobs_sample_balanced_600.jsonl/.csv`；`data/clean/` 下的大型清洗结果与完整 raw SQLite 保留在本地，不进 Git。
- 如需重新采集岗位数据，需要自行接入采集模块；本仓库重点展示清洗、大数据分析、入库、接口和可视化闭环。
- 分析结论以 2 万正式链路口径为准；数据仅用于学习与数据分析展示。
