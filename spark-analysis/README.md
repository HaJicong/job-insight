# Spark Analysis

PySpark 分析作业：读取 HDFS 上的 clean 明细 JSONL（34 字段），一次提交产出全部指标表和 DataX 可用的表格式输出。

## 作业

`src/main/python/job_insight_min_metrics.py`：

- 输入：`hdfs:///job-insight/clean/v1/jobs_jsonl`（校验 34 字段）
- 输出：
  - `hdfs:///job-insight/analysis/v1/<metric>`（JSON）
  - `hdfs:///job-insight/analysis_tabular/v1/<metric>`（CSV，供 DataX 读取）
  - `hdfs:///job-insight/clean_tabular/v1/clean_jobs`（TSV 明细，`\N` 表示 null，供 DataX 同步 `clean_jobs` 表）
- 指标：运行摘要、岗位类别薪资、城市薪资、学历、经验、来源、技能词频、技能共现、薪资分布、城市-类别矩阵、数据质量（与 `sql/schema.sql` 中 `analysis_*` 表一一对应）

## 提交（CentOS7 VM）

```bash
Run in CentOS7 VM:
bash scripts/spark/run_min_metrics.sh
```

默认 `--master yarn` client 模式，可用环境变量覆盖：

| 变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SPARK_HOME` | `/usr/local/spark` | Spark 安装路径 |
| `SPARK_MASTER` | `yarn` | 可改为 `local[*]` |
| `INPUT_PATH` | `hdfs:///job-insight/clean/v1/jobs_jsonl` | clean 明细输入 |
| `OUTPUT_ROOT` | `hdfs:///job-insight/analysis/v1` | 指标 JSON 输出 |
| `MODE` | `overwrite` | 输出写入模式 |
| `TOP_SKILLS` | `100` | 技能词频 Top N |
| `MIN_COOCCURRENCE` | `2` | 技能共现最小次数 |

详细命令与验证步骤见 `../docs/env/SPARK_COMMANDS.md`。
