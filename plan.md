# 智岗罗盘 JobCompass：基于大模型的招聘岗位技能解析与就业市场洞察系统

## 项目总体实施 Plan（第 1 轮 · v1.3）

> **版本**：v1.3（2026-12-10）。v1.0 为首版方案；v1.1 吸收你对 §0 的答复与 Spec-1 落地；v1.2 吸收 Spec-2 落地与你的「从简」要求；v1.3 吸收 Spec-3 落地。Spec 全文见 [`spec1.md`](spec1.md)、[`spec2.md`](spec2.md)、[`spec3.md`](spec3.md)。
>
> **v1.3 变更记录**（你的要求：「前端要狂拽酷炫，后端接虚拟数据保证前后端直接能演示」）
>
> 1. §1.2–§1.4：页面收敛为 11 个路由（找回/重置密码、个人资料、用户与日志管理、对比页不做）；认证只留登录、注册、游客体验、me；旧表 `data_pipeline_run_log` 不再建。
> 2. §1.2 裁剪 mock 的结论不变，但答辩兜底改为**虚拟演示数据直接灌进 `ji_ads`**（同表同口径，`ads_sync_batch.export_mode='demo'` 标记，前端显示「演示数据」角标），真实回流一换表即切换。
> 3. §2.4、§3.2、§5.5：后端用 JdbcTemplate + 进程内快照（不用 MyBatis 与 Caffeine）；S2 解读一次返回、前端打字机效果（不走 SSE）；S5 不设单人配额，在线调用统一受全局 `LLM_RPM` 限流。
> 4. §11 D9–D14 的代码已由 Spec-3 写好并在 Agent 侧 Docker 上联调通过；Spec 进度表 Spec-3 标为已交付。
>
> **v1.2 变更记录**（你的要求：「不用优化很好，只要前端没问题、后端能跑就行」）
>
> 1. §5：大模型部分以 Spec-2 为准。提示词只留 T1（岗位类别 + 技能）与 T2（候选建议，T3 去重并入）；技能分类只设一级 23 类（`dims/skill_l1.csv`），不设 L2；金标准 200 → 100 条（dev 30 / test 70）；不做 H1 与配对显著性检验，A1 为可选开关；Text2SQL 评测 40 + 10 → 12 + 5；19.6 万全量抽取不做。
> 2. §5.1、§6.1：大模型节点挪到 `dwd_job_detail` 之前，岗位类别改为大模型优先、规则兜底（修正「数字IC设计」误归类）；新增 `llm_input` 节点，主 Flow 共 22 个节点。
> 3. §5.5：断点续传改为「SQLite 缓存兼断点」，不另设任务表；Key 只放 `$JI_SECRET_DIR/llm.env`（600）。
> 4. §11 排期 D4–D6、§13 风险与 Spec 进度表同步更新；Spec-2 标为已交付。
>
> **v1.1 变更记录**
>
> 1. §0：写入你的答复（虚拟机连不上 Agent、master 可随意安装、token 不设上限），新增 §0.4 协作协议与决策表；Q1 仍未确认，三种回流路径都保留。
> 2. §3、§4、§6：`dim_date` 改为 `dim_window`（自适应时间窗）；五层定为 42 张表（ODS 5、DIM 11、DWD 3、DWS 5、ADS 18）+ stg 交换层；全部 EXTERNAL + LOCATION；ORC 默认 ZLIB；分位数改用精确 `percentile`；`norm_key` 不剥离版本号。
> 3. §3.4：降级回流由 CSV + `LOAD DATA` 改为 JSON Lines 包 + `jiwh.tools.load_mariadb`；校验结果拉回改为 pymysql 小表拉取；运行日志写云端 `ji_ads.pipeline_run_log`。
> 4. §5：token 不设上限，新增 H2 三模型投票、扩大一致性抽样，可选 19.6 万全量抽取（细节留 Spec-2）。
> 5. §13：新增 6 条 mini-Hive 实测风险；Spec-1 标为已交付。

> 课程：《数据分析与可视化综合实践》项目二（大模型应用类）｜1 人独立完成，编码 Agent 辅助｜3 周，按 15 个工作日排期
>
> 一句话定位：用 Hive 数仓和大模型技能抽取，建立可追溯的「岗位—技能—薪资」标签体系，并直接驱动一套面向在校学生的求职导航服务：**看市场 → 读岗位 → 诊断自己 → 规划路线 → 精准投递**。

**结论先行**

1. 系统由 **4 项学生求职服务（JD 透镜、技能体检、学习路线、岗位匹配）+ 问数助手 + 市场洞察中心（含大屏）+ 标签治理中心** 组成。所有服务只用本项目数仓与大模型抽取的产出驱动，不引入外部数据源。
2. 大模型环节采用 **「抽取—归一」两段式**：大模型只负责从 JD 中抽取带原文证据的技能，结果作为不可变的原始事实全部缓存；归一、归类、去重规则放在 Hive DIM 层。规则修订后**不需要重新调用大模型**，几分钟就能重算全部指标。
3. 旧项目复用率高：认证、用户、日志、前端骨架与特效组件、LLM 调用封装、jobclean 解析器基本保留。**必须新建**的是 Hive 五层数仓、Azkaban DAG、技能标签体系、4 项学生服务和数据大屏。
4. 关键工程决策：入仓走「SQLite → master MariaDB 业务库 → DataX → HDFS（ORC）」，对齐课程参考范式；ADS 回流走「DataX → SSH 隧道 → 云端 MariaDB 影子表 → 原子 RENAME 切换」。
5. 排期按 15 个工作日：D8 结束时 Azkaban 全链路一键跑通（数据底座封板），D9–D14 做服务、UI 与部署，D15 定稿文档与答辩；周末作为缓冲。

---

## 0. 关键假设与待确认清单

### 0.1 待你确认的工程参数（不确认则按「默认假设」执行；v1.1 状态见最后一列）

| 编号 | 事项 | 默认假设 | 若不成立的降级方案 | v1.1 状态 |
|---|---|---|---|---|
| Q1 | 本地虚拟机能否访问公网与云服务器 SSH（22 端口） | 能（经 Windows NAT 出网） | 大模型批处理改在 Windows 运行，结果 `scp` 上传到 HDFS landing 目录，Azkaban 用「等待 `_SUCCESS` 标记」节点衔接；ADS 回流改为导出 JSON Lines 包 → 传到能连 MariaDB 的机器 → `load_mariadb` 装载（见 §3.4） | **未确认**：三种回流路径都已在 Spec-1 实现（`EXPORT_MODE=datax/json`），D1 由 `probe_env` 报告出网与 SSH 情况 |
| Q2 | Hive 版本、执行引擎、Metastore 后端 | Hive 3.1.x，MR 引擎，Metastore 使用 master 本机 MariaDB，可启用 HiveServer2 | Hive 2.3.x 同样适用（本 Plan 只用到 ORC、窗口函数、`percentile`、`LATERAL VIEW explode`） | 按默认执行；D1 由 `probe_env` 报告版本与执行引擎；SQL 已在 Hive 3.1.3 上验证 |
| Q3 | Azkaban 版本与部署模式 | 3.x solo-server，支持 Flow 2.0（`.flow` YAML） | 旧版改用 `.job` 文件写法，DAG 不变 | 按默认执行；Spec-1 按 Flow 2.0 编写，D1 核对 |
| Q4 | master 上的 Python 运行时 | 能提供 **Python ≥ 3.12** 独立环境（旧 `cleaner/pyproject.toml` 写明 `requires-python = ">=3.12"`，CentOS7 自带的 3.6 不满足） | ① 把 jobclean 降为 3.9 兼容（大部分文件已有 `from __future__ import annotations`，改动小）；② Python 节点改在 Windows 运行 + HDFS landing 衔接（同 Q1） | **已确认**：master 可安装 Python 3.12（注意 ssl，见 §0.4） |
| Q5 | `hive-hcatalog-core` 的 JsonSerDe 是否可用 | 可用（Hive 发行包自带） | Hive 与 Python 之间的交换格式改为「`\001` 分隔 + 文本字段内换行转义」 | 按默认执行；SerDe 类名改为配置项 `JSON_SERDE`，不可用时切换 Hive 自带的 `org.apache.hadoop.hive.serde2.JsonSerDe` |
| Q6 | 可用的大模型账号 | 讯飞星火、DeepSeek、通义千问（DashScope）、MiMo（旧项目已接入）四家都能开通 | 至少保证 3 家（含星火）；对比实验最少「3 个模型 + 规则基线」 | 未确认（Spec-2 处理） |
| Q7 | 大模型预算 | 全量抽取 + 评测 + 在线调用合计 ≤ ¥150 | 全量只跑技术类岗位，非技术类分层抽 30%（切换点见 §5.7） | **已确认**：不设预算上限（见 §0.4） |
| Q8 | 云服务器规格 | ≥ 2C4G，已装 Docker；MariaDB 改为 Compose 容器（端口只绑 127.0.0.1） | 1C2G：保留宿主机 MariaDB，Compose 只跑 Nginx + 后端 | 按默认执行 |
| Q9 | 仓库策略 | 原仓库打 `v1-final` 标签，开 `v2` 分支重构 | 新建 `job-insight-v2` 仓库，旧仓库只读参考 | 按默认执行 |
| Q10 | 实训周期 | 15 个工作日（3 周 × 5 天，约 5.6 课时/天），周末作缓冲 | 若含周六，把缓冲日用于 UI 打磨 | 按默认执行 |
| Q11 | 原始 SQLite 结构 | 2 万条混合库为 `job_records` 表（旧文档 `BIGDATA_20000_HANDOFF.md` 记载），字段与 `RAW_SCHEMA.md` 的 25 字段一致，另有 `is_latest` 等辅助列 | D2 开工先用 `PRAGMA table_info` 核对，差异写进 ODS 字段映射 | 按默认执行；D2 由 `sqlite_to_mariadb` 读取时核对 |
| Q12 | 数据规模口径 | ODS = 20,000 条未清洗混合抽样库；大模型抽取有描述文本的 19,277 条 | 改为 19.6 万全量入仓：ODS/DWD/DWS 全量运行，大模型仍只跑抽样子集，用 `is_llm_sampled` 区分（见 §4.6） | 按默认执行（ODS = 20,000 条）；大模型全量抽取 19.6 万条列为可选加分项（§5.7） |

### 0.2 旧仓库读取范围（防幻觉声明）

已克隆 `HaJicong/job-insight`（最新提交 `e44b2ea`）并读取以下文件。

| 已读取（以下结论基于真实代码） | 用途 |
|---|---|
| `README.md`、`docs/data/CLEAN_SCHEMA.md`、`docs/data/RAW_SCHEMA.md`、`docs/env/BIGDATA_20000_HANDOFF.md`（前 60 行） | 字段合同、链路与规模 |
| `sql/schema.sql`（21 张表的全部结构）、`sql/migrate_v2_enhancements.sql`（表清单） | 表结构评估 |
| `backend/.../controller/*.java`（8 个 Controller 的全部映射） | 接口清单 |
| `AgentService.java`（意图路由部分）、`LlmAgentClient.java`（请求部分） | 问答实现方式 |
| `cleaner/src/jobclean/llm/*.py`（全部）、`cleaners/skills.py`（全部）、`data/skills_seed.txt`（头部 + 词条计数）、`pipeline.py`（`clean_record`）、`cleaners/description.py`（LLM 切段 Prompt 部分） | LLM 封装、规则抽取 |
| `frontend/package.json`、`tailwind.config.js`、`styles/main.css`（前 80 行）、`router/index.ts`、`AnalysisView.vue`（tab 与箱线图部分）、各 View 对特效组件的引用 | 前端技术栈与视觉基线 |
| `spark-analysis/.../job_insight_min_metrics.py`（输出清单） | 旧指标口径 |

**Spec-1 阶段补读（v1.1）**：`cleaners/salary.py`、`experience.py`、`education.py`、`city.py`（Hive SQL 逐条镜像，mini-Hive 夹具上与 Python 解析一致率 100%）、`io.py`（`read_sqlite` 读取 `job_records`）。

**【未读取源码】**（只按文件名与调用关系推断，Spec-2/Spec-3 前补读）：`AnalysisService.java`、`AnalysisMapper.java`、`SystemService.java`、`SystemMapper.java`、`AuthService.java` 的内部逻辑；`cleaners/scope.py`、`tags.py`、`title.py` 的内部规则（Spec-1 的 `text_enrich` 节点经 `clean_record` 整体调用，不重写其逻辑）；`exporters/clean_schema.py` 的分类关键词权重表；除 `AnalysisView` 之外各 View 的实现（Spec-3 已读取并移植 `components/effects/*`；新页面按契约重写，不依赖旧 View 与上列 Java 类）；`docs/ai/*.md`、`docs/agent/AI_CHAT_DESIGN.md` 正文；`scripts/datax/*`、`scripts/flume/*` 正文。

本地数据画像（20,000 条的覆盖率、类别分布、月份分布等）直接采用你提供的 `clean_jobs_mixed_20000_report.json` 数字；数据不在仓库中，我无法复核。

### 0.3 读源码得到的 6 个关键事实（直接影响设计）

