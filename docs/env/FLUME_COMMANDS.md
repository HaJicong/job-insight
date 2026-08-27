# Flume 命令说明

状态：clean JSONL 入场链路已验证通过，当前正式口径为 2 万混合岗位样本。本阶段采用：

```text
VM 本地 clean JSONL -> Flume spooldir source -> HDFS sink -> HDFS
```

Flume 只负责将 VM 本地 clean JSONL 采集到 HDFS；后续 Spark、DataX、后端和前端步骤分别见对应文档。

## 主链路输入

- VM 本地输入：`/home/hadoop/job-insight/data/clean/clean_jobs_mixed_20000.jsonl`
- 数据格式：JSONL
- 当前正式规模：20000 条、34 字段
- CSV 版本仅用于人工查看或备用调试，不进入 Flume 主链路。

## HDFS 输出目录

Flume HDFS sink 会生成分片文件，所以后续 Spark 应读取目录，而不是依赖固定文件名：

```text
/job-insight/clean/v1/jobs_jsonl
```

后续 Spark 读取建议：

```text
hdfs:///job-insight/clean/v1/jobs_jsonl
```

不要同时把同一份 JSONL 用 `hdfs dfs -put` 和 Flume 写入同一个目录，否则后续统计会重复。

## 执行位置

所有 Flume、HDFS 命令都在 CentOS7 VM 执行：

```text
Run in CentOS7 VM:
```

Windows 只负责把 clean JSONL 先同步到 VM，参考 `docs/env/HADOOP_COMMANDS.md` 中的 scp / WinSCP / 手动复制方案。

## 需要确认

- Flume 安装路径：`/opt/module/flume`
- VM 中项目路径：`/home/hadoop/job-insight`
- Hadoop / HDFS 已启动，`hdfs dfs -ls /` 可执行
- VM 本地 clean JSONL 已存在：`/home/hadoop/job-insight/data/clean/clean_jobs_mixed_20000.jsonl`

## 脚本文件

- Flume 配置模板：`scripts/flume/clean_jobs_spooldir_to_hdfs.conf.template`
- 启动 Flume agent：`scripts/flume/run_clean_jobs_flume_agent.sh`
- 投递 JSONL 到 spooldir：`scripts/flume/stage_clean_jobs_for_flume.sh`

脚本里的路径、Flume 安装位置都使用 TODO 或环境变量，不写真实密码。

## Step 1：准备 VM 本地 clean 文件

先确认 Windows 的 clean JSONL 已同步到 VM：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
ls -lh data/clean/clean_jobs_mixed_20000.jsonl
wc -l data/clean/clean_jobs_mixed_20000.jsonl
head -n 2 data/clean/clean_jobs_mixed_20000.jsonl
```

预期结果：

- `wc -l` 输出 `20000`。
- `head -n 2` 输出两行 JSON 对象。

## Step 2：启动 Flume agent

正式 2 万联调前，先确认并清理旧的小样例 HDFS 输出，避免 Spark 重复统计：

```text
Run in CentOS7 VM:
hdfs dfs -ls /job-insight/clean/v1/jobs_jsonl
hdfs dfs -rm -f /job-insight/clean/v1/jobs_jsonl/clean_jobs*.jsonl*
```

开一个 CentOS7 VM 终端，启动 Flume agent。这个终端需要保持运行：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
LOCAL_PROJECT_ROOT="/home/hadoop/job-insight" \
FLUME_HOME="/opt/module/flume" \
HDFS_CLEAN_DIR="hdfs:///job-insight/clean/v1/jobs_jsonl" \
bash scripts/flume/run_clean_jobs_flume_agent.sh
```

脚本会创建：

```text
/home/hadoop/job-insight/runtime/flume/spool/clean_jobs
/home/hadoop/job-insight/runtime/flume/tracker/clean_jobs
/home/hadoop/job-insight/runtime/flume/checkpoint/clean_jobs
/home/hadoop/job-insight/runtime/flume/data/clean_jobs
```

并创建 HDFS 目录：

```text
/job-insight/clean/v1/jobs_jsonl
/job-insight/archive
/job-insight/tmp
```

