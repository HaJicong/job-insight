# Hadoop / HDFS 命令说明

状态：clean JSONL 入场基础版。本文件保留 `hdfs dfs -put` 方案作为手动兜底；当前正式主链路采用 Flume 入场，见 `docs/env/FLUME_COMMANDS.md`。

## 输入数据

- 主输入：`data/clean/clean_jobs_mixed_20000.jsonl`
- 备用检查：`data/clean/clean_jobs_mixed_20000.csv`
- 主链路格式：JSONL
- 当前正式规模：实际 20000 条、34 字段，字段以 `docs/data/CLEAN_SCHEMA.md` 为准。

JSONL 是后续 Spark 主输入，因为 `skills` 在 JSONL 中保留为数组结构，后续可直接用 `spark.read.json(...)` 读取。CSV 只用于人工查看、简单核对或临时调试，不作为 HDFS 主链路输入。

## 执行环境

Windows 本机只负责检查本地文件、复制文件到 CentOS7 VM：

```text
Run in Windows PowerShell:
```

CentOS7 VM 负责 Hadoop / HDFS 命令：

```text
Run in CentOS7 VM:
```

不要在 Windows 直接执行 `hdfs dfs`，也不要在文档或脚本中写入真实密码。

## HDFS 目录规划

稳定项目根目录：

```text
/job-insight
```

本阶段创建的 HDFS 目录：

```text
/job-insight/clean/v1/jobs_jsonl
/job-insight/archive
/job-insight/tmp
```

基础版稳定 clean 明细输入文件：

```text
/job-insight/clean/v1/jobs_jsonl/clean_jobs_mixed_20000.jsonl
```

后续 Spark 可直接读取：

```text
hdfs:///job-insight/clean/v1/jobs_jsonl/clean_jobs_mixed_20000.jsonl
```

如果使用 Flume 加分版，HDFS sink 会生成分片文件，后续 Spark 应读取目录：

```text
hdfs:///job-insight/clean/v1/jobs_jsonl
```

不要把基础版 `hdfs dfs -put` 和 Flume 加分版同时写入同一个目录，否则会重复统计同一份 clean 数据。

## 前置条件

需要先由你在 CentOS7 VM 中确认：

- VM 登录用户：`hadoop`
- VM 主机或 IP：`<VM_IP>`（按你的 VMware NAT/Host-Only 网络配置填写）
- VM 中项目路径：`/home/hadoop/job-insight`
- Hadoop 安装路径：`/usr/local/hadoop`
- HDFS 是否已启动：NameNode、DataNode 正常运行
- `hdfs dfs -ls /` 是否可执行

如果还没有确认真实路径，先不要替换仓库脚本里的 TODO 占位。

## 方案一：scp 同步到 VM

适合 Windows 已能通过 SSH 登录 CentOS7 VM 的情况。

```text
Run in Windows PowerShell:
$VmUser = "hadoop"
$VmHost = "<VM_IP>"
$VmProjectRoot = "/home/hadoop/job-insight"
$LocalProjectRoot = "G:\Projection\BigData\大二下实训\job-insight"
ssh "$VmUser@$VmHost" "mkdir -p '$VmProjectRoot/data/clean'"
scp "$LocalProjectRoot\data\clean\clean_jobs_mixed_20000.jsonl" "$VmUser@$VmHost`:$VmProjectRoot/data/clean/"
```

也可以使用模板脚本：

```text
Run in Windows PowerShell:
.\scripts\vm\sync_clean_jobs_to_vm.example.ps1
```

脚本使用 `<VM_IP>` 占位符，执行前请在 `scripts/vm/sync_clean_jobs_to_vm.example.ps1` 中替换为你的 VM IP（默认 `/home/hadoop/job-insight`）。如果你的本机 SSH 免密没有配置，执行时按提示输入 VM 用户密码即可。

## 方案二：WinSCP 手动同步

适合你更习惯图形界面传文件的情况。

```text
Run in Windows PowerShell:
notepad .\scripts\vm\sync_clean_jobs_to_vm.example.ps1
```

WinSCP 操作：

1. 打开 WinSCP，连接 `hadoop@<VM_IP>`。
2. 在 VM 中创建目录：`/home/hadoop/job-insight/data/clean/`。
3. 从 Windows 上传：`G:\Projection\BigData\大二下实训\job-insight\data\clean\clean_jobs_mixed_20000.jsonl`。
4. CSV 可选上传，仅用于人工查看，不作为主链路输入。

## 方案三：手动复制或共享目录

适合暂时没有 SSH / WinSCP 的情况。可以通过 VMware 共享目录、U 盘或手动复制把 JSONL 放入 VM：

```text
/home/hadoop/job-insight/data/clean/clean_jobs_mixed_20000.jsonl
```

不建议长期依赖 VMware 共享目录直接运行 Hadoop/Spark 任务；本阶段只把它作为临时文件搬运方式。

## Windows 本地检查

上传到 VM 前先检查本地文件存在和行数：

```text
Run in Windows PowerShell:
Get-Item -LiteralPath "G:\Projection\BigData\大二下实训\job-insight\data\clean\clean_jobs_mixed_20000.jsonl"
(Get-Content -LiteralPath "G:\Projection\BigData\大二下实训\job-insight\data\clean\clean_jobs_mixed_20000.jsonl" | Measure-Object -Line).Lines
```

预期结果：

- 文件存在。
- 行数为 `20000`。

## VM 本地检查

文件同步到 VM 后检查：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
ls -lh data/clean/clean_jobs_mixed_20000.jsonl
wc -l data/clean/clean_jobs_mixed_20000.jsonl
head -n 2 data/clean/clean_jobs_mixed_20000.jsonl
```