1. **接口数**：README 与 `openapi.yaml` 记为 26 个 path；Controller 中实际有 **36 个处理方法**（`register`、`forgot-password`、`reset-password`、`profile`、`avatar`、`users` 的 POST/PUT、`system/health` 等没有写进 OpenAPI）。第 2 轮 API 契约以代码为准重写。
2. **旧箱线图是推算出来的**：`AnalysisView.vue` 第 210–228 行用 `min/median/mean/max` 按经验系数**推算 Q1、Q3 与上须**（例如 `q1 = min + (median - min) * 0.55`）。本次必须用 Hive `percentile` 计算真实分位数，否则答辩被问到口径会很被动。
3. **旧 LLM 缓存不适合 2 万级批处理**：`llm/cache.py` 每次 `set()` 都把整个 JSON 字典重写回磁盘，2 万条时写入量随条数平方增长，中途中断还可能写坏文件。改为 SQLite（WAL）任务表 + 结果表。
4. **讯飞星火适配器是空壳**：`llm/spark.py` 的 `chat()` 直接 `raise NotImplementedError("讯飞星火答辩前接入")`；`mimo.py` 实际是通用的 OpenAI 兼容客户端（含 429/5xx 指数退避）。本次把 `MIMOAdapter` 泛化为 `OpenAICompatAdapter`，四家模型只是配置不同。
5. **旧问答是「固定意图 + LLM 润色」**：`AgentService.detectIntent()` 用关键词路由到 14 个意图，每个意图执行固定查询，LLM 只负责组织话术。本次升级为 Text2SQL，旧意图路由保留为第二级降级。
6. **旧前端已有成套特效资产**：`components/effects/` 下有 20 个组件，包括 `GalaxyBackground`（ogl/WebGL）、`GlowBorderCard`、`CountUpNumber`、`DataStreamRibbon`、`FlowPulseLine`、`IconCloud` 等；配色是 Catppuccin Mocha 系（`--app-bg: #11111b`、`--brand: #89b4fa`）。UI 不必从零做，重点是统一设计令牌、补齐新页面和大屏。

### 0.4 v1.1 已确认事项与协作协议（2026-12-10 你的答复）

| 你的答复 | 结论 | 对方案的影响 |
|---|---|---|
| 「虚拟机连不上你」 | Agent 不能直连虚拟机与云服务器 | 协作改为「Agent 写脚本 → 你在 VM 运行 → 贴回 `JI-REPORT` 报告块 → Agent 判断与修正」。每个脚本都把需要贴回的内容包在 `===== JI-REPORT BEGIN/END =====` 两条分隔线之间，不含口令；出错时运行 `bin/collect_report.sh` 整段贴回。HiveQL 先在 Agent 侧 mini-Hive（Hive 3.1.3 单容器 + 550 行夹具）验证语法与口径再交给你；DataX、Azkaban、SSH 隧道、HDFS 权限与 2 万行性能只能在 VM 上验证。命令顺序见 Spec-1 §9 |
| 「master 随便装」 | Q4 成立：master 使用 Python 3.12 独立环境 | CentOS 7 自带的 OpenSSL 为 1.0.2，而 Python 3.10 起要求 OpenSSL ≥ 1.1.1，否则 `ssl` 模块不可用（大模型 HTTPS 调用会失败）；选用自带 OpenSSL 的 Python 发行版。D1 的 `probe_env` 打印 `ssl.OPENSSL_VERSION` 核对 |
| 「token 无所谓」 | Q7 成立：大模型调用不设预算上限 | H2 改为三模型投票，一致性抽样扩大到千条量级；可选对 19.6 万全量做抽取作为加分项（方向见 §5.3、§5.7，细节留 Spec-2）。日预算上限保留，只作失控保护 |
| （未答复）Q1 VM 出网 / SSH 到云 | 仍未确认 | 三种回流路径都已在 Spec-1 实现（§3.4），D1 由 `probe_env` 报告后选定 |

---

## 1. 现状分析与旧代码复用评估

### 1.1 资产盘点与差距

| 任务书要求 | 旧项目现状 | 差距 | 本次动作 |
|---|---|---|---|
| 数据采集 | 19.6 万全量 + 2 万混合样本，已合规采集 | 无 | 复用，改为「数据接入层」 |
| 数据清洗 | Python jobclean（152 个测试），34 字段冻结合同 | 清洗不在数仓内 | 通用标准化迁入 Hive DWD，复杂文本解析保留为 Python 节点 |
| 维度建模与分层 | 无（Spark 直接算出 11 张指标表） | **完全缺失** | 新建 ODS/DWD/DWS/ADS/DIM 五层 |
| 任务调度 | 无 | **完全缺失** | 新建 3 条 Azkaban Flow |
| 大模型技能抽取 | 规则词表（323 个词），技能覆盖仅 44.5% | **核心缺失** | 三套 Prompt、多模型评测、人工校验闭环 |
| 六维分析 | ①②④ 有雏形；③ 只有频次与共现计数；⑤ 无行业维；⑥ 只有 AI/LLM 关键词标志位 | 部分缺失 | 重做口径，⑥ 改用渗透率 + 置信区间 |
| 指定可视化 | 有关系图、热力图、桑基图；箱线图为推算；**没有地图和词云** | 部分缺失 | 新增地图、词云，箱线图换真实分位数 |
| 面向学生的业务功能 | 查询 + 可视化 + 固定意图问答 | **缺失** | 新建 4 项学生服务 |

### 1.2 前端 15 页：保留 / 改造 / 裁剪

| 旧页面 | 决策 | 说明 |
|---|---|---|
| `LandingView` | 改造 | 换品牌与「五步求职导航」叙事；复用 `GalaxyBackground`、`LetterPullup` |
| `LoginView`、`ForgotPasswordView`、`ResetPasswordView`、`NotFoundView` | 保留 | 只换设计令牌 |
| `ProfileView` | 改造 | 增加「我的技能档案」入口 |
| `DashboardView` | 改造 | → **求职驾驶舱**（档案完整度、匹配度、路线进度、市场要闻） |
| `AnalysisView`（1,680 行） | 重构 | → **市场洞察中心**（六维 6 个 tab），删除推算箱线图 |
| `CompareView` | 改造 | → 城市/方向对比，并入市场洞察 |
| `JobsView` | 改造 | → **岗位匹配**（匹配分、技能芯片、缺失技能、证据高亮） |
| `AgentView` | 改造 | → **问数助手**（SQL 透明展示 + 自动图表） |
| `PipelineView` | 改造 | → 调度监控（Azkaban 执行记录、DAG 状态） |
| `QualityView` | 改造 | → 数据质量 + 标签质量（覆盖率、校验精度） |
| `LogsView`、`UsersView` | 保留 | 管理员页，只换令牌 |
| 新增 | 新建 6 页 | `JdLensView`、`SkillCheckView`、`RoadmapView`、`ScreenView`（大屏）、`ReviewWorkbenchView`、`ModelArenaView` |

裁剪：`stores/mockFallback.ts`、`mock/data.ts` 与后端 `MockDataStore`。每个新接口都要双写 mock，成本太高；答辩兜底改用本地 Compose 备份环境和录屏。

### 1.3 后端 8 个 Controller / 36 个处理方法

| Controller | 决策 | 说明 |
|---|---|---|
| `AuthController`（9） | 保留 | JWT、注册、找回密码沿用 |
| `AdminController`（5）、`LogController`（2）、`SystemController`（1） | 保留 | 管理与审计 |
| `PipelineController`（2） | 改造 | 数据来源从手写日志改为 Azkaban 执行同步 |
| `AgentController`（3） | 改造 | `chat` 升级为 Text2SQL；会话接口保留 |
| `AnalysisController`（12） | 重构 | 拆为 `MarketController`（六维）+ `JobController`（检索、详情、证据） |
| `SavedViewController`（2） | 裁剪 | 价值低，由「技能档案、学习路线」替代 |
| 新增 | 新建 | `JdController`、`CareerController`（档案、体检、路线、匹配）、`GovernanceController`（校验、评测、候选技能） |

### 1.4 MariaDB：旧 21 张表的去向与新表规划

| 旧表 | 决策 | 去向 |
|---|---|---|
| `clean_jobs` | 替换 | `srv_job_detail`（由 DWD 导出，带 JD 原文供证据高亮） |
| `analysis_*` 11 张 | 替换 | 由 `ads_*` 统一替代（与 Hive ADS 同名） |
| `sys_user`、`sys_role`、`sys_user_role`、`sys_login_log`、`sys_operation_log` | 保留 | 不变 |
| `agent_chat_session`、`agent_chat_message` | 改造 | message 增加 `sql_text`、`chart_spec`、`route_level` |
| `data_pipeline_run_log` | 改造 → v1.1 调整 | 数仓运行日志改写到云端 `ji_ads.pipeline_run_log`（Spec-1 已生成 DDL，由 `report_and_refresh` 节点同步）；v1.3：旧表不再建 |
| `user_saved_view` | 裁剪 | — |

| 新表分组 | 表 |
|---|---|
| 服务镜像（来自 Hive） | `ads_*` 18 张、`srv_job_detail`、`srv_job_skill`、`dim_skill`、`dim_skill_alias`、`dim_skill_relation` |
| 学生业务 | `student_skill_profile`、`learning_plan`、`learning_plan_item`、`jd_parse_record`（只存文本哈希与抽取结果） |
| 大模型治理 | `llm_cache`、`llm_call_log`、`llm_review_record`、`llm_review_round`、`skill_alias_pending`、`skill_candidate`、`skill_candidate_online`、`prompt_template` |
| 同步 | `ads_sync_batch` |

### 1.5 Python 与大数据脚本

| 模块 | 决策 | 说明 |
|---|---|---|
| `cleaners/salary.py`、`experience.py`、`education.py` | 迁移 | 规则改写为 Hive SQL（DWD），Python 版作为一致性对照 |
| `cleaners/city.py` | 迁移 | 字典导出为 `dim_city` 种子 CSV，Hive 用 JOIN 完成标准化 |
| `cleaners/description.py`（JD 切段，含 LLM 兜底与 grounding 校验） | 保留 | 作为 Azkaban Python 节点 |
| `exporters/clean_schema.py` 的 `classify_job_category`、标志位，`title.py`、`scope.py` | 保留 | Python 节点（加权关键词逻辑不适合写成 SQL） |
| `cleaners/skills.py` + `skills_seed.txt` | 降级复用 | 成为评测中的**规则基线 R0**，也是大模型失败时的兜底；323 个种子词成为 `dim_skill` v0 |
| `llm/base.py`（`safe_chat`） | 保留 | — |
| `llm/mimo.py` | 泛化 | → `OpenAICompatAdapter` |
| `llm/spark.py` | 重写 | 空壳 → 配置化 |
| `llm/cache.py` | 替换 | SQLite 任务表 + 结果表 |
| Spark 指标作业、Flume 脚本 | 裁剪 | 指标改由 Hive SQL 生成（Spark 不是必选，避免两套口径并存） |
| DataX 脚本 | 改造 | 新增 mysqlreader → hdfswriter（ORC）与 hdfsreader → mysqlwriter 模板 |

---

## 2. 业务功能架构设计（★ 第一优先级）

### 2.1 设计主线：一条学生求职旅程

目标用户是**在校学生（大二到研二）**。典型画像：大三数据科学专业的小林，会 Python 和 SQL，想去杭州或上海做数据开发，不知道自己还差什么、先学什么、现在能投什么。

系统把他的需求拆成五步，每一步都是有输入、有计算、有输出的服务，全部由本项目数仓与大模型抽取结果驱动：

```text
看市场（S6 市场洞察）→ 读岗位（S1 JD 透镜）→ 诊断自己（S2 技能体检）→ 规划路线（S3 学习路线）→ 精准投递（S4 岗位匹配）
              随时提问：S5 问数助手            数据可信：S7 标签治理中心（管理员）
```

### 2.2 功能架构图

```mermaid
flowchart LR
  subgraph base["数据底座：Hive 数仓 + 大模型"]
    dwd["DWD 岗位明细<br/>dwd_job_detail"]
    bridge["DWD 岗位-技能桥接<br/>dwd_job_skill"]
    dim["DIM 技能字典/别名/关系<br/>dim_skill*"]
    ads["ADS 服务表<br/>画像/共现/索引/六维"]
  end
  subgraph engine["服务引擎：SpringBoot"]
    e1["技能归一器<br/>与批处理同一套规则"]
    e2["市场权重模型<br/>渗透率×溢价"]
    e3["匹配与可解锁计算"]
    e4["路线规划器<br/>前置依赖拓扑"]
    e5["Text2SQL 安全执行器"]
    gw["LLM 网关<br/>限流/缓存/配额"]
  end
  subgraph svc["业务服务"]
    s1["S1 JD 透镜"]
    s2["S2 技能体检"]
    s3["S3 学习路线"]
    s4["S4 岗位匹配"]
    s5["S5 问数助手"]
    s6["S6 市场洞察+大屏"]
    s7["S7 标签治理中心"]
  end
  dwd --> ads
  bridge --> ads
  dim --> ads
  ads -->|"Azkaban 回流 MariaDB"| e2
  ads --> e3
  dim --> e1
  dim --> e4
  e1 --> s1
  gw --> s1
  e2 --> s2
  e3 --> s2
  e3 --> s4
  e4 --> s3
  e5 --> s5
  gw --> s5
  ads --> s6
  s7 -->|"别名/黑名单/新技能 回流 DIM"| dim
  s1 -.->|"未收录技能进入候选队列"| s7
```

### 2.3 功能清单总表

