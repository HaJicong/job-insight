# 架构决策记录

## ADR-001 Codex 主导，Claude 可选 Review

- 日期：2026-06-23
- 决策：项目推进由 Codex 主导，Claude 仅作为可选 review。
- 原因：Claude 可能不稳定，不能放在关键路径。

## ADR-002 Windows 开发，CentOS7 运行大数据组件

- 日期：2026-06-23
- 决策：Windows 本机负责开发和文档，CentOS7 VM 负责 Hadoop、HDFS、Flume、Spark、DataX。
- 原因：用户环境中大数据组件部署在 VMware CentOS7。

## ADR-003 先小样例闭环，再大数据链路

- 日期：2026-06-23
- 决策：先用小样例跑通 raw -> clean -> analysis -> MySQL -> API -> frontend，再扩展到 HDFS、Flume、Spark、DataX 完整链路。
- 原因：降低联调风险，优先保证 MVP 可展示。

## ADR-004 大模型岗位为重点，其他技术岗位作为对照组

- 日期：2026-06-23
- 决策：以大模型/AIGC/AI 岗位为重点，同时采集数据开发、数据分析、算法、Python、Java、前端、后端等岗位作为对照。
- 原因：题目更有扩展空间，分析结果更丰富。

## ADR-005 Schema 等待现有代码评估后冻结

- 日期：2026-06-23
- 决策：raw schema、clean schema、cleaning rules 当前只做占位草案，等待用户提供现有爬虫和清洗代码后再冻结。
- 原因：避免在不了解已有代码字段和输出格式前过早约束实现。
- 状态：已被 ADR-011 和 ADR-026 覆盖；当前 raw schema、clean schema 和交付口径均已冻结。

## ADR-006 使用 job-insight 作为唯一项目 Git 根目录

- 日期：2026-06-24
- 决策：真实项目根目录和 Git 仓库固定为 `job-insight` 单一目录。
- 原因：父目录包含实训材料和项目外层文件，不适合作为代码仓库；子对话和新工作树需要从明确的项目仓库派生。

## ADR-007 初始提交作为子工作树派生基线

- 日期：2026-06-24
- 决策：项目骨架和全局支撑文档已完成初始提交，作为后续子工作树派生基线。
- 原因：没有初始提交时 `master` 引用无效，Codex 无法创建新工作树。

## ADR-008 以招聘岗位数据分析为主线，允许功能增强但不偏离主题

- 日期：2026-06-24
- 决策：项目以智联、腾讯等招聘岗位数据集和可扩展爬虫采集数据为基础，围绕 AI/大模型岗位与相关技术岗位的需求趋势、薪资分布、企业招聘偏好、地域差异和技能组合开展分析。可以增加自建爬虫和基于数据库的智能体问答，但这些增强不能改变主线。
- 原因：用户给出的业务场景和功能要求强调 AI 人才市场分析；爬虫和智能体属于合理拓展，但 MVP 需要先保证大数据链路和可视化展示可交付。

## ADR-009 MVP 指标优先覆盖四类核心分析

- 日期：2026-06-24
- 决策：MVP 分析指标优先覆盖薪资分析、企业招聘特征分析、地域分布分析和技能组合挖掘；毕业生友好度和 AI 问答作为增强项。
- 原因：这四类指标直接对应项目功能要求，能同时支撑求职者、企业 HR、教育机构、投资人和行业研究者的业务场景。

## ADR-010 智能体采用数据库驱动的可控问答方案

- 日期：2026-06-24
- 决策：二期智能体采用 `Spring Boot 网关 + Python FastAPI agent-service + MySQL 指标库 + 可选 RAG + LLM 总结` 的方案。第一版使用意图识别和固定 SQL 模板查询真实指标，再由大模型生成中文解释，不直接让大模型自由写 SQL。
- 原因：该方案能突出项目亮点，同时保证回答基于项目数据，降低 SQL 错误、慢查询和大模型编造风险，不影响 MVP 主链路。

## ADR-011 冻结 clean 明细层 34 字段合同

- 日期：2026-06-24
- 决策：根据 cleaner 当前实现冻结 clean 明细层 34 字段、缺失值口径、主键规则、基础枚举和标志位口径。`job_category` 采用 v1 加权分类规则，并保留 LLM/AIGC 强信号优先；后续只允许小幅调整关键词和权重，不改字段名与枚举值。
- 原因：Spark 分析、MySQL 表结构、后端 API 和前端可视化需要统一字段合同；过早改字段会放大联调成本。

