# Scripts

大数据链路运维脚本。除 `vm/` 外全部需要在 CentOS7 VM 中执行（脚本头部有 `Run in CentOS7 VM` 标注），密码一律从环境变量读取，不允许写入文件。

## 执行顺序

```text
1. vm/       Windows -> VM 同步 clean JSONL 输入
2. flume/    Flume spooldir 采集到 HDFS（兜底：hadoop/ 直接 hdfs dfs -put）
3. spark/    Spark 分析作业产出指标
4. datax/    DataX 把指标和 clean 明细同步到 MariaDB
```

## flume/

| 文件 | 用途 |
| --- | --- |
| `clean_jobs_spooldir_to_hdfs.conf.template` | spooldir -> file channel -> HDFS sink 配置模板（占位符由脚本渲染） |
| `run_clean_jobs_flume_agent.sh` | 渲染模板并启动 Flume agent |
| `stage_clean_jobs_for_flume.sh` | 把 clean JSONL 原子移入 spooldir（行数校验 + 防重名） |

## hadoop/

| 文件 | 用途 |
| --- | --- |
| `upload_clean_jobs_jsonl_to_hdfs.sh` | `hdfs dfs -put` 直接上传，带本地/HDFS 行数一致性校验；仅作 Flume 不可用时的兜底 |

## spark/

| 文件 | 用途 |
| --- | --- |
| `run_min_metrics.sh` | 提交 `spark-analysis/src/main/python/job_insight_min_metrics.py`，默认 yarn client |

## datax/

| 文件 | 用途 |
| --- | --- |
| `generate_analysis_jobs.py` | 按指标表清单生成 hdfsreader -> mysqlwriter 作业 JSON（`preSql TRUNCATE`） |
| `run_analysis_to_mysql.sh` | 从 `MYSQL_PASSWORD` 环境变量取密码并批量执行 DataX 作业 |
| `create_analysis_tables.sql` | 指标表建表 SQL（`CREATE TABLE IF NOT EXISTS`，与 `sql/schema.sql` 保持一致） |
| `repair_pipeline_run_log_20000.sql` | 回填 2 万口径链路运行记录的修复脚本 |

## vm/

| 文件 | 用途 |
| --- | --- |
| `sync_clean_jobs_to_vm.example.ps1` | Windows -> VM scp 同步模板，使用前替换 `<VM_IP>` 等占位符 |

## 环境命令手册

逐组件的完整命令与验证步骤见 `../docs/env/`：`HADOOP_COMMANDS.md`、`FLUME_COMMANDS.md`、`SPARK_COMMANDS.md`、`DATAX_COMMANDS.md`。
