# 智岗罗盘 JobCompass · 数仓、调度、大模型与业务系统（Spec-1、Spec-2、Spec-3）

Hive 五层数仓（ODS → DIM → DWD → DWS → ADS）+ Azkaban 三条 Flow + 回流云端 MariaDB；大模型批处理（岗位类别与技能抽取、证据定位、多模型投票、新技能候选建议）与多模型评测；Spring Boot 后端 + Vue 前端（求职服务五页、六维分析、数据大屏、问数助手、标签治理中心）+ Docker Compose 云端部署。完整说明见 `spec1.md`、`spec2.md`、`spec3.md`（与本目录一起交付）。

> **与原版的关系**：本部分是在原「智岗洞察 Job Insight」之上的升级，原版目录（`cleaner/`、`backend/`、`frontend/`、`spark-analysis/`、`scripts/`、`docs/` 等）保持不动。数仓节点复用本仓库 `cleaner/` 的 `jobclean` 包，`data/sample/` 的 600 条样本用于本地验证；`spec*.md` 中所说的「旧仓库」即本仓库的原版部分。原版说明见文末「原版系统」。

## 云端一键启动（Spec-3：自带虚拟演示数据，开箱即可演示）

```bash
bash deploy/up.sh        # 首次生成 deploy/.env（随机口令、600 权限）→ 构建并启动 MariaDB、后端、Nginx → 等健康
bash deploy/down.sh      # 停止；加 --purge 连数据卷删除
```

- 浏览器打开 `http://<服务器地址>:8088/`：「游客体验」直接进入学生端；管理员 `admin` 的口令在 `deploy/.env` 的 `JI_ADMIN_PASSWORD`；数据大屏 `/screen` 免登录。
- 数仓真实回流后演示数据被整体替换，页面「演示数据」角标自动消失；端口、大模型接入与回流对接见 `deploy/README.md` 与 `spec3.md` §9。

## v0.4.0 核心能力升级

- **六项求职闭环能力**：
  - **F1 JD 个人契合度诊断**：对照个人技能档案拆解目标 JD 必备/加分项缺口，生成简历改写与面试准备建议。
  - **F2 问数多轮追问与结果下钻**：支持多轮上下文追问、离线实体槽位规划，并可从问数结果行直接下钻查看对应岗位。
  - **F3 全赛道适配罗盘 & What-If 模拟器**：横向对比全部技术赛道适配度，并对增删技能进行薪资与可投岗位反事实模拟。
  - **F4 黄金技术栈组合推荐**：融合 Louvain 技能社区与 Lift 关联提升度，推荐高协同技术栈组合。
  - **F5 纯浏览器端本地 PDF 简历解析**：基于 `pdfjs-dist` 懒加载在浏览器本地解析文本与技能标签，简历原文件不上传服务器。
  - **F6 意向岗位备选池与多岗位对比**：新增 `/app/shortlist` 页面，支持备选岗位收藏/投递状态管理及 2–4 岗位技能需求对比矩阵。
- **Obsidian Flagship 视觉系统与双主题切换**：默认启用 Obsidian 主题，URL 附加 `?theme=r3` 可切回 R3 主题。
- **本地构建与测试验证**：
  ```bash
  # 后端测试（113 项，含鉴权、SQL 护栏与 v0.4.0 核心业务单测）
  cd app/backend && mvn test

  # 前端类型检查（vue-tsc -b）与构建
  cd app/frontend && npm run build
  ```

## 在虚拟机上的运行顺序（每步把 JI-REPORT 报告块贴回对话）

```bash
cp conf/jobinsight.env.example conf/jobinsight.env     # 按实际情况修改；口令与密钥放 $JI_SECRET_DIR（权限 600）
bash bin/probe_env.sh                                   # D1：只读探测
bash bin/load_source.sh                                 # D2：SQLite → job_raw_db（全量刷新）
bash bin/init_warehouse.sh                              # D2：建库建表（可重复执行）
bin/run_py.sh jiwh.tools.flow_local azkaban/jobinsight_main.flow             # D2–D3：不经 Azkaban 跑主 Flow
bash bin/upgrade_spec2.sh                               # D4：只在已按 Spec-1 建过表时执行一次
bash bin/llm_stage.sh probe                             # D4：逐家核对大模型 Key、模型名与 JSON 模式
bash bin/llm_stage.sh gold sample --dt <dt>            # D4：金标准抽样；之后 gold workbook → 人工标注 → gold import
bin/run_py.sh jiwh.tools.flow_local azkaban/jobinsight_llm_eval.flow         # D5：多模型评测
bash bin/pack_azkaban.sh                                # D8：生成 run/jobinsight_azkaban.zip 上传 Azkaban
bash bin/collect_report.sh                              # 任何一步出错时
```