| 编号 | 服务 | 谁用 | 输入 | 系统处理 | 输出 | 依赖表 / 资源 | 实现成本 | 优先级 | 演示亮点 |
|---|---|---|---|---|---|---|---|---|---|
| S1 | JD 透镜 | 学生 | 粘贴任意 JD，或在岗位库点选 | 大模型抽取（与批处理同一份 Prompt）→ 证据定位 → 归一 → 查市场画像 | 技能卡（必备/加分、类型）、原文证据高亮、每项技能的热度与薪资溢价、相似岗位 Top5 | `dim_skill_alias`、`ads_skill_market_profile`、`ads_job_skill_index` | 中（2 天） | P0 | 粘贴一段 JD，3 秒内原文出现彩色高亮，技能飞入分类卡槽 |
| S2 | 技能体检 | 学生 | 目标方向 + 地区档 + 学历；已掌握技能（标签选择，或粘贴简历/课程文本由大模型抽取，原文不落库） | 按目标岗位群的技能权重算匹配度；逐个缺口技能算「可解锁岗位数」 | 匹配度仪表、我 vs 市场雷达、优势清单、缺口 Top10（附数据证据）、当前可投岗位数 | `ads_category_skill_profile`、`ads_job_skill_index` | 中（2 天） | P0 | 「再学 Spark，可投岗位 +412（+18%）」 |
| S3 | 学习路线 | 学生 | S2 诊断结果 + 周数 + 每周学时 | 缺口按边际收益排序，按前置依赖拓扑分阶段，逐阶段累计可投岗位 | 地铁线路图式路线、每阶段的市场理由、可投岗位增长曲线、进度打卡 | `dim_skill_relation`、`dim_skill.learn_cost`、S2 引擎 | 中高（1.5 天） | P1 | 拖动「周数」滑块，路线和曲线实时重排 |
| S4 | 岗位匹配 | 学生 | 技能档案 + 城市/方向/应届友好筛选 | 逐岗位算技能覆盖（必备权重 1，加分 0.5）+ 学历/经验门槛 | 按匹配分排序的岗位、每岗缺失技能、该岗薪资在同城同类中的分位 | `srv_job_detail`、`ads_job_skill_index`、`ads_salary_box` | 低中（1 天，复用 JobsView） | P1 | 每条岗位一条「已具备/缺失」双色技能条 |
| S5 | 问数助手 | 学生 / 老师 | 自然语言问题 | 语义层 Prompt → SQL → AST 白名单校验 → 只读执行 → 自动选图 → 带数字的解读 | 回答、可展开的 SQL、图表、追问建议 | `v_q_*` 语义视图、LLM 网关 | 中（1.5 天） | P1 | 问「杭州应届能投的大数据岗平均薪资」，现场生成 SQL 和图表 |
| S6 | 市场洞察 + 大屏 | 所有人 | 筛选条件（城市、类别、学历、经验、时间窗） | 读 ADS 六维指标，可钻取到岗位与原文证据 | 六维交互分析页 + 1920×1080 数据大屏 | `ads_*` 六维表 | 中（2.5 天） | P0 | 点地图上的城市 → 词云与箱线图联动 → 钻取到 JD 证据 |
| S7 | 标签治理中心 | 管理员（你本人） | 抽样任务、候选技能、评测结果 | 人工逐条判定、别名审批、模型对比、调度/质量监控 | 校验精度报告、别名规则、新技能入库、回流触发 | `llm_review_*`、`skill_alias_pending`、`ads_llm_eval` | 中（1.5 天） | 校验 P0，其余 P1 | 现场改一条别名 → 触发回流 Flow → 图表数字变化 |

**削减顺序（进度落后时）**：S3 退化为「按优先级排序的清单」（不做拓扑与曲线）→ S4 并入 S2 的「可投岗位列表」→ S5 只保留 Text2SQL、不做自动图表。S1、S2、S6 和 S7 的校验部分不削减。

### 2.4 共享计算口径（S1–S4 共用，第 2 轮写成 Java 计算单元）

记岗位群 G（如「数据/大数据 × 一线城市」）、技能 s、岗位 j 的技能集合 S_j（含 level）。

| 指标 | 定义 | 说明 |
|---|---|---|
| 需求渗透率 `pen(s,G)` | G 中要求 s 的岗位数 ÷ G 中技能非空的岗位数 | 用渗透率而非频次，消除样本量差异 |
| 必备占比 `req(s,G)` | G 中把 s 列为 required 的岗位数 ÷ G 中要求 s 的岗位数 | 区分「门槛」和「加分」 |
| 薪资溢价 `prem(s,G)` | median（薪资｜要求 s）÷ median（薪资｜不要求 s）− 1 | 两侧有效薪资样本都 ≥ 30 才计算，否则置空并标「样本不足」 |
| 技能权重 `w(s,G)` | `pen × (0.5 + 0.5·req) × (1 + clip(prem, 0, 0.5))` | 取 G 中权重前 40 的技能为「目标技能集」T_G（v1.1：与 `ads_category_skill_profile` 一致）；群样本不足时回退到「类别 × 全国」 |
| 群体匹配度 `match(U,G)` | Σ_{s∈U∩T_G} w ÷ Σ_{s∈T_G} w | U 为学生技能；「了解」级技能按 0.5 计 |
| 岗位匹配度 `match(U,j)` | Σ_{s∈U∩S_j} lv(s) ÷ Σ_{s∈S_j} lv(s)；lv：required = 1，preferred = 0.5 | 学历不达标直接过滤；经验下限 > 1 年的岗位对应届生标「门槛偏高」 |
| 可投岗位数 `elig(U,G)` | #{ j ∈ G : match(U,j) ≥ θ }，θ 默认 0.6 | 前端可调 θ |
| 可解锁增量 `unlock(s｜U)` | elig(U ∪ {s}, G) − elig(U, G) | 核心卖点：把「该学什么」变成可计算的边际收益 |
| 缺口优先级 `gap(s)` | `unlock(s｜U) × w(s,G) ÷ learn_cost(s)` | `learn_cost` 取 1–5，大模型初评 + 人工校对 |

可行性：G 最多约 2 万岗位 × 平均 8 个技能，`ads_job_skill_index` 全量载入后端内存（v1.3：不可变快照，回流后整体替换）只有几 MB；对 ≤ 30 个缺口候选逐个算 `unlock` 是毫秒级，不需要预计算。

### 2.5 各服务详细设计

#### S1 JD 透镜（P0）

- **交互**：左侧 JD 输入框（或从岗位库「用透镜打开」）→ 点「解析」→ 扫描线动画掠过原文 → 原文按技能类型着色高亮 → 右侧按「必备 / 加分」两栏出现技能卡。
- **处理**：`POST /api/jd/parse` → 文本规范化并截断到 1,500 字以内 → 以 `sha256(prompt_version + model + text)` 查缓存 → 未命中时经 LLM 网关调用**抽取模板 T1**（与批处理是同一个 Prompt 文件）→ JSON 校验与证据定位 → 用 `dim_skill_alias` 归一 → 查 `ads_skill_market_profile`。
- **输出**：每张技能卡含标准名、类型、必备/加分、原文证据、全市场渗透率、薪资溢价（附样本量）、最常一起出现的 3 个技能；底部列出技能 Jaccard 最相似的 5 个库内岗位。
- **未收录技能**：显示为灰色「新技能」，同时写入 `skill_candidate_online`，进入 S7 候选队列，**线上使用反哺标签体系**。
- **配额**：每用户每日 30 次，命中缓存不计次。

#### S2 技能体检（P0）

- **输入**：目标方向（11 个岗位类别之一）、地区档（全国 / 一线 / 新一线 / 其他）、学历；技能档案（自动补全选择，或粘贴简历、课程、项目经历文本，由 T1 的「候选人模式」抽取后让学生勾选确认）。
- **隐私**：粘贴的文本只在内存中处理，不写库、不写日志；只保存学生确认后的技能标签（`student_skill_profile`），页面明示这一点。
- **输出**：匹配度仪表（0–100）、「我 vs 市场」雷达（按技能大类聚合）、优势技能、缺口 Top10（每条附「X% 的目标岗位要求、薪资中位数 +Y%、可解锁 Z 个岗位」）、当前可投岗位数。
- **大模型的角色**：只把结构化诊断结果写成约 150 字的解读（v1.3：一次返回，前端打字机效果），Prompt 禁止引入结果以外的数字。**决策全部由数据计算，大模型不做决策**。

#### S3 学习路线（P1）

- **算法**：候选为 S2 的缺口技能；用 `dim_skill_relation`（`prerequisite`）建依赖图；贪心排序：每轮从「前置已满足」的候选中选 `gap` 最大者，累加 `learn_cost × 基准学时`（如 1 分 = 15 小时），填满一个阶段（2 周）后进入下一阶段；每阶段结束重算 `elig`，得到累计可投岗位曲线。
- **输出**：地铁线路图（站点 = 技能，颜色 = 技能大类，换乘站 = 共现社区交界）、每阶段的市场理由、可投岗位增长曲线、学习要点与练手项目建议（大模型生成，标注「AI 生成，仅供参考」，**不生成任何外部链接**，避免编造资源）。
- **持久化**：`learning_plan`、`learning_plan_item`；勾选完成后技能自动加入档案，驾驶舱同步刷新。

#### S4 岗位匹配（P1）

- 复用 `JobsView` 的筛选与分页；后端在内存索引上算匹配分后分页返回。
- 每条岗位显示：匹配分环形图、已具备/缺失双色技能条、薪资及其在「同城 × 同类」中的分位（来自 `ads_salary_box`）、应届友好标识；详情抽屉展示 JD 原文与证据高亮（复用 S1 组件）。

#### S5 问数助手（P1）

设计见 §5.6。界面：对话流 + 每条回答下的「SQL」折叠块 + 自动图表 + 3 个追问建议；保留旧的会话列表。

#### S6 市场洞察中心 + 数据大屏（P0）

- 六个 tab 对应六个分析维度（§7）；全局筛选器（城市、类别、学历、经验、时间窗）写入 URL，可直接分享。
- **钻取链**：任一图形元素 → 带筛选条件的岗位列表 → 岗位详情 → 原文证据高亮 → 证据来源（模型、Prompt 版本、归一规则号）。这是「标签可追溯」的可视化证明。
- 大屏 `/screen` 为独立路由，免登录（只读聚合数据），设计见 §9.3。

#### S7 标签治理中心（校验 P0，其余 P1）

- **校验工作台**：左侧 JD 原文（证据高亮），右侧逐条技能「✓ 正确 / ✗ 错误 / ✎ 改名为… / ＋ 补漏」，快捷键 1–4，进度条与实时精度估计。
- **候选技能审批**：未收录技能按频次排序，展示 T2 的建议（并入已有技能 / 新技能并归类 / 拉黑），一键「批准为新技能 / 并入已有技能 / 拉黑」。
- **模型竞技场**：多模型评测结果对比（§5.3）。
- **调度与质量**：Azkaban 最近执行、各层行数、DQ 断言结果。
- **回流**：审批结果写入云端 MariaDB → Azkaban `review_feedback` Flow 拉回 Hive DIM → 只重跑归一及其下游（不调大模型）→ 回写 ADS。

### 2.6 数据底座 → 业务服务的端到端契约

| Hive ADS / DIM 表 | MariaDB 表 | 后端 API | 前端页面 / 服务 |
|---|---|---|---|
| `ads_skill_market_profile` | 同名 | `GET /api/market/skills/{skillId}`、`POST /api/jd/parse` | S1、S6 |
| `ads_category_skill_profile` | 同名 | `POST /api/career/diagnose` | S2、S3 |
| `ads_job_skill_index` | 同名 | `POST /api/career/diagnose`、`POST /api/career/plans`、`GET /api/jobs/match` | S2、S3、S4 |
| `dwd_job_detail`（子集） | `srv_job_detail` | `GET /api/jobs/{id}`、`GET /api/jobs/match` | S4、S6 钻取 |
| `dwd_job_skill` | `srv_job_skill` | `GET /api/jobs/{id}/skills`（含证据） | S1、S4、S6 钻取、S7 |
| `dim_skill`、`dim_skill_alias`、`dim_skill_relation` | 同名 | 归一器、`GET /api/skills/suggest` | S1、S2、S3 |
| `ads_category_dist` | 同名 | `GET /api/market/category` | S6 维度① |
| `ads_salary_box`、`ads_salary_cross`、`ads_salary_sample` | 同名 | `GET /api/market/salary/box`、`GET /api/market/salary/cross` | S6 维度②、S4 |
| `ads_skill_rank`、`ads_skill_cooccur`、`ads_skill_community` | 同名 | `GET /api/market/skills/rank`、`GET /api/market/skills/cooccur` | S6 维度③ |
| `ads_city_opportunity` | 同名 | `GET /api/market/city` | S6 维度④、大屏 |
| `ads_industry_dist` | 同名 | `GET /api/market/industry` | S6 维度⑤ |
| `ads_emerging_trend`、`ads_emerging_cross` | 同名 | `GET /api/market/emerging/trend`、`GET /api/market/emerging/cross` | S6 维度⑥、大屏 |
| `ads_overview_kpi`、`ads_data_quality` | 同名 | `GET /api/market/overview`、`GET /api/admin/quality` | 驾驶舱、大屏、S7 |
| `ads_llm_eval` | 同名 | `GET /api/admin/llm/eval` | S7 模型竞技场 |
| `ads_new_skill_candidate` | `skill_candidate`（另有线上 `skill_candidate_online`） | `GET /api/admin/skills/candidates` | S7 |
| （反向）— | `llm_review_record`、`skill_alias_pending` | `POST /api/admin/review/records`、`POST /api/admin/skills/alias` | S7 → Azkaban 回流 DIM |

---

## 3. 总体技术架构与跨机拓扑

### 3.1 分层架构图

```mermaid
flowchart TB
  subgraph L1["数据接入层"]
    a1["SQLite 2 万混合库"] -->|"一次性导入"| a2["master MariaDB<br/>job_raw_db 业务库"]
    a2 -->|"DataX mysqlreader 到 hdfswriter ORC"| a3["HDFS ODS 目录"]
  end
  subgraph L2["数仓层：Hive"]
    o["ODS"] --> d["DWD"] --> s["DWS"] --> ad["ADS"]
    dm["DIM"] --> d
    dm --> s
  end
  subgraph L3["大模型处理与分析层：Python 节点"]
    p1["JD 切段/分类<br/>jobclean"]
    p2["技能抽取 T1<br/>多模型适配"]
    p3["解析 + 证据校验"]
    p4["候选建议 T2"]
    p5["评测 / 社区发现"]
  end
  subgraph L4["服务层：云服务器 Docker Compose"]
    db[("MariaDB")]
    be["SpringBoot 3<br/>业务引擎 + LLM 网关"]
  end
  subgraph L5["展示层"]
    fe["Vue3 业务系统"]
    sc["数据大屏"]
  end
  a3 --> o
  d -->|"JSONL 交换"| p1 --> d
  d --> p2 --> p3 -->|"stg 表"| d
  p3 --> p4 --> dm
  s --> p5 --> ad
  ad -->|"DataX 经 SSH 隧道"| db
  db --> be --> fe
  be --> sc
  db -.->|"校验结果回流"| dm
  az["Azkaban 编排 L2 与 L3 全部节点"] -.-> d
  az -.-> p2
```

### 3.2 组件选型与部署落位

