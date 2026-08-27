# DataX 命令说明

状态：DataX 同步 Spark 表格式指标和 clean_jobs 明细到 master MariaDB 已验证通过，当前正式口径为 2 万混合岗位样本。Spark 的表格式输出位于 `analysis_tabular/v1` 和 `clean_tabular/v1` 下。

## 执行位置

```text
Run in CentOS7 VM:
```

## 已确认环境

- DataX 安装路径：`/opt/module/datax`
- MySQL / MariaDB 部署位置：master 本机
- MySQL / MariaDB 版本：`10.11.9-MariaDB`
- MySQL 用户：`root`
- MySQL 地址：`127.0.0.1:3306`
- 目标库名：`job_insight`
- HDFS 分析结果路径：`hdfs:///job-insight/analysis_tabular/v1`
- HDFS clean 明细表格式路径：`hdfs:///job-insight/clean_tabular/v1`
- DataX job JSON 运行时生成路径：`/home/hadoop/job-insight/runtime/datax/jobs/analysis_v1`

## 文件说明

```text
scripts/datax/create_analysis_tables.sql
scripts/datax/generate_analysis_jobs.py
scripts/datax/run_analysis_to_mysql.sh
```

`create_analysis_tables.sql` 用于创建 `clean_jobs` 明细表和 11 张分析指标表：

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

## Step 1：确认 Spark 表格式输出存在

```text
Run in CentOS7 VM:
hdfs dfs -ls /job-insight/analysis_tabular/v1
hdfs dfs -cat /job-insight/analysis_tabular/v1/run_summary/part-* | head
hdfs dfs -ls /job-insight/clean_tabular/v1/clean_jobs
hdfs dfs -cat /job-insight/clean_tabular/v1/clean_jobs/part-* | wc -l
```

预期能看到 CSV 表头和 `20000,20000,16726,6698,2413,4403,34,...`。
`clean_jobs` 表格式输出预期为 `20001` 行：1 行表头 + 20000 行数据。

## Step 2：创建 MariaDB 指标表

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
mysql -uroot -p < scripts/datax/create_analysis_tables.sql
```

验证表已创建：

```text
Run in CentOS7 VM:
mysql -uroot -p -D job_insight -e "show tables;"
```

## Step 3：运行 DataX 同步

不要把密码写进仓库文件，只在当前 VM shell 设置环境变量：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
export MYSQL_PASSWORD='TODO_YOUR_LOCAL_PASSWORD'
bash scripts/datax/run_analysis_to_mysql.sh
unset MYSQL_PASSWORD
```