- 节点失败后：`bin/run_py.sh jiwh.tools.flow_local azkaban/jobinsight_main.flow --from <节点>` 续跑。
- 阈值单次覆盖：`HV_min_city_n=30 bin/run_hive.sh warehouse/dml/ads/ads_market.sql`。
- 大模型：Key 写进 `$JI_SECRET_DIR/llm.env`（权限 600），`conf/jobinsight.env` 设 `LLM_ENABLED=1` 与 `LLM_EXTRACT_SYSTEMS`；`LLM_ENABLED=0` 时只用规则抽取，岗位类别也回到规则。
- 大模型节点失败后 `--from llm_extract` 续跑，已完成的调用都在缓存里，不重复计费。
- `dev/minihive/`、`dev/mockllm/` 只用于 Agent 侧验证，虚拟机上不用。

## 目录

| 目录 | 内容 |
|---|---|
| `bin/` | 全部入口脚本（Azkaban 节点只调用这里） |
| `conf/` | 配置模板（`jobinsight.env` 不入库）、大模型供应商清单（不含 Key） |
| `dims/` | 种子 CSV（类别、学历、分档、城市、行业规则、技能词表与别名） |
| `warehouse/` | `common/init.sql`、`ddl/`、`dml/`、`dq/` |
| `pipeline/` | Python 包 `jiwh`：交换层读写、三个 Python 节点、回流与导入工具；`jiwh.llm` 大模型批处理、金标准与评测 |
| `prompts/` | 提示词单一来源（批处理与后端共用） |
| `domain_packs/it/` | 领域包：岗位类别定义、技能类型、few-shot |
| `eval/` | 标注规范、问数评测集；金标准缺省放 `eval/gold/` |
| `sql/mariadb/` | 源业务库、云端 `ji_ads` 镜像（生成）、`ji_app` 业务库、`migrate_v04_bookmarks.sql`（v0.4.0 备选池增量迁移）、校验表列契约、问数语义视图 |
| `datax/` | 入仓任务模板（回流任务由 `gen_export.py` 运行时生成） |
| `azkaban/` | `jobinsight.project` 与三个 `.flow` |
| `app/` | v0.4.0 业务系统：`contract.md` 前后端接口契约与响应样例；`backend/` Spring Boot；`frontend/` Vue 3（Obsidian / R3 双主题） |
| `deploy/` | Docker Compose、Nginx、MariaDB 初始化脚本与虚拟演示数据、`up.sh` / `down.sh` |
| `dev/demodata/` | 虚拟演示数据生成器（固定种子） |

---

## 原版系统：智岗洞察 Job Insight

AI 岗位需求、技能画像与薪资趋势大数据分析及可视化系统。

围绕大模型、AIGC、AI 相关岗位展开招聘数据分析，同时覆盖数据开发、数据分析、算法、Python、Java、前端、后端等技术岗位作为对照组，形成从数据清洗、HDFS 存储、Spark 分析、DataX 同步、MariaDB 入库、Spring Boot 后端接口到 Vue + ECharts 前端可视化的完整闭环，并包含登录鉴权、用户管理、日志审计、数据链路监控和固定意图智能问答。

### 架构总览

```text
raw 岗位数据（智联 + 腾讯，2 万条混合样本）
  -> cleaner（Python 数据清洗，34 字段标准明细层）
  -> clean JSONL / CSV
  -> Flume spooldir
  -> HDFS
  -> Spark 批处理分析（11 类指标）
  -> DataX
  -> MariaDB（明细表 + 指标表 + 系统表，共 21 张）
  -> Spring Boot API（JWT 鉴权，26 个接口）
  -> Vue 3 + ECharts 前端（15 个页面）
  -> 固定意图智能问答
```

架构图与数据流水线图见 `docs/report/screenshots/`。

### 技术栈

| 分层 | 技术 |
| --- | --- |
| 数据清洗 | Python 3.12、pandas、uv |
| 大数据 | Hadoop HDFS、Flume、Spark（PySpark）、DataX（CentOS7 VM） |
| 数据库 | MariaDB（明细 + 指标 + 系统表） |
| 后端 | Spring Boot 3.3.6、Java 17、MyBatis、JWT |
| 前端 | Vue 3.5、TypeScript、Vite、Pinia、Naive UI、ECharts、Tailwind CSS |

### 目录结构