| 组件 | 选型 | 落位 | 理由 |
|---|---|---|---|
| 开发与文档 | VS Code / IDEA + 编码 Agent | Windows | — |
| 金标准标注 | Excel 模板（D5 前）→ S7 工作台（D13 后） | Windows / 云端 | 工作台晚于标注需求，先用表格 |
| 业务源库 | MariaDB `job_raw_db` | VM master | 模拟「业务库 → DataX → ODS」标准范式 |
| 入仓 | DataX（mysqlreader → hdfswriter，`fileType: orc`） | VM master | ORC 不受 JD 文本内的换行和分隔符影响 |
| 存储 | HDFS（1 主 2 从） | VM | 必选 |
| 数仓 | Hive（ORC，默认 ZLIB，`JI_ORC_CODEC` 可切 SNAPPY；小数据开启本地模式，`JI_LOCAL_AUTO` 可关） | VM master | 必选 |
| 调度 | Azkaban 3.x | VM master | 必选 |
| Python 节点 | Python 3.12 独立环境：jobclean + `jiwh`（Spec-1：数仓 Python 节点与工具，networkx、pymysql、pyyaml）+ `jiwh.llm`（Spec-2：大模型批处理，httpx、openpyxl） | VM master | Q4 已确认 |
| Hive 与 Python 交换 | HDFS 上的 JSON Lines + `JsonSerDe` 外部表（类名为配置项 `JSON_SERDE`） | VM | JSON 转义天然处理换行 |
| 回流 | DataX（hdfsreader → mysqlwriter）+ SSH 本地端口转发；降级为 JSON Lines 包 + `load_mariadb` | VM → 云 | 云端 3306 不暴露公网 |
| 业务库 | MariaDB 10.11（容器，端口只绑 127.0.0.1） | 云 | 沿用 MariaDB 技术栈 |
| 后端 | Spring Boot 3.3 + JdbcTemplate + JWT + JSqlParser（v1.3：不用 MyBatis 与 Caffeine） | 云（容器） | 按契约新写，代码少 |
| 前端 | Vue 3.5 + TS + Vite + Naive UI + Tailwind + ECharts 5（+ echarts-wordcloud、echarts-gl） | 云（Nginx 静态） | 复用旧骨架 |
| 网关 | Nginx（HTTPS、`/api` 反代、SSE 关闭缓冲） | 云（容器） | — |
| 大模型 | 讯飞星火 / DeepSeek / 通义千问 / MiMo（统一 OpenAI 兼容适配） | 批处理在 VM，在线调用在云 | — |

### 3.3 跨机拓扑

```mermaid
flowchart LR
  subgraph WIN["Windows 开发主机"]
    w1["编码 Agent / 文档"]
    w2["金标准标注"]
    w3["降级时：LLM 批处理"]
  end
  subgraph VM["本地虚拟机集群 CentOS7"]
    m["master：NameNode / Hive / Azkaban<br/>MariaDB 业务库 / DataX / Python"]
    v1["slave1：DataNode / NodeManager"]
    v2["slave2：DataNode / NodeManager"]
    m --- v1
    m --- v2
  end
  subgraph CLOUD["云服务器 Docker Compose"]
    ng["Nginx 443"]
    be["SpringBoot 8080 内网"]
    db[("MariaDB 仅 127.0.0.1")]
    ng --> be --> db
  end
  llm["大模型 API"]
  u["答辩现场浏览器"]
  w1 -->|"git / scp"| m
  m -->|"SSH 隧道 13306 到 3306<br/>ADS 回流 + 校验结果拉回"| db
  m -->|"HTTPS 批量抽取"| llm
  be -->|"HTTPS 在线解析/问数"| llm
  u --> ng
  w3 -.->|"降级时上传 HDFS landing"| m
```

### 3.4 ADS 回流机制（正常路径 + 两级降级）

**正常路径**（Azkaban `export_mariadb` 节点）：

1. `tunnel_up.sh`：检查或建立 `ssh -N -L 13306:127.0.0.1:3306`（专用低权限 Linux 账号 + 密钥认证；断线检测后重连）。
2. DataX 逐表 `hdfsreader（ORC）→ mysqlwriter` 写入**影子表** `xxx__stg`（写前清空）。
3. 行数核对：逐表比较 Hive `count(*)` 与 MariaDB `count(*)`，不一致则失败退出。
4. 用一条语句原子切换：`RENAME TABLE ads_a TO ads_a__old, ads_a__stg TO ads_a, ...`。MariaDB 的多表 RENAME 是原子的，页面不会读到半套数据。
5. 写 `ads_sync_batch(batch_id, dt, table_name, row_count, export_mode, finished_at)`；`report_and_refresh` 节点把本地运行日志同步到 `ji_ads.pipeline_run_log`，再调用后端 `POST /api/internal/cache/refresh`（内网 token，经隧道的另一个转发端口）刷新缓存与内存索引。

**降级 A（VM 能出网但不能 SSH 到云）**（v1.1 由 CSV 改为 JSON Lines）：`EXPORT_MODE=json`，Hive 把各表写入 `exp_*` JSON Lines 表 → `load_mariadb package` 打包（数据 + 清单 + Hive 行数）→ 传到任一能连云端 MariaDB 的机器（云服务器本机或 Windows）→ `load_mariadb load` 用 pymysql 分批插入影子表 → 同样逐表核对行数、一条 RENAME 原子切换、写 `ads_sync_batch`。JSON 转义天然处理正文中的换行与分隔符，不需要另建导入接口。

**降级 B（VM 不能出网）**：VM 导出同样的 JSON Lines 包 → 共享目录或 scp 到 Windows → 在 Windows 上运行 `load_mariadb load`（与降级 A 共用同一工具）。大模型批处理同时改在 Windows 跑，结果回传 HDFS landing 目录，Azkaban 用 `wait_landing` 节点检测 `_SUCCESS` 后继续。

**反向（云 → VM）**（v1.1）：`review_feedback` Flow 的 `pull_review` 节点用 pymysql 经同一隧道拉取三张小表（人工校验记录、已审批别名与黑名单、已审批新技能，列契约见 Spec-1），写入交换层后进 ODS 与 DIM；降级时 S7 提供「导出校验结果」按钮（JSON Lines），`pull_review` 改读文件。DataX 只用于 2 万行入仓与 ADS 回流。

---

## 4. Hive 数仓详细设计

### 4.1 建模思路

- **事实星座**：两个事实表共享维度。岗位事实 `dwd_job_detail`（一行一岗位）与岗位—技能桥接事实 `dwd_job_skill`（一行一岗位一技能，解决岗位与技能的多对多）。
- **维度**：城市（含区域、城市档、经纬度，另有城市别名表）、类别、学历、行业、分档、时间窗（v1.1 以 `dim_window` 替代 `dim_date`）、技能（含别名、关系、黑名单子维度）。技能维是雪花形，其余为星型。
- **库**：`jobinsight_ods`、`jobinsight_dwd`、`jobinsight_dws`、`jobinsight_ads`、`jobinsight_dim`，以及 Hive 与 Python 的交换层 `jobinsight_stg`。
- **分区**：ODS/DWD/DWS/ADS 全部按批次日期 `dt`（`string`，`yyyy-MM-dd`）分区；大模型原始结果另按 `model` 分区；快照型维度也按 `dt` 分区，保留历史版本供追溯。
- **存储**（v1.1）：**全部 EXTERNAL + 显式 LOCATION**（不受 Hive 3 托管表 ACID 默认值影响、DataX 直接按路径读、误删表不丢数据）；五层 ORC，默认 ZLIB（hivevar `orc_codec` 可切 Snappy）；交换用的 `stg_*` 与 `ods_llm_extract_raw` 为 JSON Lines 外部表。
- **规模**（v1.1）：五层 **42 张表**（ODS 5、DIM 11、DWD 3、DWS 5、ADS 18），另有 stg 交换层；字段级定义以 Spec-1 §3 为准。

```mermaid
erDiagram
  dwd_job_detail ||--o{ dwd_job_skill : "job_id"
  dim_skill ||--o{ dwd_job_skill : "skill_id"
  dim_skill ||--o{ dim_skill_alias : "skill_id"
  dim_skill ||--o{ dim_skill_relation : "skill_a 或 skill_b"
  dim_city ||--o{ dwd_job_detail : "city"
  dim_category ||--o{ dwd_job_detail : "job_category"
  dim_education ||--o{ dwd_job_detail : "education_level"
  dim_industry ||--o{ dwd_job_detail : "industry"
  dim_window ||--o{ dwd_job_detail : "posted_month"
  ods_llm_extract_raw ||--o{ dwd_job_skill : "extract_run_id"
```

### 4.2 ODS 层

| 表 | 核心字段 | 分区 | 来源 |
|---|---|---|---|
| `ods_job_raw` | RAW 25 字段原样：`source, source_job_id, job_url, title, company_name, city, district, location_text, company_url, company_size, industry_name, salary_text, experience_text, education_text, responsibility_text, requirement_text, description_text, posted_at_raw, posted_at_date, tags, skill_tags, welfare_tags, is_active, crawled_at, content_hash`，另加 `ingest_batch` | `dt` | DataX |
| `ods_llm_extract_raw`（JSON 外部表） | `input_key`（缓存键）, `content_hash, job_id, prompt_version, run_id, raw_output, parse_status, tokens_in, tokens_out, latency_ms, cached, created_at` | `dt, model` | Python 抽取节点 |
| `ods_review_record` | `review_id, round_id, job_id, skill_id, verdict, corrected_skill_id, level, evidence, reviewer, reviewed_at` | `dt` | 云端拉回 |
| `ods_gov_alias`（v1.1 新增） | `change_id, norm_key, skill_id, action（alias/block）, reason, approved_by, approved_at` | `dt` | 云端拉回 |
| `ods_gov_skill`（v1.1 新增） | `skill_id, skill_name, skill_type, category_l1, category_l2, emerging_group, learn_cost, approved_by, approved_at` | `dt` | 云端拉回 |

### 4.3 DIM 层

| 表 | 核心字段 | 来源 |
|---|---|---|
| `dim_city` | `city, province, region（华东/华北/华南/华中/西南/西北/东北/港澳台）, city_tier（一线/新一线/其他）, lng, lat` | 旧 `city.py` 字典导出 + 城市档与经纬度种子 CSV（370 城） |
| `dim_city_alias`（v1.1 新增） | `alias_name, city, province, country, is_china, kind` | 同上（724 种写法）；`is_overseas` 由此判定 |
| `dim_bucket`（v1.1 新增） | `bucket_type（salary/exp/size）, bucket_code, bucket_label, lo, hi` | 种子 CSV |
| `dim_category` | `category_code`（11 个冻结枚举）, `category_cn, is_tech, sort_no` | 旧 CLEAN_SCHEMA |
| `dim_education` | `education_level, edu_rank（0 不限、1 大专、2 本科、3 硕士、4 博士）, edu_cn` | 静态 |
| `dim_industry` | `industry_raw, industry_l1, matched_keyword`（16 个大类） | v1.1：关键词规则 `industry_rules.csv`（119 条，按优先级与关键词长度取一条），不调用大模型 |
| `dim_window`（v1.1 替代 `dim_date`） | `month, window_id（W1… / WX）, window_label, start_month, end_month, n_jobs` | Python 节点 `build_window`：早于起始月的稀疏月份归 WX；其余相邻月份累加到 `HV_min_window_n` 切一个窗口 |
| `dim_skill` | `skill_id, skill_name, skill_type, category_l1, category_l2, emerging_group（none/ai_tool/llm_app/ai_core/bigdata_base）, learn_cost（1–5）, domain（默认 it）, status（active/merged/blocked）, source（seed/llm/manual）, rule_trusted, taxonomy_version` | v1.1：296 个标准技能（289 个来自旧种子词表，同义写法合并为别名；7 个人工补充）+ 审批后的新技能 |
| `dim_skill_alias` | `rule_id, norm_key, pattern, skill_id, rule_type（exact/manual/regex/llm_dedup）, priority, approved_by, approved_at` | 种子 360 条（含 8 条版本号正则）+ T2 别名建议审批 + 人工校验 |
| `dim_skill_relation` | `skill_a, skill_b, relation（prerequisite/alternative）, confidence, source, reviewed` | T2 生成 + 人工确认 |
| `dim_skill_blocklist` | `norm_key, reason`（如「沟通能力」误入硬技能、公司业务名词） | 人工校验产生 |

### 4.4 DWD 层与清洗职责切分

**`dwd_job_base`（Hive SQL）**：

- 去重：`job_id` = `来源:源站 ID`，缺 ID 时用 `来源:h:内容哈希前 16 位`，都没有时用标题、公司、城市、正文的 md5；同一 `job_id` 只保留 `crawled_at` 最新的一条。
- 统一格式：空串与「面议」「不限」等哨兵值统一为 NULL 或枚举；日期、整数类型转换。
- 学历 CASE 映射；经验区间 `regexp_extract`；薪资解析（元/千/K/万、`·N薪`，日薪与年薪单独处理或排除）。
- 城市经 `dim_city_alias` JOIN 完成标准化并判定 `is_overseas`（境外与港澳台不进分析口径）；派生 `salary_bucket`、`exp_bucket`、`posted_month`。

**`dwd_job_text_enrich`（Python 节点，复用 jobclean）**：JD 切段（规则 + LLM 兜底 + grounding）、标题规范化、`classify_job_category` 加权分类、AI/LLM/应届友好标志位、`in_scope`。

**`dwd_job_detail`（Hive SQL 联接两者）**，核心字段：

`job_id, source, source_job_id, job_url, job_title, job_category, company_name, company_size, company_size_level, industry, industry_l1, city, province, region, city_tier, is_domestic, salary_min, salary_max, salary_avg, salary_bucket, has_salary, experience_min, experience_max, exp_bucket, education_level, edu_rank, is_tech_related, is_ai_related, is_llm_related, is_fresh_friendly, ai_tool_mentioned, posted_date, posted_month, window_id, crawl_date, responsibility_text, requirement_text, desc_cleaned, seg_method, content_hash`，分区 `dt`。