如果你的 HDFS NameNode 地址不是 `hdfs://master:9000`，运行时覆盖：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
export MYSQL_PASSWORD='TODO_YOUR_LOCAL_PASSWORD'
HDFS_DEFAULT_FS='hdfs://TODO_NAMENODE_HOST:TODO_PORT' bash scripts/datax/run_analysis_to_mysql.sh
unset MYSQL_PASSWORD
```

## Step 4：验证入库结果

```text
Run in CentOS7 VM:
mysql -uroot -p -D job_insight -e "select * from analysis_run_summary;"
mysql -uroot -p -D job_insight -e "select count(*) from clean_jobs;"
mysql -uroot -p -D job_insight -e "select job_category, job_count, salary_avg_mean from analysis_job_category_summary order by job_count desc;"
mysql -uroot -p -D job_insight -e "select city, job_count, salary_avg_mean from analysis_city_salary_summary order by job_count desc limit 10;"
mysql -uroot -p -D job_insight -e "select skill, skill_count from analysis_skill_frequency order by skill_count desc limit 20;"
mysql -uroot -p -D job_insight -e "select * from analysis_data_quality_summary order by metric_name;"
mysql -uroot -p -D job_insight -e "select salary_bucket, bucket_order, job_count, ai_related_count, llm_related_count, fresh_graduate_friendly_count from analysis_salary_distribution order by bucket_order;"
mysql -uroot -p -D job_insight -e "select sum(job_count) from analysis_salary_distribution;"
mysql -uroot -p -D job_insight -e "select province, city, job_category, job_count from analysis_city_category_matrix order by job_count desc limit 10;"
mysql -uroot -p -D job_insight -e "select skill_a, skill_b, pair_count from analysis_skill_cooccurrence order by pair_count desc limit 20;"
```

预期结果：

- `analysis_run_summary.total_rows = 20000`
- `clean_jobs` 为 `20000` 行。
- `analysis_salary_distribution.sum(job_count) = clean_jobs` 行数，`bucket_order` 按 1、2、3、4、5、99 排序。
- 11 张指标表都有数据，其中技能共现表可能受 `MIN_COOCCURRENCE` 阈值影响。
- DataX 日志中没有 `ERROR`、`Exception` 或脏数据超限。

已验证结果：

```text
clean_jobs_count = 20000
analysis_run_summary.total_rows = 20000
analysis_salary_distribution.sum(job_count) = 20000
读写失败总数: 0
Done. Synced analysis tables into 127.0.0.1:3306/job_insight
```

`analysis_run_summary` 已查到：

```text
total_rows = 20000
distinct_job_ids = 20000
salary_record_count = 16726
ai_related_count = 6698
llm_related_count = 2413
fresh_graduate_friendly_count = 4403
column_count = 34
```

`analysis_skill_frequency`、`analysis_skill_cooccurrence`、`analysis_city_category_matrix` 等表已可查询，供前端分析中心、对比分析和智能问答使用。

## 单独生成 DataX job

只生成 job JSON，不执行同步：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
export MYSQL_PASSWORD='TODO_YOUR_LOCAL_PASSWORD'
python3 scripts/datax/generate_analysis_jobs.py
unset MYSQL_PASSWORD
ls -lh runtime/datax/jobs/analysis_v1
```

## 注意

- 不要在仓库中提交真实数据库密码。
- DataX JSON 中的敏感信息后续应使用模板或本地配置替换。
- 运行时生成的 `runtime/datax/jobs/analysis_v1/*.json` 会包含当前 shell 中的 MySQL 密码，不要提交。
- `scripts/datax/create_analysis_tables.sql` 已与全局 `sql/schema.sql` 的分析表结构保持一致。
- `clean_jobs` 的 `skills` 字段由 Spark 输出为分号拼接字符串，符合全局 `sql/schema.sql` 中 `TEXT` 字段说明。
- 运行时生成的 DataX job JSON 会包含当前 shell 中的 MySQL 密码，必须留在 `runtime/datax/jobs/`，不要提交。

## clean_jobs 列越界/脏数据处理

如果 DataX 报错类似：

```text
您尝试读取的列越界,源文件该行有 [33] 列,您尝试读取第 [34] 列
脏数据条数检查不通过，限制是[0]条，但实际上捕获了[12]条
```

原因通常是 `clean_jobs` 明细表的长文本字段里残留制表符、换行、双引号，或最后的 `responsibility_text` / `requirement_text` 为空导致 DataX 读 TSV 时列数不足。当前 Spark 导出脚本已将 DataX 明细 TSV 的空值统一写成 `\N`，并清理 tab、换行和双引号；DataX job 也已将 `nullFormat` 设为 `\N`。

修复后需要重新运行 Spark，覆盖旧的 `clean_tabular/v1/clean_jobs`，再重新运行 DataX：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
hdfs dfs -rm -r -f /job-insight/analysis/v1 /job-insight/analysis_tabular/v1 /job-insight/clean_tabular/v1
bash scripts/spark/run_min_metrics.sh
export MYSQL_PASSWORD='TODO_YOUR_LOCAL_PASSWORD'
bash scripts/datax/run_analysis_to_mysql.sh
unset MYSQL_PASSWORD
```

## 报错时请贴回

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
python --version
python3 --version
/opt/module/datax/bin/datax.py --help | head
mysql -uroot -p -e "select version();"
hdfs dfs -ls /job-insight/analysis_tabular/v1
```

如果 DataX 失败，请贴回失败 job 名称和包含 `ERROR`、`Exception`、`Caused by` 的日志片段。
