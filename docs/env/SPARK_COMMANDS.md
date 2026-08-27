# Spark 命令说明

状态：Spark 读取 HDFS clean JSONL 与聚合分析 v1 已跑通，当前正式口径为 2 万混合岗位样本。

## 执行位置

```text
Run in CentOS7 VM:
```

## 已确认环境

- Spark 安装路径：`/usr/local/spark`
- Scala / Java 版本：`/usr/local/jdk1.8.0_361`
- HDFS 输入路径：`hdfs:///job-insight/clean/v1/jobs_jsonl`
- HDFS 输出路径：`hdfs:///job-insight/analysis/v1`
- HDFS 表格式输出路径：`hdfs:///job-insight/analysis_tabular/v1`
- HDFS clean 明细表格式输出路径：`hdfs:///job-insight/clean_tabular/v1`
- VM 项目路径：`/home/hadoop/job-insight`
- 默认提交模式：`yarn`

## 已完成的读取验证

```text
Run in CentOS7 VM:
/usr/local/spark/bin/spark-shell
```

```scala
val df = spark.read.json("hdfs:///job-insight/clean/v1/jobs_jsonl")
df.count()
df.printSchema()
df.select("job_id", "job_title", "job_category", "city", "salary_avg", "skills").show(5, false)
```

验证结果：

- `df.count()` 输出 `20000`。
- Spark 识别出 `34` 个字段。
- `skills` 为 `array<string>`，没有被 CSV 压平成字符串。

## 当前分析结果摘要

- `total_rows = 20000`
- `distinct_job_ids = 20000`
- `salary_record_count = 16726`
- `ai_related_count = 6698`
- `llm_related_count = 2413`
- `fresh_graduate_friendly_count = 4403`
- JSON 指标目录已生成：`/job-insight/analysis/v1`
- CSV 表格式指标目录已生成：`/job-insight/analysis_tabular/v1`
- clean 明细表格式目录已生成：`/job-insight/clean_tabular/v1`

## 最小聚合脚本

脚本：

```text
spark-analysis/src/main/python/job_insight_min_metrics.py
scripts/spark/run_min_metrics.sh
```

当前输出指标目录：

```text
hdfs:///job-insight/analysis/v1/run_summary
hdfs:///job-insight/analysis/v1/job_category_summary
hdfs:///job-insight/analysis/v1/city_salary_summary
hdfs:///job-insight/analysis/v1/education_summary
hdfs:///job-insight/analysis/v1/experience_summary
hdfs:///job-insight/analysis/v1/source_summary
hdfs:///job-insight/analysis/v1/skill_frequency
hdfs:///job-insight/analysis/v1/data_quality_summary
hdfs:///job-insight/analysis/v1/salary_distribution
hdfs:///job-insight/analysis/v1/city_category_matrix
hdfs:///job-insight/analysis/v1/skill_cooccurrence
```

clean 明细表格式输出：

```text
hdfs:///job-insight/clean_tabular/v1/clean_jobs
```

## 运行最小聚合

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
bash scripts/spark/run_min_metrics.sh
```

等价的显式命令：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
/usr/local/spark/bin/spark-submit \
  --master yarn \
  --deploy-mode client \
  spark-analysis/src/main/python/job_insight_min_metrics.py \
  --input hdfs:///job-insight/clean/v1/jobs_jsonl \
  --output hdfs:///job-insight/analysis/v1 \
  --tabular-output hdfs:///job-insight/analysis_tabular/v1 \
  --clean-tabular-output hdfs:///job-insight/clean_tabular/v1 \
  --mode overwrite \
  --top-skills 100 \
  --min-cooccurrence 2
```

如果 YARN 暂时不可用，可先切到单机验证：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
SPARK_MASTER=local[*] bash scripts/spark/run_min_metrics.sh
```

## 预期结果与校验

查看输出目录：

```text
Run in CentOS7 VM:
hdfs dfs -ls /job-insight/analysis/v1
hdfs dfs -ls /job-insight/analysis/v1/job_category_summary
hdfs dfs -ls /job-insight/analysis/v1/skill_frequency
hdfs dfs -ls /job-insight/analysis/v1/data_quality_summary
hdfs dfs -ls /job-insight/analysis/v1/skill_cooccurrence
hdfs dfs -ls /job-insight/clean_tabular/v1/clean_jobs
```

抽样查看：

```text
Run in CentOS7 VM:
hdfs dfs -cat /job-insight/analysis/v1/run_summary/part-*.json
hdfs dfs -cat /job-insight/analysis/v1/job_category_summary/part-*.json | head -n 10
hdfs dfs -cat /job-insight/analysis/v1/city_salary_summary/part-*.json | head -n 10
hdfs dfs -cat /job-insight/analysis/v1/skill_frequency/part-*.json | head -n 20
hdfs dfs -cat /job-insight/analysis_tabular/v1/data_quality_summary/part-* | head -n 20
hdfs dfs -cat /job-insight/analysis_tabular/v1/salary_distribution/part-* | head -n 20
hdfs dfs -cat /job-insight/analysis_tabular/v1/skill_cooccurrence/part-* | head -n 20
hdfs dfs -cat /job-insight/clean_tabular/v1/clean_jobs/part-* | wc -l
```

预期：

- `run_summary` 中 `total_rows` 为 `20000`。
- `analysis_tabular/v1/run_summary` 第一行为 CSV 表头，第二行数据应包含 `20000,20000,16726,6698,2413,4403,34`。
- `job_category_summary` 能看到 `llm_aigc`、`ai_algorithm`、`data_bigdata` 等类别统计。
- `skill_frequency` 能看到 `FPGA`、`SQL`、`Spark`、`Python` 等技能词，具体取决于样例数据。
- `data_quality_summary` 能看到 total_rows、duplicate_count、salary_parse_success_rate 等指标。
- `salary_distribution` 能看到 0-10k、10-20k、20-30k、30-50k、50k+、unknown 等薪资桶，并输出 `bucket_order` 与 `fresh_graduate_friendly_count`。
- `skill_cooccurrence` 能看到技能组合及共同出现次数。
- `clean_tabular/v1/clean_jobs` 行数应为 `20001`，其中 1 行表头 + 20000 行数据。

## 常见问题

- 如果 `spark-submit` 报 `YARN` 相关错误，先确认 Hadoop/YARN 已启动；也可以临时把 `--master yarn` 改成 `--master local[*]` 做单机验证。
- 如果你只是想先验证脚本逻辑，`SPARK_MASTER=local[*]` 就够了。
- 如果输出目录已有旧数据，脚本默认 `MODE=overwrite` 会覆盖 `/job-insight/analysis/v1` 下同名指标目录。
- 如果 `run_summary.total_rows` 不是 `20000`，优先检查 HDFS clean 目录是否重复写入了同一份 JSONL，或旧小样例文件是否仍残留在同一目录。