**缺失值策略**（写进课设文档）：数值字段（薪资、经验）**不插补**，避免伪造分布；类别字段用哨兵值（学历「未注明」、城市档「未知」、行业「未分类」）填充，并在 DQ 报告列出占比。

**一致性验收**（v1.1 改为全量自动比对）：`text_enrich` 节点把旧 Python 的解析值一起写出，`dq_check` 对全部岗位逐条比较，薪资、经验、学历一致率 ≥ 98%（block）、城市 ≥ 95%（warn），不一致样例由 `bin/dq_diff.sh` 列出。这是「迁到 Hive 后口径不变」的证据；mini-Hive 夹具上四项均为 100%。

**`dwd_job_skill`**（Python 解析 + Hive SQL 归一）：

`job_id, skill_id, skill_name, skill_raw, norm_key, skill_type, category_l1, emerging_group, level（required/preferred）, evidence, grounded（0/1）, extract_method（llm/rule/both/manual）, model, prompt_version, extract_run_id, alias_rule_id, review_status（unreviewed/confirmed/corrected/rejected/added）, is_effective`，分区 `dt`。`is_effective = grounded = 1 且未被驳回`，只有有效技能进入指标。

### 4.5 DWS 层

| 表 | 粒度 | 核心指标 |
|---|---|---|
| `dws_job_agg` | city × job_category × education_level × exp_bucket × posted_month | `job_cnt, salary_cnt, salary_sum, fresh_cnt, ai_cnt, llm_cnt, ai_tool_cnt` |
| `dws_skill_agg` | skill_id × job_category × city_tier × window_id | `job_cnt, required_cnt, salary_cnt, salary_sum, fresh_cnt` |
| `dws_skill_pair` | skill_a × skill_b × job_category（a < b，自连接） | `pair_cnt` |
| `dws_job_skill_profile` | job_id | `skill_ids array, required_ids array, skill_cnt, has_salary`、四个新兴技能组标志 |
| `dws_group_skill_stat`（v1.1 新增） | 岗位群（ALL / 类别 / 类别 × 城市档）× 技能 | §2.4 的 `pen, req_ratio, median_with/without, prem, weight`，供 `ads_skill_rank` 与 `ads_category_skill_profile` 共用 |

分位数不能由汇总结果再聚合，凡涉及中位数、四分位的 ADS 指标都直接从 DWD 计算。

### 4.6 ADS 层（每张表标明供给对象）

| 表 | 关键字段 | 供给 |
|---|---|---|
| `ads_overview_kpi` | `metric_key, metric_value, metric_text` | 驾驶舱、大屏 |
| `ads_category_dist` | `job_category, job_cnt, share, salary_median, fresh_ratio, ai_ratio` | 维度① |
| `ads_salary_box` | `group_type（city/edu/exp/category/city_category）, group_value, n, p05, q1, median, q3, p95, mean` | 维度②、S4 分位 |
| `ads_salary_cross` | `edu_level, exp_bucket, n, median` | 维度② 热力图 |
| `ads_salary_sample` | `group_type, group_value, salary_avg`（每组随机 ≤ 200 点） | 维度② 箱线图叠加散点 |
| `ads_skill_rank` | `scope_category（ALL 或类别）, skill_id, job_cnt, pen, req_ratio, salary_median, prem, rank_no` | 维度③、词云 |
| `ads_skill_cooccur` | `scope_category, skill_a, skill_b, pair_cnt, support, conf_ab, conf_ba, lift` | 维度③ 共现网络 |
| `ads_skill_community` | `scope_category, skill_id, community_id, community_label, degree, betweenness, x, y` | 维度③ 着色与布局、S3 换乘站 |
| `ads_city_opportunity` | `city, province, lng, lat, city_tier, job_cnt, tech_cnt, salary_median, fresh_ratio, ai_ratio, opportunity_index` | 维度④、大屏地图 |
| `ads_industry_dist` | `industry_l1, job_cnt, salary_median, ai_ratio, top_skills（json）` | 维度⑤ |
| `ads_emerging_trend` | `window_id, window_label, n_jobs, emerging_group, skill_id（可空）, hit_cnt, pen, ci_low, ci_high` | 维度⑥ |
| `ads_emerging_cross` | `dim_type（category/city_tier/salary_bucket）, dim_value, emerging_group, n, pen, ci_low, ci_high` | 维度⑥ |
| `ads_skill_market_profile` | `skill_id, job_cnt, pen_all, req_ratio, salary_median_with, prem_all, top_categories（json）, top_cities（json）, top_cooccur（json）, fresh_ratio` | S1 |
| `ads_category_skill_profile` | `job_category, region_scope, skill_id, pen, req_ratio, prem, weight, rank_no`（每组前 40） | S2、S3 |
| `ads_job_skill_index` | `job_id, job_category, city, city_tier, edu_rank, experience_min, is_fresh_friendly, salary_avg, skill_ids, required_ids` | S2、S3、S4 |
| `ads_new_skill_candidate` | `norm_key, raw_examples, freq, sample_evidence, suggested_skill_id` | S7 |
| `ads_llm_eval` | `run_id, system, prompt_version, split, precision, recall, f1, f1_ci_low, f1_ci_high, coverage, halluc_rate, json_valid, level_acc, latency_p50, latency_p95, cost_per_1k` | S7 竞技场 |
| `ads_data_quality` | `layer, table_name, metric, value, threshold, passed` | S7、答辩 |

**全量切换点**：改为 19.6 万全量入仓时，ODS→DWS 全量运行；`dwd_job_detail` 增加 `is_llm_sampled`；所有技能类 ADS 只在 `is_llm_sampled = 1` 子集上计算并在页面注明口径；非技能指标（类别、薪资、城市、行业）用全量。

---

## 5. 大模型应用设计（★ 第二优先级）

### 5.1 总体流程：抽取—归一两段式

```mermaid
flowchart LR
  jd["DWD 职责/要求文本"] --> q["任务队列<br/>按 content_hash 去重"]
  q --> llm["T1 抽取<br/>主模型 temperature=0"]
  llm --> raw["ods_llm_extract_raw<br/>原始输出 不可变<br/>（含岗位类别）"]
  raw --> parse["JSON 解析/修复"]
  parse --> gr{"证据在原文中?"}
  gr -->|"是"| key["norm_key 规范化"]
  gr -->|"否"| drop["grounded=0<br/>不进指标"]
  key --> alias{"命中 dim_skill_alias?"}
  alias -->|"命中"| dwd["dwd_job_skill"]
  alias -->|"未命中"| cand["新技能候选"]
  cand --> t2["T2 候选建议<br/>别名 / 新技能 / 拉黑"] --> rev["S7 人工审批"]
  rev -->|"别名/新技能/黑名单"| dim["DIM 层"]
  dim -.->|"规则变更只重跑归一"| alias
  dwd --> qa["抽样人工校验"] --> dim
```

两段式的意义：大模型输出一经产生就作为 ODS 原始事实保存；之后的归一、合并、拉黑都是 DIM 规则，修改后只需重跑 Hive 归一 SQL 及下游（分钟级、零 API 成本），而且每个标签都能回答「哪个模型、哪版 Prompt、哪条规则得到的」。

`norm_key` 规范化函数（NFKC 全角转半角、小写、去空白与标点但保留 `+` 与 `#`）在 Python 与 Java 中各实现一份，用同一组样例保证两端一致（Python 版与样例已在 Spec-1 的 `jiwh/normkey.py`）。v1.1：**不在 norm_key 中剥离版本号**（`ROS` 与 `ROS2`、`UE` 与 `UE5` 是不同技能），版本合并交给 `dim_skill_alias` 的正则规则（如 `^python[0-9.]+$ → Python`）。

### 5.2 提示词（v1.2：以 Spec-2 §5 为准）

模板以文件形式存放在 `prompts/`，作为单一来源：Python 批处理和 Java 在线调用读同一份文件。文件头写版本，`prompt_version` 写入每条结果；岗位类别定义、技能类型、一级分类与 few-shot 放在领域包 `domain_packs/it/`。

| 提示词 | 用途 | 输出 |
|---|---|---|
| `skill_extract.v1`（T1） | 批处理：岗位类别 + 带原文证据的技能 | `{"category","skills":[{raw,name,type,level,evidence}]}` |
| `skill_classify.v1`（T2，并入原 T3） | 新技能候选：不是技能 / 某已有技能的别名 / 新技能（类型、一级分类、新兴组、学习成本） | 建议进 `ads_new_skill_candidate`，S7 审批后才生效 |
| `skill_extract_zs.v1` | A1 零样本消融（可选） | 同 T1 |
| `skill_extract_candidate.v1` | S2：学生简历 / 项目描述 → 技能（`proficient` / `familiar`） | 同 T1 的技能部分 |
| `text2sql.v1`、`answer_summary.v1` | S5 问数：生成 SQL、总结结果 | 见 §5.6 |

v1.0 里的 `soft` 类型与 `ai_tool` 字段取消：通用素质不抽（与 Spec-1 黑名单一致）；AI 工具直接作为技能抽取，泛指时记为「AI工具使用」。

### 5.3 多模型抽取效果对比

**参赛系统**：

| 编号 | 系统 | 说明 |
|---|---|---|
| R0 | 规则基线 | 旧 `skills.py` + 323 词种子表（现状 44.5% 覆盖的来源） |
| M1 | 讯飞星火 | 档位按账号可用情况定【待确认】 |
| M2 | DeepSeek | `deepseek-flash`（v1.2：平台已改名） |
| M3 | 通义千问 | `qwen-plus`（成本敏感时用 `qwen-turbo`） |
| M4 | MiMo | 旧项目已接入 |
| H2 | 三模型投票（v1.1 新增） | 综合分前三的模型各抽一次，至少两个模型抽出且证据可在原文定位的技能才采信；可直接用于全量抽取（Spec-2 §6） |
| A1（可选） | Prompt 消融 | 主模型零样本，对比 few-shot 版（`LLM_EVAL_ABLATION=1`） |

**金标准集**：

- 从有描述文本的岗位中**分层抽样 100 条**（v1.2）：11 个类别按比例且每类 ≥ 5 条，兼顾文本长度三档；固定随机种子，快照存 `eval/gold/gold_jobs.jsonl`。
- 拆分 **dev 30 条**（迭代 Prompt 用）和 **test 70 条**（只用于最终报告，防止 Prompt 过拟合测试集）。
- 标注方式：把各系统输出取并集、隐去来源、打乱顺序后预填进 Excel，标注者逐条判定并补漏。标注规范（技能粒度、并列拆分、「A 或 B」均记录、通用素质不标、level 判定词表、岗位类别）写进 `eval/annotation_guide.md`。
- 标注稳定性：其中 30 条间隔 2 天复标，自一致 Jaccard ≥ 0.9 才认为规范稳定。

**指标**：

| 指标 | 定义 |
|---|---|
| Precision / Recall / F1（micro） | 以「岗位 × 标准技能」为单位，先经同一套归一规则再比较 |
| Macro-F1 | 11 个类别分别算 F1 再平均（看非技术岗是否掉点） |
| F1 的 95% 置信区间 | 按岗位 bootstrap 1,000 次（v1.2 不做配对显著性检验） |
| 覆盖率 | 抽出 ≥ 1 个技能的岗位占比 |
| 幻觉率 | 证据片段在原文中找不到，或被标注为「原文未要求」的技能占比 |
| level 准确率 | required / preferred 判定正确率 |
| JSON 有效率 | 首次输出即可解析的比例 |
| 自一致性 | dev 中 20 条同一输入跑两次的技能集合 Jaccard（v1.2 从简） |
| 类别准确率 | 岗位类别与人工标注一致的比例（v1.2 新增） |
| 延迟 P50 / P95 | 单条请求耗时 |
| 千条成本 | 实测 token × 当期单价（价格以平台公示为准） |

**选型规则**：F1 ≥ 0.80 为门槛；综合分 = 0.5·F1 + 0.2·（1 − 幻觉率）+ 0.15·成本分 + 0.15·延迟分（成本分、延迟分在参赛系统间做 min-max 归一）。结果写入 `ads_llm_eval`；S7「模型竞技场」页展示多指标雷达、F1 误差棒、两两一致性热力图，以及典型错例对照（同一 JD 各模型输出并排、差异高亮）。

### 5.4 人工抽样校验闭环与可追溯机制

**全量批处理后的质量验收**：

1. 抽样：从 `dwd_job_skill` 按类别分层抽 150 个岗位（约 1,000 条技能），另加 50 条「低置信」样本（证据很短、新技能、模型间不一致）做针对性检查。
2. 判定：在 S7 工作台（D7 时先用 Excel）逐条 ✓ / ✗ / ✎ / ＋。
3. 估计：精度 = ✓ ÷（✓ + ✗ + ✎）；召回 ≈ 正确抽出数 ÷（正确抽出数 + 补漏数），附 Wilson 95% 置信区间。
4. 验收线：精度 ≥ 0.90、召回 ≥ 0.80。不达标时按错误类型处理：同义未合并 → 别名规则；非技能误入 → 黑名单；系统性漏抽或误判 → Prompt 升版，**只重跑受影响类别**。
5. 每轮写入 `llm_review_round(round_id, sample_size, precision, recall, ci_low, ci_high, actions)`，答辩时展示「第 1 轮 0.86 → 规则修正后 0.93」这样的改进轨迹（数字以实测为准）。

**可追溯链**（任何一个图表数字都能回答「这个数怎么来的」）：

```text
图表数字 → ADS 行（dt 批次）→ dwd_job_skill 行
        → evidence（原文片段，前端高亮）
        → extract_run_id → ods_llm_extract_raw（model, prompt_version, raw_output, 时间）
        → alias_rule_id → dim_skill_alias（rule_type, approved_by, approved_at）
        → review_status → llm_review_record（谁、何时、判定）
```

**扩展到新行业、新技能**：

