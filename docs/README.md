# Docs

## data/ — 数据契约（核心）

| 文件 | 内容 |
| --- | --- |
| `RAW_SCHEMA.md` | raw 层字段合同与 raw → clean 映射 |
| `CLEAN_SCHEMA.md` | 34 字段 clean 明细层冻结合同（v1） |
| `CLEANING_RULES.md` | 清洗规则细节（薪资/学历/经验/城市/技能/分类） |
| `PIPELINE.md` | 数据链路、数据来源口径、规模数字、MariaDB 表清单 |

## env/ — CentOS7 VM 环境与命令手册

| 文件 | 内容 |
| --- | --- |
| `CENTOS7_SETUP.md` | VM 集群规划与组件路径 |
| `HADOOP_COMMANDS.md` | HDFS 上传与校验 |
| `FLUME_COMMANDS.md` | Flume spooldir 采集 |
| `SPARK_COMMANDS.md` | Spark 指标作业提交 |
| `DATAX_COMMANDS.md` | DataX 同步到 MariaDB |

## api/

- `openapi.yaml`：后端 OpenAPI 3.0 接口契约（26 个端点，Bearer 鉴权）。

## ai/ — 设计与决策

| 文件 | 内容 |
| --- | --- |
| `DECISIONS.md` | 架构决策记录（ADR） |
| `PROJECT_BRIEF.md` | 项目背景与业务场景 |
| `PRODUCT_SYSTEM_DESIGN.md` | 产品化系统设计 |
| `V2_ENHANCEMENT_PLAN.md` | 二期增强计划 |

## report/ — 项目报告

- `project_intro.md`、`analysis_result.md`：项目介绍与分析结果。
- `screenshots/`：系统架构图与数据流水线图。
