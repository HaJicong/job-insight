# 2 万混合样本正式链路 Handoff

状态：2 万混合样本正式链路已完成验证。Windows 本地 raw SQLite -> cleaner -> clean JSONL/CSV/report 已完成；CentOS7 VM 已完成 clean -> HDFS/Spark -> analysis_tabular/clean_tabular -> DataX -> MySQL 同步验证。

## 负责模块

大数据 / cleaner 接入 / Flume / HDFS / Spark / DataX

## 负责目录

```text
cleaner/
data/clean/
spark-analysis/
scripts/flume/
scripts/hadoop/
scripts/spark/
scripts/datax/
scripts/vm/
docs/env/
```

## 输入 raw

```text
G:\Projection\BigData\大二下实训\job-insight-local-data\raw\jobs_mixed_sample_20000.sqlite3
```

SQLite 表：

```text
job_records
```

raw 规模：

```text
total = 20000
zhilian = 17366
tencent = 2634
is_latest = 20000
```

## Windows 本地 clean 输出

```text
data/clean/enriched_jobs_mixed_20000.json
data/clean/clean_jobs_mixed_20000.jsonl
data/clean/clean_jobs_mixed_20000.csv
data/clean/clean_jobs_mixed_20000_report.json
```

`data/clean/` 默认被 Git 忽略；本次课程提交包按老师要求附带完整 clean 数据，便于验收项目数据。

## Clean 验证结果

```text
row_count = 20000
field_count = 34
all_rows_have_34_fields = true
job_id_non_empty_count = 20000
distinct_job_id_count = 20000
duplicate_job_id_count = 0
skills_array_count = 20000
skills_non_empty_count = 8906
salary_avg_non_null_count = 16726
salary_avg_coverage = 0.8363
city_non_null_count = 19915
city_coverage = 0.99575
education_level_non_null_count = 16934
education_level_coverage = 0.8467
experience_min_non_null_count = 15876
experience_min_coverage = 0.7938
experience_max_non_null_count = 13516
experience_max_coverage = 0.6758
is_ai_related_count = 6698
is_llm_related_count = 2413
is_fresh_graduate_friendly_count = 4403
```

Clean job category 分布：

```text
product_ops_design = 3648
hardware_chip_embedded = 2970
test_ops_security = 2704
sales_marketing_support = 2478
ai_algorithm = 2233
backend_dev = 1885
llm_aigc = 1090
frontend_dev = 923
data_bigdata = 825
other = 641
mobile_client_dev = 603
```

Top 城市：

```text
深圳 = 2790
北京 = 2254
上海 = 1302
成都 = 996
广州 = 739
苏州 = 647
西安 = 644
杭州 = 596
南京 = 566
武汉 = 558
```

## Windows 已执行命令

检查 raw SQLite：

```text
Run in Windows PowerShell:
@'
import sqlite3
from pathlib import Path
path = Path(r"G:\Projection\BigData\大二下实训\job-insight-local-data\raw\jobs_mixed_sample_20000.sqlite3")
conn = sqlite3.connect(f"file:{path.as_posix()}?mode=ro", uri=True)
conn.row_factory = sqlite3.Row
print(conn.execute("select count(*) from job_records").fetchone()[0])
print([dict(r) for r in conn.execute("select source, count(*) as n from job_records group by source order by source")])
print([dict(r) for r in conn.execute("select is_latest, count(*) as n from job_records group by is_latest order by is_latest")])
conn.close()
'@ | python -
```

正式清洗：

```text
Run in Windows PowerShell:
$env:PYTHONIOENCODING='utf-8'
.\cleaner\.venv\Scripts\python.exe -m jobclean clean `
  --db "G:\Projection\BigData\大二下实训\job-insight-local-data\raw\jobs_mixed_sample_20000.sqlite3" `
  --output "data\clean\enriched_jobs_mixed_20000.json" `
  --clean-schema-output "data\clean\clean_jobs_mixed_20000.jsonl" `
  --report "data\clean\clean_jobs_mixed_20000_report.json"
```

从 JSONL 派生 CSV：

```text
Run in Windows PowerShell:
$env:PYTHONPATH=(Resolve-Path "cleaner\src").Path
@'
from pathlib import Path
from jobclean.io import read_export_jsonl
from jobclean.exporters.clean_schema import write_clean_schema
records = read_export_jsonl(Path("data/clean/clean_jobs_mixed_20000.jsonl"))
write_clean_schema(records, Path("data/clean/clean_jobs_mixed_20000.csv"))
'@ | .\cleaner\.venv\Scripts\python.exe -
```

## CentOS7 VM 复现命令

以下命令已由大数据对话在 CentOS7 VM 中完成执行并通过验证，保留为后续复现和答辩排障使用。

同步 clean JSONL / CSV 到 master：

```text
Run in Windows PowerShell:
.\scripts\vm\sync_clean_jobs_to_vm.example.ps1
```

清理旧 HDFS clean、analysis 输出，避免混入 550 小样例：