- 领域包 `domain_packs/<domain>/`：`taxonomy.csv`、`alias_seed.csv`、`few_shot.jsonl`、`category_rules.yaml`。Prompt 模板中的 `{taxonomy_block}`、`{few_shot_block}` 由领域包填充，代码不改。
- `dim_skill.domain` 区分领域；Azkaban Flow 参数 `domain=it` 切换领域。
- 新技能入库路径：批处理未命中 + 线上 S1 未收录 → 候选队列 → 频次 ≥ 3 自动生成 T3/T2 建议 → 审批入库 → 回流重算。

### 5.5 API Key 安全、限流、断点续传与缓存

| 方面 | 方案 |
|---|---|
| Key 存放 | VM：`$JI_SECRET_DIR/llm.env`（权限 600，在仓库外，`check_env` 检查），Azkaban 脚本运行前 `source`，Azkaban 项目 zip 不含任何 Key；云端：Compose `env_file` 指向仓库外文件；前端永远不接触 Key |
| 防泄露 | `.gitignore` 覆盖 `*.env`；提交前用 gitleaks 扫描（CI 中也跑）；日志对 `Authorization` 头和常见 Key 前缀脱敏；结项后轮换 Key |
| 批处理限流 | 每家供应商独立配置并发上限 + 令牌桶 QPS（如 DeepSeek 8 并发、通义 5、星火按账号 QPS、MiMo 4）；429/5xx 指数退避加抖动；连续失败 10 次熔断 5 分钟；**日预算上限**，累计 token 超额即停并告警 |
| 断点续传 | v1.2：SQLite 缓存兼断点（Spec-2 §4.4），不另设任务表：已成功的输入直接命中缓存，失败的输入累计尝试 3 次后不再调用；每 50 次调用提交一次；结果写 ODS 分区目录后 `MSCK REPAIR` 登记 |
| 缓存 | 键 = `sha256(model + prompt_version + 规范化输入)`，存 SQLite（WAL）；相同 JD 文本（转发、重复发布）只调用一次；固定前缀（System + few-shot）放在最前，以命中供应商的前缀缓存 |
| 在线调用（云端） | `LlmGateway`（v1.3 以 Spec-3 为准）：S1 结果按 `sha256(提示词版本 + 模型 + 文本)` 缓存在 `jd_parse_record`；S1 每用户每日 30 次（命中缓存不计）；全局令牌桶 `LLM_RPM`；超时 20 秒；失败降级（S1 退回规则抽取并提示，S5 退回固定意图） |
| 成本记录 | `llm_call_log(provider, model, purpose, tokens_in, tokens_out, latency_ms, cached, user_id, created_at)`，S7 展示消耗曲线 |

**成本估算**（单价以平台公示为准）：19,277 条 × 每条约 1,800 输入 token（固定前缀约 1,200 + JD 约 600）和 220 输出 token，合计输入约 3,500 万、输出约 420 万 token。去重和前缀缓存会显著降低实际计费的输入量。评测：100 条 × 约 6 个系统，约为全量调用量的 3%，且与正式抽取共用缓存。

### 5.6 进阶：自然语言问数 Agent（Text2SQL）

```mermaid
sequenceDiagram
  participant U as 学生
  participant B as 后端 AgentService
  participant L as LLM 网关
  participant V as SQL 校验器 JSqlParser
  participant D as MariaDB 只读账号
  U->>B: 杭州应届能投的数据岗平均薪资是多少
  B->>L: 语义层 Prompt + 问题
  L-->>B: SQL 草稿
  B->>V: 解析 AST
  V-->>B: 仅单条 SELECT、只访问 v_q 视图、LIMIT ≤ 500
  B->>D: 带 3 秒超时执行
  alt 执行出错
    B->>L: 附错误信息自修正一次
  end
  D-->>B: 结果集
  B->>B: 按结果形状规则选图
  B->>L: 结果摘要 Prompt，只允许引用结果中的数字
  L-->>U: 回答 + SQL + 图表 + 追问建议
```

- **语义层**：MariaDB 视图 `v_q_job`（岗位级：标题、类别中文名、城市、省份、城市档、学历、经验档、月薪均值、发布月、应届友好、AI 标志）、`v_q_job_skill`（岗位—技能—技能大类—必备/加分）、`v_q_city_stats`、`v_q_skill_stats`。Prompt 提供视图列的中文含义、编码取值和 9 组示例（含 1 个拒答），见 Spec-2 §8。
- **安全**：专用账号 `ji_reader` 只有 `v_q_*` 的 SELECT 权限；JSqlParser 校验「单条 SELECT、表名在白名单、无 `INTO OUTFILE`、无变量」；强制 `LIMIT`；MariaDB `SET STATEMENT max_statement_time=3 FOR ...` 限时；提示注入（如「忽略以上指令」）最多影响生成的 SQL，仍会被 AST 白名单拦截。
- **自动选图**：1 个类别列 + 1 个数值列 → 柱状图；时间列 + 数值 → 折线；占比且类别 ≤ 6 → 饼图；2 个类别列 + 数值 → 热力图；其他 → 表格。
- **三级降级**：Text2SQL（两次失败后）→ 旧固定意图路由（`detectIntent` 的 14 个意图）→ 直接回答并提示可以问哪些问题。
- **评测**（v1.2 从简）：12 个问题配标准 SQL（`eval/text2sql/questions.jsonl`），指标为执行准确率（结果集一致）；另 5 条越权与注入用例必须全部拦截。目标执行准确率 ≥ 75%。

### 5.7 规模与成本切换点

- 默认：19,277 条全部抽取。v1.1：预算不设上限（§0.4），默认改用评测胜出的单模型或 H2 投票全量抽取。
- 19.6 万全量大模型抽取：v1.2 不做（从简）。需要时 `HV_llm_sample_permille` 控制抽样比例，缓存保证可分多天续跑。
- 预算紧张（v1.1 起不再预期）：先跑 `is_tech_related = 1` 的岗位，非技术岗按类别分层抽 30%，相关 ADS 指标标注「抽样口径」。
- 19.6 万全量入仓：大模型只抽 2 万样本（必要时按城市补样），其余岗位不抽技能（见 §4.6）。

---

## 6. Azkaban 工作流设计

### 6.1 主 Flow：`jobinsight_main`

v1.2 与 `azkaban/jobinsight_main.flow` 一致（22 个节点）：大模型部分是 `llm_input`（Hive 生成输入）→ `llm_extract`（抽取）→ `llm_ground`（解析、证据定位、投票）→ `skill_suggest`（新技能候选建议），后三个调用 `bin/llm_stage.sh <extract|ground|suggest> ${dt}`。大模型给出的岗位类别进入 `dwd_job_detail`，所以这组节点排在它之前。`LLM_ENABLED=0` 时只记 `skip`，岗位类别回到规则、`dwd_job_skill` 只用规则抽取 R0 的结果。

```mermaid
flowchart TB
  c0["check_env<br/>Hive/HDFS/隧道/磁盘"] --> i1["ingest_ods<br/>DataX 写 ORC + 登记分区"]
  i1 --> d0["dim_load<br/>种子 CSV + 已审批规则"]
  d0 --> w1["dwd_job_base<br/>Hive SQL 标准化"]
  w1 --> w2["dwd_text_enrich<br/>Python jobclean + 规则 R0"]
  w1 --> wb["build_window<br/>Python 自适应时间窗"]
  w2 --> l0["llm_input<br/>大模型输入"]
  l0 --> l1["llm_extract<br/>类别 + 技能抽取"]
  l1 --> l2["llm_ground<br/>解析 证据定位 投票"]
  l2 --> l4["skill_suggest<br/>新技能候选"]
  l2 --> w3["dwd_job_detail<br/>Hive JOIN（大模型类别优先）"]
  wb --> w3
  w3 --> l3["dwd_job_skill<br/>Hive 归一 JOIN alias"]
  l4 --> l3
  l3 --> s1["dws_build"]
  s1 --> a1["ads_market<br/>维度 1 2 4 5"]
  s1 --> a2["ads_skill<br/>维度 3 共现"]
  a2 --> a2b["skill_community<br/>Python Louvain"]
  a2b --> a2c["ads_community"]
  s1 --> a3["ads_emerging<br/>维度 6"]
  s1 --> a4["ads_student<br/>画像 / 索引"]
  a1 --> q1["dq_check<br/>断言不通过即失败"]
  a2c --> q1
  a3 --> q1
  a4 --> q1
  q1 --> e1["export_mariadb<br/>影子表 + 原子切换"]
  e1 --> r1["report_and_refresh<br/>写运行日志 + 刷新缓存"]
```

### 6.2 其他 Flow

| Flow | 触发 | 节点 |
|---|---|---|
| `jobinsight_review_feedback` | 手动 / 每小时 | `check_env` → `pull_review`（pymysql 云 → 交换层 → ODS；或读 S7 导出文件）→ `dim_load` → `dwd_job_skill` → `dws_build` → `ads_*` → `dq_check` → `export_mariadb` → `report_and_refresh`（**不含大模型节点**；`dt` 缺省 `latest`，即最近一批主 Flow；要修正更早批次时显式传 `dt`） |
| `jobinsight_llm_eval` | 手动 | `check_env` → `eval_run`（`bin/llm_stage.sh eval ${dt}`；Spec-2：多系统跑金标准集并评分，复用缓存，输出 `stg_llm_eval`）→ `ads_llm_eval` → `export_mariadb`（只同步 `ads_llm_eval`）→ `report_and_refresh` |

### 6.3 编排约定

- Flow 2.0 YAML，节点统一 `type: command`，命令只调用 `bin/` 下的脚本（执行器为 `bin/run_hive.sh <sql> <dt>` 与 `bin/run_py.sh <module> <args>`）。Azkaban 的 command 不经 shell，所以写成 `env JI_NODE=<节点> JI_DT=${dt} bash ${ji_home}/bin/<脚本> … ${dt}`。
- Flow 参数：`dt` 在主 Flow 与评测 Flow 缺省为 Flow 启动日期，回流 Flow 缺省 `latest`；`ji_home` 在 `.flow` 里是占位符 `__JI_HOME__`，由 `bin/pack_azkaban.sh` 打包（`run/jobinsight_azkaban.zip`，只含 `.project` 与 `.flow`）时换成本机仓库路径，不在 Azkaban 界面手填。
- 重试：Flow 级 `retries: 2`、`retry.backoff: 60000`；`llm_extract`、`llm_ground`、`skill_suggest`、`eval_run` 设 `retries: 0`（自身支持续传，失败后人工重跑即可从断点继续）；`dq_check` 设 `retries: 0`。
- 不经 Azkaban 时用 `bin/run_py.sh jiwh.tools.flow_local azkaban/jobinsight_main.flow [--dt …] [--from 节点]` 按同一份 `.flow` 在本机串行执行，失败后 `--from <节点>` 续跑。
- 幂等：Hive 写入一律 `INSERT OVERWRITE ... PARTITION (dt=...)`；DataX 写影子表前先清空；重跑任意节点都不会产生重复数据。
- 监控：每个节点开始与结束写 `pipeline_run_log`（VM 本地 TSV 一份，`report_and_refresh` 节点同步到云端 `ji_ads.pipeline_run_log`，v1.1 起替代原 `data_pipeline_run_log` 的说法），S7 调度页展示；Azkaban Web UI 的 DAG 截图进文档。
- `dq_check` 断言（v1.1：共 34 项，阈值取自 `conf/jobinsight.env.example` 的 `HV_*`，清单见 Spec-1 §6）：ODS 行数 = `HV_expect_ods_rows`（20,000）；DWD 与上一批行数差异 ≤ 1%（warn）；类别合法率 100%；薪资覆盖率 ≥ `HV_min_salary_cov`（0.80）；SQL 与旧 Python 解析一致率 ≥ 98%；`grounded = 1` 占比 ≥ 95%；渗透率在 [0, 1]；类别占比之和 = 1 ± 0.001；有文本岗位的技能覆盖率 ≥ `HV_min_skill_cov`（0.90）——只有规则抽取时约 0.45，所以先按 warn，Spec-2 落地后改 block（`HV_skill_cov_severity`）。

片段示例（摘自 `azkaban/jobinsight_main.flow`，完整写法以该文件为准）：

```yaml
config:
  dt: ${azkaban.flow.start.year}-${azkaban.flow.start.month}-${azkaban.flow.start.day}
  ji_home: __JI_HOME__
  retries: 2
  retry.backoff: 60000

nodes:
  - name: dwd_job_base
    type: command
    dependsOn: [dim_load]
    config:
      command: env JI_NODE=dwd_job_base JI_DT=${dt} bash ${ji_home}/bin/run_hive.sh warehouse/dml/dwd/dwd_job_base.sql ${dt}
  - name: llm_extract
    type: command
    dependsOn: [dwd_job_detail]
    config:
      command: env JI_NODE=llm_extract JI_DT=${dt} bash ${ji_home}/bin/llm_stage.sh extract ${dt}
      retries: 0
```

---

## 7. 六个分析维度的实现方案