如果脚本从 Windows 复制到 VM 后出现 `$'\r': command not found`、`bad interpreter` 或 `set: pipefail\r`，先修正换行：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
sed -i 's/\r$//' scripts/flume/*.sh
```

## Step 3：投递 JSONL 到 spooldir

另开一个 CentOS7 VM 终端，把本地 clean JSONL 原子投递到 spooldir：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
LOCAL_PROJECT_ROOT="/home/hadoop/job-insight" \
bash scripts/flume/stage_clean_jobs_for_flume.sh
```

这个脚本会先复制为隐藏临时文件，再 `mv` 成正式 `.jsonl` 文件，避免 Flume 读到正在写入的半截文件。

Flume 成功消费后，spooldir 中的文件一般会被重命名为：

```text
clean_jobs_mixed_20000_<RUN_ID>.jsonl.COMPLETED
```

## Step 4：观察 Flume 日志

在运行 Flume agent 的终端中观察是否出现 HDFS 写入、roll file、close file 等日志。

也可以检查 VM 本地 spooldir：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
ls -lh runtime/flume/spool/clean_jobs
```

预期结果：

- 原始 `.jsonl` 被 Flume 消费后追加 `.COMPLETED` 后缀。
- 没有新的 `.tmp` 临时文件残留。

## Step 5：HDFS 校验

检查 HDFS 输出目录：

```text
Run in CentOS7 VM:
hdfs dfs -ls /job-insight/clean/v1/jobs_jsonl
hdfs dfs -du -h /job-insight/clean/v1/jobs_jsonl
hdfs dfs -cat /job-insight/clean/v1/jobs_jsonl/* | wc -l
hdfs dfs -cat /job-insight/clean/v1/jobs_jsonl/* | head -n 2
```

预期结果：

- HDFS 目录中出现 `clean_jobs*.jsonl` 或正在写入时的 `.tmp` 文件。
- Flume roll 完成后不应只剩 `.tmp`。
- `hdfs dfs -cat ... | wc -l` 输出 `20000`。
- 抽样内容是 JSON 对象，不是 CSV 行。

已验证结果：

```text
正式 2 万联调应输出 `clean_jobs*.jsonl` 分片，`wc -l = 20000`。
```

如果行数大于 20000，通常表示同一份数据被重复投递，或旧 550 小样例仍留在同一目录。

## 旧测试数据清理

只在确认是旧测试数据时清理 Flume 输出文件：

```text
Run in CentOS7 VM:
hdfs dfs -rm -f /job-insight/clean/v1/jobs_jsonl/clean_jobs*.jsonl*
```

清理本地 spooldir 中旧的已完成测试文件：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
rm -f runtime/flume/spool/clean_jobs/clean_jobs_mixed_20000_*.jsonl.COMPLETED
```

不要删除 `runtime/flume/checkpoint` 和 `runtime/flume/data`，除非你确认 Flume agent 已停止且只是重置测试环境。

## 常见问题

- `ERROR: flume-ng not executable`：检查 `FLUME_HOME` 是否指向 Flume 安装目录，例如 `.../apache-flume-...`。
- HDFS 目录没有输出：确认 Flume agent 仍在运行，spooldir 文件是否已经变成 `.COMPLETED`。
- HDFS 只有 `.tmp`：等待 `hdfs.rollInterval=30` 完成滚动，或停止 Flume agent 后再检查。
- 行数超过 20000：清理旧测试 HDFS 输出后重新投递，避免重复统计。
- Guava 冲突：检查 Flume `lib/` 中 Guava 与 Hadoop 依赖版本兼容性。

## 报错时请贴回

```text
Run in CentOS7 VM:
hostname
whoami
pwd
echo $FLUME_HOME
ls -lh /home/hadoop/job-insight/data/clean
ls -lh /home/hadoop/job-insight/runtime/flume/spool/clean_jobs
hdfs dfs -ls /
hdfs dfs -ls /job-insight/clean/v1/jobs_jsonl
jps
```

Flume agent 终端中从启动到报错的日志也需要贴回，尤其是包含 `ERROR`、`Exception`、`Caused by` 的部分。