## ADR-012 clean_jobs 不包含 finance_stage

- 日期：2026-06-24
- 决策：`finance_stage` 不进入 `clean_jobs` v1 明细表，因为 cleaner 当前 34 字段 clean schema 不输出该字段。若后续需要融资阶段分析，应放入二期公司画像扩展表或独立分析表。
- 原因：数据库明细表必须与 clean schema 对齐，避免下游依赖不存在字段。

## ADR-013 大数据链路先完成 clean 数据入 HDFS

- 日期：2026-06-24
- 决策：大数据/Spark 模块的第一阶段只推进 `clean JSONL/CSV -> CentOS7 VM -> HDFS` 的数据入场与校验，不急于同时实现 Spark 聚合、DataX 同步和后端联调。
- 原因：先稳定 clean 数据在集群中的目录、格式、上传命令和校验方式，可以降低后续 Spark 分析和 DataX 同步的联调风险。

## ADR-014 clean 入 HDFS 阶段优先使用 JSONL

- 日期：2026-06-24
- 决策：大数据/Spark 小样例输入优先使用 `data/clean/clean_jobs_sample_balanced_600.jsonl`。CSV 版本 `data/clean/clean_jobs_sample_balanced_600.csv` 仅作为备用检查格式。
- 原因：JSONL 能保留 `skills` 数组结构，更适合 Spark 后续做技能词频、技能组合和岗位画像分析；CSV 会把 `skills` 压成分号字符串，后续还要重新拆分。

## ADR-015 clean 入 HDFS 正式路径采用 Flume spooldir

- 日期：2026-06-24
- 决策：clean JSONL 入 HDFS 的正式验收路径采用 `VM 本地 clean JSONL -> Flume spooldir source -> HDFS sink -> HDFS`。`hdfs dfs -put` 仅保留为调试、排障和兜底方案，不作为主链路验收方式。
- 原因：Flume 是课程要求中的大数据采集组件，使用 spooldir 能展示从本地文件采集到 HDFS 的链路；同时保持 JSONL 明细行结构，后续 Spark 可以直接读取 Flume 写入的 HDFS 目录。

## ADR-016 指标表并入全局 schema.sql

- 日期：2026-06-26
- 决策：将大数据模块已通过 DataX 写入 MariaDB 的 7 张指标表纳入 `sql/schema.sql`，作为后端和前端 MVP 的正式指标层合同：`analysis_run_summary`、`analysis_job_category_summary`、`analysis_city_salary_summary`、`analysis_education_summary`、`analysis_experience_summary`、`analysis_source_summary`、`analysis_skill_frequency`。
- 原因：这些表已经完成 `clean JSONL -> Flume -> HDFS -> Spark -> DataX -> MariaDB` 最小闭环验证，比早期占位分析表更接近真实可用数据。

## ADR-017 后端正式数据源为 master MariaDB

- 日期：2026-06-26
- 决策：后端正式验收优先读取 master 节点 MariaDB 的 `job_insight` 数据库。Windows MySQL 镜像库只作为本地开发、离线演示或 VM 网络不可用时的备用方案。
- 原因：master MariaDB 是 DataX 当前实际写入位置，能保证后端 API 读取的是 Spark 产出的真实指标；Windows 镜像会增加同步一致性成本。

## ADR-018 允许扩展 Spark 指标层

- 日期：2026-06-26
- 决策：允许大数据模块在 v1 指标层基础上继续扩展 Spark 指标，但新增指标应优先服务前端图表、报告结论和智能体二期问答，新增表或字段需通过总控同步 `sql/schema.sql`、`docs/api/openapi.yaml` 和前端数据契约。
- 原因：当前 7 张表已能支撑 MVP，但城市-岗位类别交叉、LLM 专项薪资、应届友好城市、技能共现等指标能明显增强展示和报告说服力。

## ADR-019 项目升级为产品化平台

- 日期：2026-06-26
- 决策：项目不再只做单页数据分析大屏，而是升级为“AI 岗位智能洞察平台”。MVP 应包含登录鉴权、工作台、数据分析中心、数据链路监控、日志中心、用户管理雏形和智能体问答入口。
- 原因：完整系统形态更接近正式商用软件，也更能体现后端、前端、数据库、大数据链路和智能体能力的综合工程价值。

## ADR-020 系统级表进入全局 schema.sql