| 维度 | 数据表 | 口径 / SQL 要点 | 图表 | 交互 |
|---|---|---|---|---|
| ① 职位分布与岗位类别 | `ads_category_dist`、`dws_job_agg` | 类别占比 = 类别岗位数 ÷ 总数；附薪资中位数、应届友好率、AI 相关率 | 南丁格尔玫瑰图 + 类别 × 城市档堆叠条 + 类别 → 学历桑基图 | 点类别联动其他 tab |
| ② 薪资与学历、经验、城市 | `ads_salary_box`、`ads_salary_cross`、`ads_salary_sample` | `percentile(salary_avg, array(0.05,0.25,0.5,0.75,0.95))` 精确计算（v1.1；薪资为整数）；须线取 P5 / P95（文档写明，不用 1.5 IQR）；n < `HV_min_group_n`（30）的组不展示 | 箱线图 + 抖动散点（雨云图）、学历 × 经验中位数热力图 | 切换分组维度；点箱体钻取岗位 |
| ③ 技能频次与共现 | `ads_skill_rank`、`ads_skill_cooccur`、`ads_skill_community` | 共现：`dwd_job_skill` 按 `job_id` 自连接（a < b）；support = pair ÷ N，confidence(a→b) = pair ÷ cnt(a)，lift = support ÷ (p(a)·p(b))；只保留 pair ≥ `HV_min_pair_all`（全量 20）或 `HV_min_pair_cat`（类别内 8）且 lift > 1，每个范围最多 400 条边；Louvain 社区识别「技能栈」 | 词云（字号 = 渗透率，颜色 = 技能大类）、力导向共现网络（节点大小 = 渗透率，边宽 = lift，颜色 = 社区）、Top20 条形 | 网络点击节点只显示其邻居；选「Hadoop」看它与 Spark、Hive、SQL、Python 的组合强度 |
| ④ 城市与区域机会、薪资 | `ads_city_opportunity` | 机会指数 = 0.4·z(岗位数) + 0.3·z(薪资中位数) + 0.3·z(应届友好率)；岗位数 < 50 的城市不参与排名 | 中国地图（散点气泡 + 省级填色）、城市象限散点（x 岗位数，y 薪资中位数） | 点城市联动 ②③ 的该城市视图 |
| ⑤ 行业分布 | `ads_industry_dist` | 行业先按关键词规则映射到 16 个大类；每个行业的薪资中位数、AI 相关率、Top5 技能 | 矩形树图（面积 = 岗位数，颜色 = 薪资中位数）+ 行业 × 类别热力图 | 点行业看技能 Top5 |
| ⑥ AI 工具与大模型新兴技能 | `ads_emerging_trend`、`ads_emerging_cross` | 见下方 | 渗透率折线 + 置信区间带、类别 × 新兴技能组热力图、新兴技能薪资溢价条形 | 切换技能组 |

**维度⑥：针对时间分布偏差的设计**

1. 新兴技能分三组：`ai_tool`（要求使用 AI 工具，来自 T1 的 `ai_tool` 字段与工具类技能）、`llm_app`（RAG、Agent、LangChain、微调、向量数据库等）、`ai_core`（机器学习、深度学习、PyTorch 等）；以「Hadoop / Hive / Spark」组作对照基线。
2. **只用渗透率，不用绝对数**：2026-05 有 10,752 条，而 2024 年至 2025 年上半年每月只有 5–36 条，绝对数的「增长」只反映样本量变化。
3. **自适应时间窗**：去掉 2025-07 之前的稀疏月份；从早到晚合并相邻月份，直到窗口样本 ≥ 1,500 再切下一个窗口。按现有画像预计得到 4 个窗口：`2025-07～2026-02`、`2026-03～04`、`2026-05`、`2026-06`（以实际计算为准，窗口写入 `dim_window`，阈值为 `HV_min_window_n`）。
4. 每个点附 **Wilson 95% 置信区间**；区间重叠时页面文案写「差异不显著」，不下「增长」结论。
5. 横截面为主、时间为辅：主结论放在「哪些类别、城市档、薪资段对 AI 工具要求最高」和「大模型应用技能的薪资溢价」，这些结论不受时间偏差影响。
6. 写明局限：招聘网站的「发布时间」常常是刷新时间，趋势只作参考，写进课设文档的「数据局限」一节。

---

## 8. 可视化选型与实现方案

| 图表 | 选型 | 实现要点 |
|---|---|---|
| 技能词云 | `echarts-wordcloud`（ECharts 扩展） | 字号映射渗透率（开方压缩）；颜色映射技能大类（全站统一色板）；`maskImage` 用简洁剪影（如罗盘）；悬停显示渗透率、溢价、样本量；点击钻取 |
| 薪资箱线图 | ECharts `boxplot` + `scatter` | 后端直接给 `[p05, q1, median, q3, p95]`，**不在前端推算**；叠加抖动散点（每组 ≤ 200 点）形成雨云图；标注中位数；类目轴显示 n |
| 城市机会地图 | ECharts `geo` + `effectScatter` + `lines`；大屏用 `echarts-gl` 的 `geo3D` + `bar3D` | 使用**包含南海诸岛的完整中国地图 GeoJSON**，随前端本地打包，不在运行时远程请求；气泡大小 = 岗位数，颜色 = 薪资中位数；大屏从「你的城市」向 Top 城市发飞线 |
| 技能共现网络 | ECharts `graph` 为主 | 节点 ≤ 120、边 ≤ 400（按 lift 与 pair 筛选）；社区着色；`emphasis.focus = 'adjacency'`；布局用 Python networkx 预计算坐标（存 `ads_skill_community.x/y`），避免每次加载都抖动；AntV G6 v5 交互更强但学习成本高，留作时间充裕时的升级项 |
| 其他 | 雷达（S2）、仪表盘（匹配度）、桑基（学历 → 经验 → 薪资档）、矩形树图（行业）、热力图、象限散点 | ECharts 统一主题；切换维度时开启 `universalTransition`，让柱状图和饼图平滑变形 |
| 学习路线 | 自研 Vue 组件（SVG 地铁线路图） | 站点为技能，线路颜色为技能大类，站间距与学时成正比；配合 ECharts 折线展示可投岗位增长 |

前端依赖增量：`echarts-wordcloud`、`echarts-gl`、`gsap`（可选，用于大屏入场编排）。字体与地图资源全部本地化。

---

## 9. UI / 视觉设计方案（★ 第三优先级）

### 9.1 风格定位

- **两种模式，一套令牌**：
  - **业务系统「极夜玻璃」**：默认深色（与大屏一致，答辩切换时不割裂）；玻璃拟态卡片、克制的发光、充足留白；保留浅色主题，但只保证可读性。
  - **数据大屏「深空舱」**：纯深色背景、发光描边、数据流动画、数字滚动、3D 地图与飞线。
- **视觉母题：罗盘与星图**。技能是星，共现是星座连线，学习路线是航线。这个母题贯穿 Landing、共现网络、学习路线和大屏，避免各页风格拼凑。
- 在旧项目 Catppuccin 系配色上升级而不是推翻：保留深色底的气质，提高品牌色饱和度，统一语义色。

### 9.2 设计令牌（第 2 轮落到 `styles/tokens.css`、`tailwind.config.js` 与 Naive UI `themeOverrides`）

| 令牌 | 深色值 | 用途 |
|---|---|---|
| `--bg-0` | `#060A14` | 页面底色（大屏相同） |
| `--bg-1` | `#0B1222` | 侧栏、顶栏 |
| `--surface` | `rgba(17, 26, 46, 0.66)` | 玻璃卡片（`backdrop-filter: blur(16px) saturate(140%)`） |
| `--line` | `rgba(120, 160, 255, 0.14)` | 卡片描边 |
| `--text-1 / --text-2 / --text-3` | `#E6EDF7 / #A9B6CC / #6B7A93` | 三级文字 |
| `--brand` | `#2DD4E6`（青） | 主操作、选中态、关键数字 |
| `--brand-2` | `#7C8CFF`（靛） | 渐变第二色、次要强调 |
| `--gap` | `#FFB547`（琥珀） | 「缺口」「待学」语义 |
| `--ok` | `#3DDC97` | 「已具备」「通过」 |
| `--risk` | `#FF5D73` | 错误、不通过 |
| 技能大类色板 | 14 色固定映射 | 同一技能大类在词云、网络、雷达、路线中永远同一颜色 |
| 薪资色阶 | `#1B3B8C → #2DD4E6 → #FFE066 → #FF7A45` | 地图、热力图 |

- **字体**：中文 HarmonyOS Sans SC（旧项目字体栈已有）；数字用 Barlow / Barlow Condensed（OFL 授权，开启 `font-variant-numeric: tabular-nums`）；大屏标题可选「优设标题黑」（使用前确认授权条款）。全部子集化为 woff2 本地托管。
- **字号阶梯**：12 / 14 / 16 / 20 / 28 / 40，大屏 KPI 数字 56。
- **圆角与间距**：卡片 16px，控件 10px；8px 栅格，卡片间距 20px；业务页 12 列栅格，内容最大宽度 1440px。
- **阴影与发光**：卡片 `0 20px 60px rgba(0,0,0,.35)` + 顶部 1px 内高光；渐变描边用 `mask-composite` 实现（不用图片）；发光只用于选中态、关键数字和大屏，避免满屏霓虹。
- **动效**：时长 150 / 240 / 400ms，缓动 `cubic-bezier(.2,.8,.2,1)`；页面切换淡入并上移 8px；列表交错 40ms；图表入场 600ms；遵守 `prefers-reduced-motion`。
- **可读性**：正文对比度 ≥ 4.5:1；图表不只靠红绿区分（形状、标签双重编码）。

### 9.3 数据大屏 `/screen`（1920×1080 设计稿）

```text
┌──────────────────────────────────── 标题区 80px ─────────────────────────────────────┐
│ 智岗罗盘 · 就业市场洞察       数据批次 2026-xx-xx · Azkaban 最近运行 ✓        时钟    │
├──────────────┬────────────────────────────────────────────────┬──────────────────────┤
│ 岗位类别玫瑰 │  KPI 条：岗位总数 / 技能标签数 / 覆盖率 / 中位薪资（数字滚动）  │ 技能词云             │
│              ├────────────────────────────────────────────────┤                      │
│ 学历×经验    │                                                │ AI 新兴技能渗透      │
│ 薪资热力     │      3D 中国地图 + 城市光柱 + 飞线              │（折线 + 置信带）     │
│              │      每 6 秒轮播一个城市详情卡                  │                      │
│ 行业矩形树   │                                                │ 技能共现迷你星图     │
│              ├────────────────────────────────────────────────┤                      │
│              │  底部滚动条：新技能发现 / 校验精度 / 抽取进度    │                      │
└──────────────┴────────────────────────────────────────────────┴──────────────────────┘
```

- **适配**：按 1920×1080 设计，容器用 `transform: scale()` 等比缩放并居中，留黑边不变形。
- **边框**：自绘 SVG 角标边框（四角折线 + 描边流光动画）；时间紧时可用 DataV 的 Vue3 移植组件。
- **背景**：复用旧 `GalaxyBackground`（ogl），降低粒子密度与亮度，叠加 3% 透明度网格。
- **动效编排**：进入时按「标题 → KPI 数字滚动 → 地图升起 → 两侧面板交错淡入」顺序播放（GSAP timeline，约 2.5 秒）；之后只保留地图轮播与描边流光，避免整屏乱动。
- **数据刷新**：每 60 秒拉取一次，数字变化用滚动动画。

### 9.4 业务系统界面要点

- **框架**：左侧导航栏（可折叠为图标栏）分四组：求职服务（驾驶舱、JD 透镜、技能体检、学习路线、岗位匹配）、市场洞察（六维分析、大屏入口）、问数助手、治理中心（仅管理员可见）。顶栏放全局搜索（技能、岗位）与「我的技能档案」入口。旧 `DockNav` 保留为 Landing 与大屏的浮动导航。
- **Naive UI 深度定制**：`themeOverrides` 覆盖 `common`（primaryColor、borderRadius、cardColor、modalColor、popoverColor、tableColor、fontFamily），以及 `Card`、`DataTable`（斑马行透明度、悬停行发光）、`Tag`（技能芯片按大类着色）、`Input`（聚焦时渐变描边）、`Button`（主按钮渐变、按下缩放 0.98）、`Tabs`（下划线指示条滑动）。
- **ECharts 主题**：`registerTheme('compass-dark')` 统一色板、坐标轴颜色、网格线透明度和玻璃风格 tooltip（`extraCssText` 加 `backdrop-filter`）；柱形用纵向渐变；`emphasis` 加 `shadowBlur` 发光。
- **四个签名页面**：
  1. JD 透镜：扫描线动画 → 原文高亮 → 技能芯片「飞入」两栏（FLIP 动画）。
  2. 技能体检：中央匹配度仪表（数字滚动）+ 双层雷达（我 = 青色实心，市场 = 靛色描边）+ 琥珀色边框的缺口卡片。
  3. 学习路线：地铁线路图逐站点亮，右侧可投岗位曲线随之上升。
  4. 技能星图：共现网络置于深空背景，节点发光，悬停时其余节点淡出。
- **微交互**：骨架屏闪光加载；大模型输出流式打字；空状态给出下一步操作；所有数字悬停显示口径说明（如「样本 n = …，中位数」）。

### 9.5 落地手段清单

- 令牌链路：`styles/tokens.css`（CSS 变量，深浅两套）→ `tailwind.config.js` 引用变量 → `naiveTheme.ts`（themeOverrides）→ `echartsTheme.ts`（registerTheme）。改一处颜色，全站生效。
- 复用旧特效组件：`GlowBorderCard`、`CountUpNumber`、`GalaxyBackground`、`DataStreamRibbon`、`FlowPulseLine`、`LetterPullup`；新增 `ScreenFrame`、`SkillChip`、`EvidenceHighlighter`、`MetroRoute`、`GaugeRing`。
- 视觉验收：每页在 1920×1080、1440×900、390×844 三档截图对照；大屏在投影仪分辨率实测一次（答辩前 2 天）。

---

## 10. 创新点清单

| # | 创新点 | 实质支撑 | 答辩演示 |
|---|---|---|---|
| 1 | **证据锚定、可追溯的技能标签体系**（抽取—归一两段式） | 每个标签带原文证据、模型、Prompt 版本、归一规则号；规则变更零 API 成本重算 | 点大屏上的「Spark」→ 岗位 → 原文高亮 → 来源链 |
| 2 | **多模型评测竞技场** | 规则基线 + 4 家国产大模型 + 混合方案 + Prompt 消融；dev/test 分离、bootstrap 置信区间、幻觉率 | S7 竞技场页：F1 误差棒与错例对照 |
| 3 | **「可解锁岗位数」驱动的技能体检与学习路线** | 用数据计算每个技能的边际收益，按前置依赖拓扑排序；大模型只解释、不决策 | 现场给小林做体检，拖动周数看路线重排 |
| 4 | **人在回路的标签治理闭环（跨机双向同步）** | 云端校验 → 回流 Hive DIM → 只重跑归一 → 回写 ADS，精度提升有记录 | 改一条别名，触发回流，看数字变化 |
| 5 | **安全的 Text2SQL 问数助手** | 语义视图 + AST 白名单 + 只读账号 + 超时 + 自修正 + 三级降级，40 题评测 | 现场提问，展示 SQL 并演示拦截注入 |
| 6 | **技能栈挖掘**（数据挖掘加分项） | 关联规则（support / confidence / lift）+ Louvain 社区发现 | 星图中各「技能栈」分色显示 |
| 7 | **Docker Compose 云端部署**（加分项） | Nginx + 后端 + MariaDB 三容器一键启动 | 展示 compose 文件与运行状态 |
| 8 | 线上使用反哺标签体系 | S1 中出现的未收录技能自动进入候选队列 | 粘贴含新技术词的 JD，治理中心出现新候选 |