```text
cleaner/          数据清洗模块（raw SQLite/JSON -> 34 字段标准明细层）
spark-analysis/   Spark 分析作业（一次提交产出全部指标表）
backend/          Spring Boot 后端 API
frontend/         Vue 3 + ECharts 前端
sql/              MariaDB 建表、种子数据与修复脚本
scripts/          Flume / DataX / Hadoop / Spark / VM 脚本
data/             样例数据（data/sample/ 600 条脱敏样本随仓库分发）
docs/             数据契约、环境命令、架构决策、报告文档
```

### 数据说明

- 正式分析口径为 2 万条智联 + 腾讯混合岗位样本（智联 17366、腾讯 2634）。
- clean 明细层冻结为 34 字段 v1 合同，见 `docs/data/CLEAN_SCHEMA.md`。
- 本仓库不包含爬虫采集源码和完整 raw 数据（合规考虑），仅保留 raw 字段合同、数据来源口径说明（见 `docs/data/PIPELINE.md`）和 `data/sample/` 下 600 条按类别均衡抽样的脱敏样本。
- 完整清洗结果与 raw SQLite 保留在本地，不入库；如需重新采集岗位数据需自行接入采集模块。

### 快速开始

#### 1. 数据清洗（本地）

依赖 [uv](https://docs.astral.sh/uv/)。以下命令默认在仓库根目录执行，bash 与 PowerShell 写法相同。

```bash
cd cleaner
uv sync
# 输入为 raw SQLite（job_records 表）或 jobclaw 导出的 JSON/JSONL/CSV
uv run python -m jobclean clean \
  --db /path/to/jobs_mixed_sample_20000.sqlite3 \
  --output ../data/clean/cleaned_jobs.json \
  --clean-schema-output ../data/clean/clean_jobs.jsonl \
  --report ../data/clean/clean_report.json
```

详细参数与清洗规则见 `cleaner/README.md` 与 `docs/data/CLEANING_RULES.md`。

#### 2. 后端（本地）

后端默认读取仓库根目录 `.env`，模板见 `.env.example`。联调真实数据库时需要先配置 `MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DATABASE`、`MYSQL_USER`、`MYSQL_PASSWORD`、`JWT_SECRET`。不配置数据库时可用 mock 模式演示（`APP_MOCK_ENABLED=true`）。

```bash
cd backend
mvn spring-boot:run
```

接口契约见 `docs/api/openapi.yaml`（26 个端点）。

#### 3. 前端（本地）

```bash
cd frontend
npm ci
npm run dev
```

前端默认真实 API 优先（`http://localhost:8080`），可通过 `VITE_API_BASE_URL` 覆盖；接口失败时显式回落 mock 数据。详见 `frontend/README.md`。

#### 4. 大数据链路（CentOS7 VM）

Hadoop、Flume、Spark、DataX 命令需要在 CentOS7 虚拟机中执行，逐组件操作手册：

- HDFS 上传与校验：`docs/env/HADOOP_COMMANDS.md`
- Flume spooldir 采集：`docs/env/FLUME_COMMANDS.md`（模板 `scripts/flume/`）
- Spark 指标作业提交：`docs/env/SPARK_COMMANDS.md`（脚本 `scripts/spark/run_min_metrics.sh`）
- DataX 同步到 MariaDB：`docs/env/DATAX_COMMANDS.md`（脚本 `scripts/datax/`）

完整链路与各阶段产出说明见 `docs/data/PIPELINE.md`。

### 测试与构建

```bash
# 数据清洗模块（152 个测试）
cd cleaner && uv run pytest

# 后端（15 个单元测试；11 个集成测试需真实 MariaDB，CI 中已排除）
cd backend && mvn test

# 前端（含 vue-tsc 类型检查）
cd frontend && npm run build
```

### 文档索引

| 文档 | 内容 |
| --- | --- |
| `docs/data/RAW_SCHEMA.md` | raw 层字段合同 |
| `docs/data/CLEAN_SCHEMA.md` | 34 字段 clean 明细层冻结合同 |
| `docs/data/CLEANING_RULES.md` | 清洗规则细节（薪资/学历/经验/技能/分类） |
| `docs/data/PIPELINE.md` | 数据链路、数据规模口径、表清单 |
| `docs/api/openapi.yaml` | 后端 OpenAPI 3.0 接口契约 |
| `docs/env/` | CentOS7 VM 环境与四大组件命令手册 |
| `docs/ai/DECISIONS.md` | 架构决策记录（ADR） |
| `docs/report/` | 项目介绍、分析结果、架构图 |

### License

[MIT](LICENSE)