- 日期：2026-06-26
- 决策：在 `sql/schema.sql` 中增加用户、角色、登录日志、操作日志、保存视图、数据链路运行日志和智能体会话表，作为产品化系统功能的全局数据合同。
- 原因：前后端需要围绕同一套系统表实现登录、权限、日志展示和智能体历史记录，避免各模块自行设计造成联调冲突。

## ADR-021 系统种子数据由 seed.sql 统一初始化

- 日期：2026-06-26
- 决策：`sql/seed.sql` 负责初始化 `admin`、`analyst` 两个联调账号和 `admin`、`analyst`、`viewer` 三类角色，并建立 `admin -> admin/analyst/viewer`、`analyst -> analyst/viewer` 的角色绑定。账号密码只以 Spring Security BCrypt 哈希形式写入 SQL，不保存明文。
- 原因：后端真实登录、用户管理、日志审计、保存视图和智能体会话需要稳定的系统账号与角色关系；统一在全局 seed 文件中初始化，避免后端、前端和数据库联调时各自造数。

## ADR-022 smoke 数据不进入正式演示数据

- 日期：2026-06-26
- 决策：`codex.smoke.%` 前缀用户及其保存视图、智能体会话、登录日志和操作日志视为测试残留，不进入正式演示数据。总控提供 `sql/cleanup_smoke_data.sql` 作为可重复执行的清理脚本。链路监控页面需要非空数据时，由 `sql/seed.sql` 幂等插入一条 `data_pipeline_run_log` 演示运行记录。
- 原因：smoke 数据会污染用户管理、日志中心和智能体历史；演示所需的链路监控数据应使用明确命名、可解释、可重复生成的示例记录，而不是依赖测试残留。

## ADR-023 前端默认接入真实后端 API

- 日期：2026-06-26
- 决策：前端本地联调默认使用 `VITE_USE_MOCK=false` 和 `VITE_API_BASE_URL=http://localhost:8080`，mock 数据只作为显式开启的备用模式。前端源码不写入 `admin`、`analyst` 的明文测试口令，口令只通过本地或口头方式同步。
- 原因：后端已经完成真实登录、指标查询、链路日志、用户管理和智能体固定意图接口的冒烟验证；前端应优先展示 master MariaDB 的真实指标和系统表数据，避免继续停留在 mock 演示状态。

## ADR-024 V2 增强功能先冻结 SQL 与 OpenAPI 契约

- 日期：2026-06-26
- 决策：V2 增强围绕数据质量中心、岗位明细钻取、多维对比、技能共现和智能体增强问答展开。总控先在 `sql/schema.sql` 中新增 `analysis_data_quality_summary`、`analysis_salary_distribution`、`analysis_city_category_matrix`、`analysis_skill_cooccurrence` 四张指标表，并在 `docs/api/openapi.yaml` 中新增 `/api/data-quality/summary`、`/api/jobs/details`、`/api/jobs/salary-distribution`、`/api/jobs/skill-cooccurrence`、`/api/compare`。
- 原因：新增功能横跨 Spark、DataX、后端、前端和报告；先冻结全局契约可以避免各模块重复造字段、造接口，保证后续实现和联调都围绕同一套数据口径。

## ADR-025 前端允许真实 API 优先并显式回落 mock

- 日期：2026-06-28
- 决策：接受前端“真实 API 优先 + 失败回落 mock”的开发/演示兜底策略，但必须由环境变量显式控制，默认正式验收关闭回落。建议使用 `VITE_USE_MOCK=false`、`VITE_MOCK_FALLBACK=true|false` 两个开关区分“纯 mock”和“真实优先回落”。发生回落时，页面必须显示全局提示，明确标识“当前部分数据为模拟数据”，并保留错误日志；登录、用户管理、保存视图等写操作不允许静默回落。
- 原因：真实 API 仍是项目验收口径，mock 回落只能提升开发和课堂演示容错，不能掩盖后端、MariaDB 或大数据链路故障。显式提示和可关闭开关可以兼顾演示稳定性与数据真实性。

## ADR-026 交付口径统一为 2 万正式链路

- 日期：2026-06-29
- 决策：交付文档、报告和复现命令统一以 2 万混合岗位样本链路为准。旧的 550 小样例 handoff 不再作为当前交付文档保留；如果需要回看小样例调试历史，可从 Git 历史中查询。
- 原因：当前正式链路已经完成 `clean_jobs_count = analysis_run_summary.total_rows = analysis_salary_distribution.sum(job_count) = 20000` 的一致性验证。继续保留旧小样例状态文档会干扰复现、答辩和后续维护。