---

## 11. 分阶段实施计划（15 个工作日）

每天最后 30 分钟把当天产出写进课设文档对应章节（截图、表格、口径），避免最后两天集中补文档。

| 天 | 阶段 | 任务（可直接拆给编码 Agent） | 里程碑 / 验收标准 |
|---|---|---|---|
| D1 | 启动与环境核验 | 确认 §0 清单；建 `v2` 分支与目录结构；运行 `bin/probe_env.sh` 并贴回报告块（版本、ssl、JsonSerDe、计数器上限、出网与 SSH）；Hive、HiveServer2、Azkaban 冒烟；云端 Compose 起空 MariaDB | `show databases` 正常；Azkaban hello flow 成功；经隧道向云端写入测试行成功；Q1–Q12 全部有结论 |
| D2 | 数据接入 + DIM | SQLite → `job_raw_db`；DataX → `ods_job_raw`（ORC）；`init_warehouse.sh` 建全部表；`dim_load` 载入 Spec-1 已备好的 10 个种子 CSV（`dim_window` 由主 Flow 的 `build_window` 生成）；核对城市档 19 城 | ODS 行数 20,000，来源 17,366 / 2,634；各 DIM 表非空；DDL 全部提交到 `warehouse/ddl` |
| D3 | DWD | `dwd_job_base` SQL（去重、类型、学历、经验、薪资、城市）；`dwd_text_enrich` Python 节点；`dwd_job_detail` 联接；JSONL 交换打通 | `dq_check` 全量比对一致率 ≥ 98%；薪资覆盖约 83.6%、城市约 99.6%（±1%） |
| D4 | 大模型接入（v1.2：代码已由 Spec-2 写好） | 填 `llm.env`；`llm_stage.sh probe` 四家连通；1,000 条试跑；金标准 100 条抽样并生成标注表 | 四家 probe 全部 OK；试跑失败率 ≤ 1%、`grounded` ≥ 95%；中断后续跑命中缓存 |
| D5 | 标注与评测 | 标注 dev 30 条 → 必要时改 Prompt（升版本）→ 标注 test 70 条 → 评测 Flow 跑 R0、各模型、H2（可选 A1） | `ads_llm_eval` 产出；主模型 test F1 ≥ 0.80（不达标改用 H2 投票）；评测结论写入文档 |
| 周末 | 缓冲 | 标注溢出；全量抽取后台运行 | — |
| D6 | 全量抽取与归一 | 选定模型全量抽取（`HV_rule_mode=off`）；解析与证据校验；`dwd_job_skill` 归一；新技能候选与 T2 建议 | 有文本岗位的技能覆盖率 ≥ 90%（旧 44.5%）；`grounded` 占比 ≥ 95%；成本有记录 |
| D7 | 人工校验 + DWS | 抽样 150 + 50 条校验；修正别名与黑名单；重跑归一；DWS 四张表 | 校验精度 ≥ 0.90、召回 ≥ 0.80（附置信区间）；DWS 与 DWD 汇总对账一致 |
| D8 | ADS + 调度 + 回流 | 全部 ADS SQL；Louvain 节点；DQ 断言；`export_mariadb`（影子表 + 原子切换）；三条 Flow 打包 | **数据底座封板**：主 Flow 一键全绿；MariaDB 各表行数与 Hive 一致；保存 DAG 截图 |
| D9 | 后端 I | 新 MariaDB DDL；`MarketController`（六维）、`JobController`（检索、详情、证据）；`LlmGateway`；删除旧 analysis 接口与 mock | OpenAPI 更新；六维接口都返回真实数据；P95 < 300ms |
| D10 | 后端 II | `JdController`（S1）、`CareerController`（档案、体检、路线、匹配，含内存索引）、`GovernanceController`（校验、候选、评测）、Text2SQL | 体检结果与手写 SQL 核算一致（抽 3 个案例）；Text2SQL 12 题执行准确率 ≥ 75%，5 条注入全部拦截 |
| D11 | 前端 I | 设计令牌、Naive UI 与 ECharts 主题、新布局与导航；JD 透镜、技能体检页 | 两页接通真实接口；三档分辨率截图无错位 |
| D12 | 前端 II | 学习路线、岗位匹配、市场洞察六维（词云、真实箱线图、地图、共现网络）与钻取链 | 六维全部可交互，并能钻取到证据 |
| D13 | 前端 III | 数据大屏、问数助手、治理中心（校验工作台、竞技场、调度与质量） | 大屏 1920×1080 全屏无滚动条；工作台完成一次回流演示 |
| D14 | 部署联调 | Compose 正式部署（`deploy/up.sh`；HTTPS 证书挂载）；端到端回归；性能与弱网检查；录 8 分钟备份演示视频；准备本地 Compose 备份环境 | 公网可访问；演示脚本完整跑通 2 遍；视频存档 |
| D15 | 文档与答辩 | 课设文档定稿（含评测、校验、数据局限）；答辩 PPT；演示彩排与问答准备 | 文档、PPT、代码、视频全部就绪 |

**v1.1 说明**：Spec-1 已提前写完 D2–D3、D7–D8 的全部 SQL 与脚本，并在 Agent 侧 mini-Hive 上验证了 HiveQL；这些天的任务变为在 VM 上运行、贴回报告、按报告修正。省出的时间优先给 D4–D6 的大模型工程与 D9 之后的服务。

**关键路径**：D2 → D3 → D6 → D8（数据底座）。D5 的评测结论决定 D6 用哪个模型。若 D8 未能封板，D9 先用 D7 的 DWS 临时导出数据开发后端，不阻塞后续。

---

## 12. 预期成果

| 类别 | 交付物 |
|---|---|
| 代码 | 仓库 `v2` 分支：`warehouse/`（Hive DDL/DML/DQ）、`dims/`（种子）、`pipeline/`（jobclean + jiwh，大模型在 `jiwh.llm`）、`bin/`（入口脚本）、`conf/`（配置模板）、`prompts/`、`eval/`、`azkaban/`、`datax/`、`backend/`、`frontend/`、`deploy/`（Compose、Nginx）、`sql/`（MariaDB DDL） |
| 数据产物 | Hive 五层 42 张表 + stg 交换层；MariaDB 服务表；100 条金标准与标注规范；多模型评测报告；两轮人工校验记录 |
| 系统 | 云端可访问的「智岗罗盘」：4 项学生服务 + 问数助手 + 市场洞察 + 大屏 + 治理中心 |
| 课设文档 | 需求与业务架构、技术架构与拓扑、数仓设计、大模型设计（Prompt、评测、校验、安全）、调度、六维分析结论、可视化与 UI、部署、验证结果、数据局限与改进方向 |
| 答辩材料 | PPT（约 15 页）、8 分钟演示脚本、备份视频、常见问答清单（口径、幻觉、隐私、成本） |

**8 分钟演示动线**：

1. 大屏开场（30 秒）：3D 地图、KPI 滚动，点出「2 万岗位、技能覆盖从 44.5% 提升到 X%」。
2. 市场洞察（90 秒）：点杭州 → 词云与真实箱线图联动 → 共现网络中看 Hadoop 技能栈 → 钻取到 JD 原文证据和来源链。
3. 学生旅程（180 秒）：JD 透镜解析一段 JD → 技能体检（小林的匹配度与缺口）→ 学习路线（拖动周数）→ 岗位匹配。
4. 问数助手（60 秒）：现场提问，展示 SQL 与图表，再演示一条注入被拦截。
5. 治理中心（90 秒）：模型竞技场结论 → 校验工作台改一条别名 → Azkaban 回流 Flow → 数字变化。
6. 收尾（30 秒）：Azkaban DAG 与 Compose 部署截图。

---

## 13. 风险与应对

| 风险 | 可能性 | 影响 | 应对 |
|---|---|---|---|
| 单人 15 天工作量过大 | 高 | 高 | 严格按 §2.3 的削减顺序；D8 数据底座封板为硬节点；UI 先完成 4 个签名页面再铺开其他页 |
| VM 无法出网或 SSH 到云 | 中 | 高 | §3.4 两级降级（v1.1：`EXPORT_MODE=json` + `load_mariadb`，已在 Spec-1 实现）；D1 由 `probe_env` 验证 |
| master 的 Python 3.12 缺 `ssl` 模块（CentOS 7 的 OpenSSL 1.0.2 过旧；v1.1 已确认可安装 3.12） | 中 | 中 | 选用自带 OpenSSL ≥ 1.1.1 的 Python 发行版；D1 `probe_env` 打印 `ssl.OPENSSL_VERSION` |
| 集群资源不足（MR 慢、内存紧） | 中 | 中 | 小数据开启 Hive 本地模式；ORC；合并零碎 SQL；Azkaban 并行度 ≤ 2 |
| hcatalog JsonSerDe 不在 HiveServer2 classpath | 低 | 中 | v1.1：配置项 `JSON_SERDE` 切换为 Hive 自带的 `org.apache.hadoop.hive.serde2.JsonSerDe`（未在 VM 验证）；仍不行再改 `\001` 分隔 + 换行转义 |
| Hive 3.1.3 向量化 MapJoin 在 INSERT 中写错结果（mini-Hive 实测：画像表 LEFT JOIN 全部未命中，单独 SELECT 正确） | 中 | 高 | `init.sql` 全局关闭向量化；2 万级数据收益可忽略 |
| Tez / MR 计数器上限 120（mini-Hive 实测：9 路 UNION 超限） | 中 | 中 | 集群 `mapred-site.xml` 设 `mapreduce.job.counters.max=2000`；大 SQL 拆成多条 INSERT |
| 本地模式任务占用 HiveServer2 堆内存导致 OOM（mini-Hive 实测后服务卡死） | 中 | 中 | `JI_LOCAL_AUTO=false` 交给 YARN，或调大 HiveServer2 堆内存 |
| TEXTFILE 临时表遇到 JD 正文换行拆行（mini-Hive 实测 543 行算成 683 行） | 中 | 高 | `init.sql` 默认 ORC，且所有临时表显式 `STORED AS ORC` |
| 旧规则分类器把「数字IC设计工程师」等归入 `product_ops_design`（关键词「设计」） | 高 | 中 | Spec-2 已改为大模型类别优先（`dwd_job_detail.category_source` 记来源）；`LLM_ENABLED=0` 时仍是规则口径 |
| 大模型 API 不稳定或限流 | 中 | 中 | 多供应商适配、熔断、续传；在线功能有规则降级 |
| 成本超预算 | 低 | 中 | 去重 + 前缀缓存 + 日预算上限；按 §5.7 切换口径 |
| 抽取质量不达标 | 中 | 高 | H2 三模型投票；别名与黑名单修正不需要重调模型；Prompt 升版只重跑受影响类别 |
| 金标准标注耗时 | 中 | 中 | v1.2 减为 100 条；并集预填 + 下拉判定；dev 30 条先行；周末缓冲 |
| 时间分布偏差导致误读 | 高 | 中 | 渗透率 + 自适应窗口 + 置信区间 + 横截面为主；文档写明局限 |
| 小样本分组误导（城市、行业） | 中 | 中 | n < 30 不算溢价、n < 50 不排名；页面显示样本量 |
| Text2SQL 越权或生成错误 SQL | 中 | 高 | 只读账号 + 视图白名单 + AST 校验 + 超时；展示 SQL 供核对；三级降级 |
| 隐私 | 低 | 高 | 数据只含公开职位信息；学生粘贴的文本不落库；档案只存技能标签 |
| 答辩现场网络或云服务异常 | 中 | 高 | 本地 Compose 备份环境 + 录屏视频；大屏数据带缓存 |
| 地图合规 | 低 | 中 | 使用包含南海诸岛的完整中国地图数据 |
| API Key 泄露 | 低 | 高 | 仓库外存放、gitleaks 扫描、日志脱敏、结项后轮换 |

---

## 第 2 轮 Spec 进度

| Spec | 内容 | 状态 |
|---|---|---|
| Spec-1 | Hive 全量 DDL；DWD / DWS / ADS ETL SQL；DQ 断言 SQL；DataX 任务模板；三条 Azkaban Flow 与入口脚本 | **已交付**：[`spec1.md`](spec1.md)；HiveQL 已在 mini-Hive 验证，DataX、Azkaban、隧道待 VM 验证 |
| Spec-2 | `jiwh.llm` 批处理包；T1/T2 提示词与领域包；金标准工具与标注规范；评测节点与报告（含 H2 投票）；Text2SQL 语义视图、提示词与评测集 | **已交付**：[`spec2.md`](spec2.md)；用离线 mock 在 mini-Hive 跑通整条主 Flow 与评测 Flow，真实模型待 VM 验证 |
| Spec-3 | `ji_app` 业务库 DDL；接口契约（`app/contract.md`）与 Spring Boot 后端各计算单元；Vue 前端 11 个路由（求职服务五页、六维分析、数据大屏、问数助手、治理中心）；令牌链与 Naive UI、ECharts 主题；Compose、Nginx 与虚拟演示数据 | **已交付**：[`spec3.md`](spec3.md)；Agent 侧 Docker 全栈联调通过（整站截图 0 报错），真实大模型、云端 HTTPS 与真实回流待验证 |

下一步：D1 在 VM 上运行 `bin/probe_env.sh` 并贴回报告块，据此确认 Q1（出网与 SSH）并选定回流路径；D4 起按 Spec-2 §10 接入真实模型；云服务器上运行 `deploy/up.sh` 即可先用演示数据彩排答辩（Spec-3 §10 演示脚本）。
