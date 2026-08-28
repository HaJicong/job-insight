# 智岗洞察 Job Insight

AI 岗位需求、技能画像与薪资趋势大数据分析及可视化系统。

围绕大模型、AIGC、AI 相关岗位展开招聘数据分析，同时覆盖数据开发、数据分析、算法、Python、Java、前端、后端等技术岗位作为对照组，形成从数据清洗、HDFS 存储、Spark 分析、DataX 同步、MariaDB 入库、Spring Boot 后端接口到 Vue + ECharts 前端可视化的完整闭环，并包含登录鉴权、用户管理、日志审计、数据链路监控和固定意图智能问答。

## 架构总览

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

## 技术栈

| 分层 | 技术 |
| --- | --- |
| 数据清洗 | Python 3.12、pandas、uv |
| 大数据 | Hadoop HDFS、Flume、Spark（PySpark）、DataX（CentOS7 VM） |
| 数据库 | MariaDB（明细 + 指标 + 系统表） |
| 后端 | Spring Boot 3.3.6、Java 17、MyBatis、JWT |
| 前端 | Vue 3.5、TypeScript、Vite、Pinia、Naive UI、ECharts、Tailwind CSS |

## 目录结构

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

## 数据说明

- 正式分析口径为 2 万条智联 + 腾讯混合岗位样本（智联 17366、腾讯 2634）。
- clean 明细层冻结为 34 字段 v1 合同，见 `docs/data/CLEAN_SCHEMA.md`。
- 本仓库不包含爬虫采集源码和完整 raw 数据（合规考虑），仅保留 raw 字段合同、数据来源口径说明（见 `docs/data/PIPELINE.md`）和 `data/sample/` 下 600 条按类别均衡抽样的脱敏样本。
- 完整清洗结果与 raw SQLite 保留在本地，不入库；如需重新采集岗位数据需自行接入采集模块。

## 快速开始

### 1. 数据清洗（本地）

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

### 2. 后端（本地）

后端默认读取仓库根目录 `.env`，模板见 `.env.example`。联调真实数据库时需要先配置 `MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DATABASE`、`MYSQL_USER`、`MYSQL_PASSWORD`、`JWT_SECRET`。不配置数据库时可用 mock 模式演示（`APP_MOCK_ENABLED=true`）。

```bash
cd backend
mvn spring-boot:run
```

接口契约见 `docs/api/openapi.yaml`（26 个端点）。

### 3. 前端（本地）

```bash
cd frontend
npm ci
npm run dev
```

前端默认真实 API 优先（`http://localhost:8080`），可通过 `VITE_API_BASE_URL` 覆盖；接口失败时显式回落 mock 数据。详见 `frontend/README.md`。

### 4. 大数据链路（CentOS7 VM）

Hadoop、Flume、Spark、DataX 命令需要在 CentOS7 虚拟机中执行，逐组件操作手册：

- HDFS 上传与校验：`docs/env/HADOOP_COMMANDS.md`
- Flume spooldir 采集：`docs/env/FLUME_COMMANDS.md`（模板 `scripts/flume/`）
- Spark 指标作业提交：`docs/env/SPARK_COMMANDS.md`（脚本 `scripts/spark/run_min_metrics.sh`）
- DataX 同步到 MariaDB：`docs/env/DATAX_COMMANDS.md`（脚本 `scripts/datax/`）

完整链路与各阶段产出说明见 `docs/data/PIPELINE.md`。

## 测试与构建

```bash
# 数据清洗模块（152 个测试）
cd cleaner && uv run pytest

# 后端（15 个单元测试；11 个集成测试需真实 MariaDB，CI 中已排除）
cd backend && mvn test

# 前端（含 vue-tsc 类型检查）
cd frontend && npm run build
```

## 文档索引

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

## License

[MIT](LICENSE)