```text
Run in CentOS7 VM:
hdfs dfs -rm -f /job-insight/clean/v1/jobs_jsonl/clean_jobs*.jsonl*
hdfs dfs -rm -r -f /job-insight/analysis/v1
hdfs dfs -rm -r -f /job-insight/analysis_tabular/v1
hdfs dfs -rm -r -f /job-insight/clean_tabular/v1
```

启动 Flume agent：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
bash scripts/flume/run_clean_jobs_flume_agent.sh
```

另开终端投递 2 万 clean JSONL：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
bash scripts/flume/stage_clean_jobs_for_flume.sh
```

验证 HDFS clean：

```text
Run in CentOS7 VM:
hdfs dfs -ls /job-insight/clean/v1/jobs_jsonl
hdfs dfs -cat /job-insight/clean/v1/jobs_jsonl/* | wc -l
hdfs dfs -cat /job-insight/clean/v1/jobs_jsonl/* | head -n 2
```

预期：

```text
wc -l = 20000
```

运行 Spark：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
bash scripts/spark/run_min_metrics.sh
```

验证 HDFS Spark 输出：

```text
Run in CentOS7 VM:
hdfs dfs -ls /job-insight/analysis/v1
hdfs dfs -ls /job-insight/analysis_tabular/v1
hdfs dfs -ls /job-insight/clean_tabular/v1
hdfs dfs -cat /job-insight/analysis_tabular/v1/run_summary/part-* | head
hdfs dfs -cat /job-insight/clean_tabular/v1/clean_jobs/part-* | wc -l
```

预期：

```text
run_summary.total_rows = 20000
clean_tabular/clean_jobs 行数 = 20001，其中 1 行表头 + 20000 行数据
```

运行 DataX：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
mysql -uroot -p < scripts/datax/create_analysis_tables.sql
export MYSQL_PASSWORD='用户本地输入的密码'
bash scripts/datax/run_analysis_to_mysql.sh
unset MYSQL_PASSWORD
```

验证 MariaDB：

```text
Run in CentOS7 VM:
mysql -u root -p job_insight -e "
SELECT COUNT(*) AS clean_jobs_count FROM clean_jobs;
SELECT * FROM analysis_run_summary;
SELECT * FROM analysis_data_quality_summary ORDER BY metric_name;
SELECT salary_bucket, bucket_order, job_count, ai_related_count, llm_related_count, fresh_graduate_friendly_count
FROM analysis_salary_distribution ORDER BY bucket_order;
SELECT SUM(job_count) AS salary_distribution_total FROM analysis_salary_distribution;
SELECT province, city, job_category, job_count, salary_avg_mean
FROM analysis_city_category_matrix ORDER BY job_count DESC LIMIT 10;
SELECT skill_a, skill_b, pair_count
FROM analysis_skill_cooccurrence ORDER BY pair_count DESC LIMIT 20;
SELECT skill, skill_count
FROM analysis_skill_frequency ORDER BY skill_count DESC LIMIT 20;
"
```

## 验收标准

```text
clean_jobs_count 接近或等于 20000，预期 20000
analysis_run_summary.total_rows = 20000
analysis_salary_distribution.sum(job_count) = clean_jobs_count
analysis_data_quality_summary 非空，预期 10 行
analysis_salary_distribution 非空，预期 6 个 bucket
analysis_city_category_matrix 非空
analysis_skill_cooccurrence 非空
DataX 读写失败总数 = 0
```

## 正式 MySQL 验证结果

总控确认大数据对话提交的 MySQL 查询结果如下：

```text
clean_jobs_count = 20000
salary_distribution_total = 20000

analysis_run_summary:
total_rows = 20000
distinct_job_ids = 20000
salary_record_count = 16726
ai_related_count = 6698
llm_related_count = 2413
fresh_graduate_friendly_count = 4403
column_count = 34
input_path = hdfs:///job-insight/clean/v1/jobs_jsonl
output_path = hdfs:///job-insight/analysis/v1
synced_at = 2026-06-28 08:27:01
```

一致性结论：

```text
clean_jobs_count = analysis_run_summary.total_rows = analysis_salary_distribution.sum(job_count) = 20000
```

总控结论：

- 2 万正式大数据链路已通过。
- Spark 分析口径已从 550 小样例切换为 2 万正式样本。
- DataX clean_jobs 列越界 / 脏数据问题已解决，本次 MySQL 查询结果正常。
- 可以通知前端和报告对话基于 2 万正式数据进入联调、截图和报告整理。

## 注意事项

- Git 仓库不提交 raw SQLite 和 `data/clean/` 下完整 clean 数据。
- 本次课程提交包只附带 1000 条随机 raw SQLite 样本，不附带完整 2 万 raw SQLite 和 clean 大文件。
- 不提交 `crawler/` 爬虫源码。
- 不提交 `.env`、密码、token、cookie。
- 不提交 `runtime/datax/jobs/` 下的运行时 DataX JSON，因为其中包含 MySQL 密码。
- Hadoop / Flume / Spark / DataX 命令只在 CentOS7 VM 执行。

## 是否可以通知前端/报告进入正式截图阶段

可以。MariaDB `clean_jobs` 与 `analysis_run_summary.total_rows` 已切换到 2 万口径，前端和报告可以基于当前 master MariaDB 正式数据进入截图、报告结论整理和答辩材料准备。