预期结果：

- `ls -lh` 能看到 JSONL 文件。
- `wc -l` 输出 `20000`。
- `head -n 2` 能看到两行 JSON 对象。

## HDFS 上传脚本

模板脚本：

```text
scripts/hadoop/upload_clean_jobs_jsonl_to_hdfs.sh
```

运行前先替换或通过环境变量覆盖：

- `LOCAL_PROJECT_ROOT=/home/hadoop/job-insight`
- `LOCAL_CLEAN_FILE=/home/hadoop/job-insight/data/clean/clean_jobs_mixed_20000.jsonl`
- `HDFS_PROJECT_ROOT=/job-insight`

首次上传：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
bash scripts/hadoop/upload_clean_jobs_jsonl_to_hdfs.sh
```

如果脚本从 Windows 复制到 VM 后出现 `$'\r': command not found`、`bad interpreter` 或 `set: pipefail\r` 之类报错，先修正换行：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
sed -i 's/\r$//' scripts/hadoop/upload_clean_jobs_jsonl_to_hdfs.sh
```

如果不想改脚本，可以用环境变量覆盖 TODO：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
LOCAL_PROJECT_ROOT="/home/hadoop/job-insight" \
HDFS_PROJECT_ROOT="/job-insight" \
bash scripts/hadoop/upload_clean_jobs_jsonl_to_hdfs.sh
```

## 手动 HDFS 命令

如果暂时不运行脚本，也可以手动执行：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
hdfs dfs -mkdir -p /job-insight/clean/v1/jobs_jsonl /job-insight/archive /job-insight/tmp
hdfs dfs -put data/clean/clean_jobs_mixed_20000.jsonl /job-insight/clean/v1/jobs_jsonl/
hdfs dfs -ls /job-insight/clean/v1/jobs_jsonl
hdfs dfs -du -h /job-insight/clean/v1/jobs_jsonl/clean_jobs_mixed_20000.jsonl
hdfs dfs -cat /job-insight/clean/v1/jobs_jsonl/clean_jobs_mixed_20000.jsonl | wc -l
hdfs dfs -cat /job-insight/clean/v1/jobs_jsonl/clean_jobs_mixed_20000.jsonl | head -n 2
```

预期结果：

- HDFS 目录创建成功。
- HDFS 中出现 `clean_jobs_mixed_20000.jsonl`。
- 行数为 `20000`。
- 抽样内容是 JSON 对象，不是 CSV 行。

## 覆盖旧测试数据

默认不覆盖 HDFS 中已存在的文件，避免误删有效数据。确认只是旧测试文件时，使用脚本的 `OVERWRITE=1`：

```text
Run in CentOS7 VM:
cd /home/hadoop/job-insight
OVERWRITE=1 bash scripts/hadoop/upload_clean_jobs_jsonl_to_hdfs.sh
```

也可以手动删除单个旧测试文件：

```text
Run in CentOS7 VM:
hdfs dfs -rm -f /job-insight/clean/v1/jobs_jsonl/clean_jobs_mixed_20000.jsonl
```

不要使用 `hdfs dfs -rm -r /job-insight` 这类大范围删除命令，除非总控明确确认。

## HDFS 校验命令

目录和文件：

```text
Run in CentOS7 VM:
hdfs dfs -ls /job-insight
hdfs dfs -ls /job-insight/clean/v1/jobs_jsonl
hdfs dfs -du -h /job-insight/clean/v1/jobs_jsonl/clean_jobs_mixed_20000.jsonl
```

行数和抽样：

```text
Run in CentOS7 VM:
hdfs dfs -cat /job-insight/clean/v1/jobs_jsonl/clean_jobs_mixed_20000.jsonl | wc -l
hdfs dfs -cat /job-insight/clean/v1/jobs_jsonl/clean_jobs_mixed_20000.jsonl | head -n 2
```

HDFS 统计：

```text
Run in CentOS7 VM:
hdfs dfs -count /job-insight/clean/v1/jobs_jsonl
```

## 报错时请贴回

如果同步或上传失败，请贴回以下信息：

```text
Run in CentOS7 VM:
hostname
whoami
pwd
ls -lh /home/hadoop/job-insight/data/clean
hdfs version
hdfs dfs -ls /
hdfs dfs -ls /job-insight
jps
```

如果是 scp / SSH 失败，请贴回：

```text
Run in Windows PowerShell:
ssh hadoop@<VM_IP> "hostname; whoami; pwd"
scp -v "<本地路径>/job-insight/data/clean/clean_jobs_mixed_20000.jsonl" hadoop@<VM_IP>:/home/hadoop/job-insight/data/clean/
```

注意贴日志时不要包含真实密码、私钥内容或敏感 Token。
