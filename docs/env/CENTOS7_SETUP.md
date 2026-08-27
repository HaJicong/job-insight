# CentOS7 大数据环境说明

状态：已确认集群主机 IP、常用安装目录、VM 项目路径和 master 本机 MySQL / MariaDB。

## 执行环境

所有 Hadoop、HDFS、Flume、Spark、DataX 命令默认在 CentOS7 VM 执行。

```text
Run in CentOS7 VM:
<command>
```

Windows 本机只负责开发、文档、代码编辑和小样例联调。

```text
Run in Windows PowerShell:
<command>
```

## Windows 项目路径

当前 Windows 本机项目根目录是：

```text
G:\Projection\BigData\大二下实训\job-insight
```

父目录 `G:\Projection\BigData\大二下实训` 只放实训材料和项目外层文件，不作为 Git 仓库或子工作树派生入口。

## 已确认的集群信息

| 角色 | IP | 备注 |
| --- | --- | --- |
| master | `<VM_IP>` | 主节点，后续大数据命令优先在这里验证 |
| slave1 | `<SLAVE1_IP>` | 从节点 |
| slave2 | `<SLAVE2_IP>` | 从节点 |

VM 本地项目根目录：

```text
/home/hadoop/job-insight
```

| 路径 | 组件 |
| --- | --- |
| `/opt/module/flume` | Flume |
| `/opt/module/datax` | DataX |
| `/usr/local/hadoop` | Hadoop |
| `/usr/local/spark` | Spark |
| `/usr/local/kafka` | Kafka |
| `/usr/local/phoenix` | Phoenix |
| `/usr/local/sqoop` | Sqoop |
| `/usr/local/jdk1.8.0_361` | JDK |
| `/usr/local/zookeeper-3.8.0` | ZooKeeper |

## 需要确认

- Windows 与 CentOS7 代码同步方式：TODO

## 已验证链路

```text
Windows clean JSONL
  -> master 本地 /home/hadoop/job-insight/data/clean
  -> Flume spooldir
  -> HDFS /job-insight/clean/v1/jobs_jsonl
  -> Spark 指标分析
  -> HDFS /job-insight/analysis/v1 和 /job-insight/analysis_tabular/v1
  -> DataX
  -> master MariaDB job_insight 指标表
```

master 本机数据库：

```text
127.0.0.1:3306/job_insight
```

## 建议

- 不建议长期依赖 VMware 共享文件夹直接运行 Spark 或 Hadoop 任务。
- 推荐使用 Git、scp 或 WinSCP 同步代码和数据。
- 先用小样例验证命令，再扩展到完整数据。
