# 智岗罗盘 JobCompass · Spec-1：Hive 数仓 DDL、ETL SQL 与 Azkaban DAG

> 第 2 轮工程规格之一｜对应 Plan v1.1 的 §3.4、§4、§6、§7｜撰写日期 2026-12-10
>
> 读者：你本人（1 人独立完成）。本文件说明仓库里每个文件做什么、口径怎么算、在虚拟机上按什么顺序运行、跑完贴回什么。**表名、列名、节点名一律以仓库文件为准**；本文与文件不一致时，以文件为准并回头修正本文。
>
> 约定：不写软件安装与环境搭建步骤；凡是没有实际跑通过的环节都标「未验证」。
>
> **Spec-2 落地后的变更**（2026-12-10，本文相应段落已同步）：大模型节点挪到 `dwd_job_detail` 之前，新增 `llm_input` 节点，主 Flow 共 22 个节点；岗位类别改为大模型优先、规则兜底；新增 `stg_llm_category`、`stg_skill_dict`、`seed_skill_l1` 三张表，另有几张表加列。完整清单见 `spec2.md` §3、§9。

---

## 0. 摘要与验证状态

**一句话**：2 万条原始岗位经 DataX 进 HDFS（ORC），在 Hive 里走完 ODS → DIM → DWD → DWS → ADS 五层；中间两处文本处理（jobclean 文本增强、技能社区发现）由 Python 节点经 JSON Lines 交换层完成；最后 34 项质量断言通过后，ADS 与服务用 DWD 表回流云端 MariaDB `ji_ads` 库（影子表 + 一条 `RENAME` 原子切换）。整条链路由 3 条 Azkaban Flow 编排，大模型节点在 Spec-2 落地前由开关 `LLM_ENABLED=0` 跳过，只用规则抽取（R0）。

### 0.1 已在 Agent 侧 mini-Hive 验证的部分

验证环境：Hive 3.1.3 单容器（嵌入式 Metastore、本地文件系统 `JI_FS=local`、Tez local）与 MariaDB 10.6 测试库；数据为旧仓库 600 条均衡样本转成的 550 行夹具（见附录 A）。下表全部为 2026-12-10 实测。

| 环节 | 结果 |
|---|---|
| 从零重建 + 主 Flow 一次跑通 | 清空数仓目录、新开容器，`bin/init_warehouse.sh` 建全部表后，用 `flow_local` 按 `azkaban/jobinsight_main.flow` 跑完整主 Flow（`INGEST_MODE=fixture`、`EXPORT_MODE=json`、`LLM_ENABLED=0`）：全部节点 rc=0，结果与此前逐节点运行一致（即下面各行） |
| 夹具入仓 → `ods_job_raw` | 550 行 |
| `dim_load`（10 个种子 CSV → 11 张 DIM） | 成功 |
| `dwd_job_base` → `dwd_text_enrich`（Python）→ `build_window`（Python）→ `dwd_job_detail` | DWD 550 行，其中境内（`is_overseas = 0`）543 行、境外 7 行；去重 0 行；时间窗 W1 `2025-07～2026-03`、W2 `2026-04～2026-06`，早于起始月的归 WX |
| `dwd_job_skill`（R0 规则抽取 + 别名归一） | 有效技能行（`is_effective = 1`）共 557 条，**含境外岗位**；其中境内口径：有技能的岗位 197 个、这些岗位的技能行合计 555 条、不同技能 153 个；有文本岗位的技能覆盖率约 0.36（旧仓库 2 万条规则覆盖率 44.5%，同一量级） |
| `dws_build` | 5 张 DWS 表全部产出；技能溢价只在两侧薪资样本都达标时给出 |
| 全部 ADS SQL + `skill_community`（Python Louvain） | 18 张 ADS 表中 16 张有数；`ads_new_skill_candidate` 只统计大模型提及、`ads_llm_eval` 由 Spec-2 评测写入，这两张在 Spec-2 前为空；共现边 82 条（ALL 范围 22 条）；`ads_skill_community` 52 行，ALL 范围识别出 3 个技能社区：`Java/MySQL/Spring`、`Python/C/C++`、`JavaScript/Vue/CSS` |
| `dq_check` | 34 项全部通过（夹具阈值见附录 A） |
| `dq_check` 负向测试 | `HV_expect_ods_rows=551 bin/dq_assert.sh` → `ods_rows` 未通过（550 ≠ 551），脚本退出码 1，运行日志记 `fail`；恢复阈值后再跑退出码 0 |
| SQL 与旧 Python 解析一致率 | 薪资、经验、学历、城市均为 1.0（夹具 550 行） |
| 回流端到端（`EXPORT_MODE=json`） | Hive → `exp_*` JSON Lines → 导出包 → MariaDB 10.6 测试库 `load_mariadb load`：28 张表（`ads_llm_eval` 无分区，按设计跳过）；每张表 Hive 行数 = 包内行数 = 影子表行数；一条 `RENAME` 完成切换；`ads_sync_batch` 28 行、`pipeline_run_log` 67 行；中文、日文与长文本无损 |
| 回流与入源库工具（MariaDB 10.6 单独测试） | `sqlite_to_mariadb`：600 行样本库默认取最新版 550 行（zhilian 456 / tencent 94），`--all-versions` 575 行，在 MariaDB 5.5.64 上同样通过；`load_mariadb`：行数不一致拒绝切换、篡改 manifest 拒绝导入、重复导入后上一版留在 `__stg`、`GET_LOCK` 防并发、`runlog` 去重、`ping`；`pull_review` 的 `--cnf` 与 `--from-dir` 两种来源 |
| 校验回流 Flow `jobinsight_review_feedback` | `flow_local` 运行，`dt=latest` 自动解析为 2026-12-14，`REVIEW_FROM_DIR` 指向模拟的 S7 导出目录（一条黑名单：norm_key `c` 屏蔽；一条人工校验：某岗位的 SK0001 Python 判 `rejected`）：全部节点 rc=0，回流 28 张表并原子切换；`dim_skill_alias` 360 → 359，`dim_skill_blocklist` 出现 `c`；`srv_job_skill` 557 → 532 行；ALL 范围技能排行里 SK0030（C）消失；SK0001 岗位数 29 → 28，被判的那一行 `review_status = rejected`、`is_effective = 0` |

以上数字来自夹具运行，只说明 SQL 与脚本能跑通、口径与旧代码一致；**不代表 2 万条真实数据上的结果**。「S7 改别名 / 校验 → 回流 Flow → 图表数字变化」的闭环在 mini 环境跑通，S7 导出文件是按契约模拟的；云端 S7 页面与业务库本身属 Spec-3，未验证。

### 0.2 未验证（只能在虚拟机上验证）

| 环节 | 原因 | 何时验证 |
|---|---|---|
| DataX 入仓（`mysqlreader → hdfswriter ORC`，`datax_render` 渲染）与回流（`hdfsreader → mysqlwriter`，`gen_export --datax` 生成）及其后的 `load_mariadb swap` | Agent 侧没有 DataX 与 HDFS；回流只验证了 `EXPORT_MODE=json` | D2、D8 |
| Azkaban 三条 Flow 的上传与调度（含 `pack_azkaban.sh` 生成的包能否被识别） | Agent 侧没有 Azkaban；本地只用 `flow_local` 按同一份 `.flow` 执行 | D8 |
| SSH 隧道与云端 MariaDB 连通 | Agent 连不上虚拟机与云服务器；Q1 尚未确认 | D1 |
| HDFS 目录权限、Hive 用户与 Azkaban 执行用户一致性 | 同上 | D1 |
| `JI_FS=hdfs` 模式下的 `whio.list_dirs`、`ingest_ods.sh` 的 `datax` 分支、`tunnel_up.sh`、`probe_env.sh` 在真实集群上的输出 | mini 环境只跑 `JI_FS=local` 与 `INGEST_MODE=fixture` | D1–D2 |
| 2 万行规模的运行时间与内存 | 夹具只有 550 行 | D3、D8 |

---

## 1. 仓库目录与文件清单

仓库根目录记为 `$JI_HOME`（虚拟机上建议 `/opt/jobinsight/app`）。各脚本的参数以文件头注释或 `--help` 为准。

```text
README.md                     运行顺序与目录速览，详细说明指向本文（spec1.md）
.gitignore                    排除 conf/jobinsight.env、logs/、run/（以及 __pycache__ 等）
bin/                          入口脚本（所有 Azkaban 节点都只调用这里的脚本）
  env.sh                      公共环境：读取 conf、默认值、ji_dt 批次解析、运行日志、报告块与节点日志函数
  run_hive.sh                 执行一个 HiveQL 文件（自动载入 init.sql 与全部 HV_* 变量）
  run_py.sh                   执行一个 Python 模块（jiwh.*）
  probe_env.sh                D1 环境探测（只读，不安装、不修改），输出 probe_env 报告块
  load_source.sh              D2 一次性：SQLite → master MariaDB job_raw_db（调用 sqlite_to_mariadb，额外参数原样透传）
  init_warehouse.sh           按序执行 warehouse/ddl/ 下全部建表文件（可重复执行），报告表数
  check_env.sh                Flow 第一个节点：快速门禁（见 §5）
  ingest_ods.sh               入仓（INGEST_MODE=datax | fixture），核对源库与 ODS 行数
  dim_load.sh                 上传 dims/*.csv 种子后运行 dim_load.sql
  llm_stage.sh                大模型节点统一入口 <extract|ground|suggest|eval> [dt]；LLM_ENABLED≠1 时记 skip 并退出 0
  dq_assert.sh                运行 dq_check.sql，打印结果，block 未通过时退出码 1
  dq_diff.sh                  一致性断言失败时列出 20 条不一致样例
  tunnel_up.sh                检查或建立 SSH 本地端口转发，并测试 MariaDB 登录
  export_mariadb.sh           ADS 回流（EXPORT_MODE=datax | json，见 §8.2）
  pull_review.sh              拉回云端人工校验与审批结果（经隧道直连，或读 REVIEW_FROM_DIR 下的 S7 导出文件）
  report_and_refresh.sh       同步运行日志、通知后端刷新缓存，最后调用 collect_report
  collect_report.sh           汇总本批运行日志与失败节点日志，供出错时整段贴回（见 §9）
  pack_azkaban.sh             生成 run/jobinsight_azkaban.zip：只含 .project 与 .flow，并把 __JI_HOME__ 换成本机仓库路径
conf/
  jobinsight.env.example      配置模板（复制为 conf/jobinsight.env，后者不入库）
dims/                         种子 CSV（10 个，见 §3.2）
warehouse/
  common/init.sql             会话设置 + 清洗与统计宏（每个 Hive 会话自动载入）
  ddl/00_databases.sql … 70_export_json.sql   建库建表
  dml/ods/ ods_add_partition.sql、ods_pull_review.sql
  dml/dim/ dim_load.sql
  dml/dwd/ dwd_job_base.sql、dwd_job_detail.sql、dwd_job_skill.sql
  dml/dws/ dws_build.sql
  dml/ads/ ads_market.sql、ads_skill.sql、ads_community.sql、ads_emerging.sql、ads_student.sql、ads_llm_eval.sql
  dq/dq_check.sql             34 项断言（§6）
  dq/dq_diff.sql              dq_diff.sh 用的样例查询（薪资、经验、学历、城市各一条）
pipeline/                     Python 包 jiwh（requires-python >= 3.12；依赖 networkx、pymysql、pyyaml；另需旧仓库的 jobclean）
  src/jiwh/whio.py            交换层读写（JI_FS=hdfs 走 hdfs dfs；JI_FS=local 走本地目录）
  src/jiwh/normkey.py         技能 norm_key 规范化（Java 端 Spec-3 用同一组样例核对）
  src/jiwh/nodes/text_enrich.py、build_window.py、skill_community.py   三个 Python 节点
  src/jiwh/tools/export_city_dims.py   一次性：从旧 city.py 字典与地图数据导出 dim_city / dim_city_alias 种子
  src/jiwh/tools/gen_export.py         回流的单一事实来源：由 DDL 生成 MariaDB 镜像、JSON 导出表与逐表 DataX 回流任务
  src/jiwh/tools/datax_render.py       渲染 datax/*.json 模板：批次参数来自 --set，连接信息与口令只从 cnf 读
  src/jiwh/tools/flow_local.py         不经 Azkaban、按 .flow 依赖顺序在本机串行执行（§7.1）
  src/jiwh/tools/load_mariadb.py       回流工具：plan / swap / package / load / ping / runlog（§8.2）
  src/jiwh/tools/sqlite_to_mariadb.py  一次性把 SQLite 导入 master 的 job_raw_db（由 load_source.sh 调用）
  src/jiwh/tools/pull_review.py        从云端业务库或 S7 导出文件拉回校验结果
sql/mariadb/
  ji_ads_mirror.sql           由 gen_export.py 生成：云端 ji_ads 库的镜像表、影子表、同步批次表与运行日志表；文件头注释写明库级授权
  job_raw_db.sql              master 上的源库 job_raw_db.job_raw（RAW 25 字段，兼容 MariaDB 5.5 起），由 sqlite_to_mariadb 自动执行
  review_pull_contract.sql    云端校验/审批三张表的列契约（pull_review 只读这些列）
datax/ingest_job_raw.json     入仓任务模板（不含凭据；由 datax_render 渲染到权限 600 的临时文件，用完即删）
azkaban/                      jobinsight.project 与 3 个 .flow（ji_home 写占位 __JI_HOME__）
dev/minihive/                 只用于 Agent 侧验证（附录 A），虚拟机上不用
```

运行时生成、不入库：`logs/`（运行日志 `pipeline_run_log.tsv` 与节点日志 `nodes/<dt>/<节点>.log`）、`run/`（回流工作目录 `export/<批次>/`、导出包缺省目录 `packages/`、Azkaban 项目包）。

---

## 2. 运行约定

### 2.1 配置与机密

- **配置**：`conf/jobinsight.env`（由 `conf/jobinsight.env.example` 复制，不入库）。只放路径、开关、阈值；口令与密钥一律放在仓库外的 `$JI_SECRET_DIR`（默认 `~/.jobinsight`，目录权限 700、文件 600），配置里只写这些文件的路径。
- **机密文件**（全部在 `$JI_SECRET_DIR`，均不入库、不进 Azkaban 项目包）：

| 文件 | 内容 | 使用者 |
|---|---|---|
| `job_raw_db.cnf` | master 本机 MariaDB 源库的 `[client]` 段 | `load_source.sh`（`sqlite_to_mariadb`）、`ingest_ods.sh`（行数核对与 `datax_render`） |
| `ji_ads.cnf` | 云端 `ji_ads` 回流账号 `ji_loader`（经隧道为 `127.0.0.1:13306`） | `export_mariadb.sh`、`tunnel_up.sh`、`report_and_refresh.sh`（均经 `load_mariadb` 或 `gen_export --datax`） |
| `review.cnf` | 云端业务库只读账号（拉取校验与审批结果） | `pull_review` |
| `tunnel_ed25519` | 云端专用低权限 SSH 账号的私钥 | `tunnel_up.sh` |
| `refresh.token` | 后端内部刷新接口的令牌 | `report_and_refresh.sh`（经 `curl -K` 从进程替换读入，不出现在命令行） |
| `llm.env` | 大模型 API Key（Spec-2） | `llm_stage.sh`：仅 `LLM_ENABLED=1` 时检查权限为 600 后载入本进程环境，不写日志、不进项目包 |

- **主要开关**（缺省值由 `env.sh` 补齐）：`INGEST_MODE`（缺省 `datax` | `fixture`）、`EXPORT_MODE`（缺省 `datax` | `json`）、`LLM_ENABLED`（缺省 `0` | `1`）、`JI_LOCAL_AUTO`（Hive 本地模式，缺省 `true` | `false`）、`JI_ORC_CODEC`（缺省 `ZLIB`，可改 `SNAPPY`）、`JSON_SERDE`（缺省 hcatalog 的 JsonSerDe）。
- **其他配置项**（模板 `conf/jobinsight.env.example` 逐项有注释）：

| 配置 | 作用 |
|---|---|
| `AZKABAN_URL` | `probe_env` 检测 Azkaban Web 的地址（缺省 `http://localhost:8081`），只看 HTTP 状态码 |
| `LLM_PROBE_URL` | 可选；`probe_env` 只测到该地址的 HTTPS 连通性，不带 Key；留空则跳过 |
| `EXPORT_PKG_DIR` | `EXPORT_MODE=json` 时导出包存放目录；`env.sh` 缺省 `$JI_HOME/run/packages`，模板示例 `/data/jobinsight/export` |
| `REVIEW_FROM_DIR` | 设了就让 `pull_review` 读该目录下的 S7 导出文件（降级，不连云端）；不设（模板中为注释）则经隧道用 `REVIEW_CNF` 直连 |
| `HDFS_DEFAULT_FS`、`DATAX_HOME`、`DATAX_PYTHON` | DataX 任务的 defaultFS 与运行入口（入仓、回流共用；`DATAX_PYTHON` 是运行 `datax.py` 的解释器） |
| `SRC_SQLITE`、`SRC_CNF` | D2 一次性入源库：SQLite 文件路径与源库 cnf |
| `TUNNEL_SSH`、`TUNNEL_KEY`、`TUNNEL_MYSQL_PORT`、`TUNNEL_API_PORT` | SSH 隧道：本机 `13306` → 云端 `127.0.0.1:3306`，`18080` → 云端 `127.0.0.1:8080` |
| `REFRESH_URL`、`REFRESH_TOKEN_FILE` | 后端缓存刷新接口与令牌文件；任一为空则跳过刷新 |

### 2.2 `env.sh` 与阈值变量 `HV_*`

- 所有 `bin/*.sh` 第一行 `source bin/env.sh`：读取 `$JI_ENV_FILE`（默认 `conf/jobinsight.env`），补齐默认值，导出变量，定义日志、报告块与节点日志函数，`set -euo pipefail`。
- **批次日期 `ji_dt [dt|latest]`**：按批次工作的脚本都用它确定 `dt`。不传时取 `JI_DT`（再缺省为当天）；传 `latest` 时取 `dwd_job_detail` 已有的最新分区（`JI_FS=local` 读本地目录，否则 `hdfs dfs -ls`），一个分区都没有时报错「先跑主 Flow」；最后校验格式必须是 `YYYY-MM-DD`。
- **单次覆盖**：调用前在命令行给出的 `HV_*` 与 `JI_DT` 优先于配置文件，例如 `HV_min_city_n=30 bin/run_hive.sh warehouse/dml/ads/ads_market.sql`。
- `HV_*` 同时导出给 Python 节点（如 `build_window` 读 `HV_window_start`、`HV_min_window_n`）。

| 变量 | 虚拟机默认值 | 用在哪里 |
|---|---|---|
| `HV_expect_ods_rows` | 20000 | DQ `ods_rows`：ODS 行数必须等于源库行数 |
| `HV_min_salary` / `HV_max_salary` | 1000 / 200000 | 有效月薪区间（元），区间外 `has_salary = 0`、薪资档 `sx` |
| `HV_min_salary_cov` | 0.80 | DQ `salary_coverage`（block） |
| `HV_min_skill_cov` / `HV_skill_cov_severity` | 0.90 / `warn` | DQ `skill_coverage`；只有规则抽取时约 0.45，先 warn，Spec-2 落地后改 `block` |
| `HV_rule_mode` | `all` | 规则抽取结果的采用范围：`all`（无大模型时）/ `trusted`（混合方案 H1，只采信 `rule_trusted = 1` 的词）/ `off` |
| `HV_window_start` / `HV_min_window_n` | 2025-07 / 1500 | 自适应时间窗起始月与每窗最小岗位数 |
| `HV_min_group_n` | 30 | 薪资箱线图分组最小样本 |
| `HV_min_prem_n` | 30 | 技能溢价两侧薪资样本下限 |
| `HV_min_city_n` | 50 | 参与机会指数排名的城市最小岗位数 |
| `HV_min_pair_all` / `HV_min_pair_cat` | 20 / 8 | 共现边最小共现岗位数（全量 / 类别内） |
| `HV_min_profile_n` | 50 | 岗位群目标技能集的最小群样本 |

### 2.3 两个执行器

- `bin/run_hive.sh <相对仓库根的 SQL 文件> [dt]`：用 beeline 执行，`-i warehouse/common/init.sql` 自动载入会话设置与宏；自动传入 `dt`、`wh`（`JI_WH_HIVE`）、`orc_codec`、`local_auto`、`json_serde` 与全部 `HV_*`（去掉前缀）作为 `--hivevar`；额外参数写在 `HIVE_EXTRA_ARGS`（例如切换执行引擎）。
- `bin/run_py.sh <模块> [参数…]`：用 `$JI_VENV/bin/python -m <模块>` 执行。Python 节点自己经 `jiwh.whio` 读写交换目录。

### 2.4 日志与报告块

- **节点日志**：`run_hive.sh` / `run_py.sh` 的完整输出（beeline 或 Python 的标准输出与错误）同时追加到 `$JI_LOG_DIR/nodes/<dt>/<节点>.log`；DataX 的输出也写在这里（口令字段先打码）。`collect_report` 出错时从这里截取。
- **运行日志**：每个节点的 `start` / `done` / `fail`（及 `skip` 等）追加到 `$JI_LOG_DIR/pipeline_run_log.tsv`（`JI_LOG_DIR` 缺省 `$JI_HOME/logs`），列为「时间、dt、节点、事件、详情」；节点名取 `JI_NODE`，没有时为 `manual`。`report_and_refresh` 节点把新增行同步到云端 `ji_ads.pipeline_run_log`（按行哈希去重），S7 调度页读取。
- **报告块**：脚本把需要你贴回对话的内容包在两条分隔线之间：

```text
===== JI-REPORT BEGIN <名称> <时间> =====
…
===== JI-REPORT END <名称> =====
```

贴回时**整段复制两条分隔线之间的内容**（含分隔线）。报告块只含版本、路径、行数、指标与错误摘要，不含口令；不要额外贴 `conf/jobinsight.env` 或 `$JI_SECRET_DIR` 里的任何文件。

---

## 3. 数仓分层与表清单

### 3.1 总体约定

- **6 个库**：`jobinsight_ods`、`jobinsight_dim`、`jobinsight_dwd`、`jobinsight_dws`、`jobinsight_ads` 与交换层 `jobinsight_stg`，库目录都在 `${wh}`（即 `$JI_WH`）下。
- **全部 EXTERNAL + 显式 LOCATION**（`${wh}/<层>/<表>`）：不受 Hive 3 托管表 ACID 默认值影响；DataX 直接按路径读 ORC；误删表不丢数据。
- **分区**：五层表都按批次日期 `dt`（`yyyy-MM-dd`）分区；`ods_llm_extract_raw` 另按 `model` 分区；DIM 是快照型，每批一个分区，保留历史版本用于追溯。
- **存储**：五层 ORC，压缩由 `${hivevar:orc_codec}` 决定（默认 ZLIB）；交换层与 `ods_llm_extract_raw` 是 JSON Lines 文本表（SerDe 类名 `${hivevar:json_serde}`）。
- **规模**：五层 42 张（ODS 5、DIM 11、DWD 3、DWS 5、ADS 18），另有交换层 23 张（JSON 交换 10、种子 10、拉回 3）和降级导出用的 29 张 `exp_*`。
- **回流属性**：要回流的表在 `TBLPROPERTIES` 里写 `ji.export`（MariaDB 表名）、`ji.mysql.pk`（主键）、`ji.mysql.index`（二级索引，`;` 分隔多个索引、`,` 分隔多列）、`ji.mysql.text`（存为 TEXT 的长文本列）。`gen_export.py` 只认这些属性，共 29 张表回流（DIM 9、DWD 2、ADS 18）。

```mermaid
flowchart LR
  src["SQLite 2 万条"] -->|"sqlite_to_mariadb"| raw[("master MariaDB<br/>job_raw_db")]
  raw -->|"DataX ORC"| ods["ODS<br/>ods_job_raw"]
  seed["dims/*.csv 种子"] --> dim["DIM 11 张"]
  gov["云端校验与审批"] -->|"pull_review"| odsg["ODS<br/>ods_review_record<br/>ods_gov_alias / ods_gov_skill"]
  odsg --> dim
  ods --> base["DWD<br/>dwd_job_base"]
  dim --> base
  base -->|"stg_enrich_in"| py1["Python<br/>text_enrich"]
  base -->|"stg_month_count"| py2["Python<br/>build_window"]
  py1 -->|"stg_enrich_out"| det["DWD<br/>dwd_job_detail"]
  py2 -->|"stg_window"| det
  py1 -->|"stg_skill_mention R0"| skl["DWD<br/>dwd_job_skill"]
  llm["Spec-2 大模型节点"] -.->|"stg_skill_mention LLM"| skl
  det --> skl
  det --> dws["DWS 5 张"]
  skl --> dws
  dws --> ads["ADS 18 张"]
  ads -->|"stg_cooccur"| py3["Python<br/>skill_community"]
  py3 -->|"stg_community"| ads
  ads -->|"dq_check 通过后回流"| mdb[("云端 MariaDB<br/>ji_ads")]
```

### 3.2 种子 CSV（`dims/`）

| 文件 | 行数 | 内容 | 来源 |
|---|---|---|---|
| `dim_category.csv` | 11 | 类别代码、中文名、`is_tech`、排序（11 个冻结枚举，沿用旧 CLEAN_SCHEMA） | 旧仓库 |
| `dim_education.csv` | 7 | 不限 0、中专及以下 0、未注明 0、大专 1、本科 2、硕士 3、博士 4 | 新建 |
| `dim_bucket.csv` | 21 | 薪资档 s0–s6 + sx（未公开）、经验档 e0–e5、规模档 z1–z6 + zx，含上下界 | 新建 |
| `dim_city.csv` | 370 | 城市、省份、区域、城市档、经纬度 | `export_city_dims.py`：旧 `city.py` 字典 + 地级市地图数据 |
| `dim_city_alias.csv` | 724 | 别名 → 标准城市、省份、国家、`is_china`、类型（city/alias/overseas/noncity） | 同上 |
| `city_tier.csv` | 19 | 一线 4 + 新一线 15（**D2 请你核对**） | 新建 |
| `industry_rules.csv` | 119 | 关键词 → 16 个行业大类，含优先级 | 新建 |
| `skill_seed.csv` | 296 | 标准技能：289 个来自旧种子词表，7 个人工补充（RAG、LlamaIndex、Dify、vLLM、AI辅助编程、AIGC工具、对话式AI工具）；19 个一级大类；新兴技能组 ai_core 21、llm_app 12、bigdata_base 4、ai_tool 3 | 旧 `skills_seed.txt` + 人工 |
| `skill_alias_seed.csv` | 360 | exact 296、manual 56、regex 8（版本号合并：`^python[0-9.]+$`、`^vue[0-9]+(js)?$`、`^java[0-9]+$`、`^html[0-9]+$`、`^css[0-9]+$`、`^es[0-9]{1,4}$`、`^react[0-9]+$`、`^c\+\+[0-9]+$`） | 同上 |
| `skill_relation_seed.csv` | 66 | prerequisite 56、alternative 10 | 人工 |
| `skill_blocklist_seed.csv` | 30 | 岗位方向词、软技能等非硬技能写法 | 人工 |

### 3.3 ODS 层（5 张）

| 表 | 粒度 | 分区 | 主要列 | 来源节点 | 回流 |
|---|---|---|---|---|---|
| `ods_job_raw` | 一行一次抓取 | `dt` | RAW 25 字段原样（`source … content_hash`）+ `ingest_batch` | `ingest_ods`（DataX） | — |
| `ods_llm_extract_raw`（JSON） | 一行一次模型调用 | `dt, model` | `input_key`（缓存键）、`content_hash`、`job_id`、`prompt_version`、`model_id`、`run_id`、`raw_output`、`parse_status`、`tokens_in/out`、`latency_ms`、`cached` | Spec-2 抽取节点 | — |
| `ods_review_record` | 一行一次人工判定 | `dt` | `review_id, round_id, job_id, skill_id, verdict（confirmed/rejected/corrected/added）, corrected_skill_id, level, evidence, reviewer, reviewed_at` | `pull_review` | — |
| `ods_gov_alias` | 一行一次别名/黑名单审批 | `dt` | `change_id, norm_key, skill_id, action（alias/block）, reason, approved_by, approved_at` | `pull_review` | — |
| `ods_gov_skill` | 一行一次新技能审批 | `dt` | `skill_id, skill_name, skill_type, category_l1, category_l2, emerging_group, learn_cost, approved_by, approved_at` | `pull_review` | — |

### 3.4 DIM 层（11 张，均由 `dim_load` 生成，`dim_window` 除外）

| 表 | 粒度 | 主要列 | 来源 | 回流 |
|---|---|---|---|---|
| `dim_category` | 类别 | `category_code, category_cn, is_tech, sort_no` | 种子 | `dim_category` |
| `dim_education` | 学历 | `education_level, edu_rank, sort_no, note` | 种子 | `dim_education` |
| `dim_bucket` | 分档 | `bucket_type（salary/exp/size）, bucket_code, bucket_label, lo, hi, sort_no` | 种子 | `dim_bucket` |
| `dim_city` | 城市 | `city, province, region, city_tier（一线/新一线/其他）, lng, lat, source` | 种子 | `dim_city` |
| `dim_city_alias` | 写法 | `alias_name, city, province, country, is_china, kind, source` | 种子 | — |
| `dim_industry` | 本批出现过的原始行业名 | `industry_raw, industry_l1, matched_keyword` | 本批 ODS × 行业规则 | — |
| `dim_window` | 月份 | `month, window_id（W1… / WX）, window_label, start_month, end_month, n_jobs, sort_no` | `build_window` → `dwd_job_detail.sql` 载入 | `dim_window` |
| `dim_skill` | 技能 | `skill_id, skill_name, skill_type, category_l1, category_l1_cn, category_l2, emerging_group, learn_cost, domain, status（active/merged/blocked）, source, rule_trusted, taxonomy_version` | 种子 + `ods_gov_skill` | `dim_skill` |
| `dim_skill_alias` | 规则 | `rule_id, norm_key, pattern, skill_id, rule_type（exact/manual/regex/llm_dedup）, priority, approved_by, approved_at` | 种子 + `ods_gov_alias` | `dim_skill_alias` |
| `dim_skill_relation` | 技能对 | `skill_a, skill_b, relation（prerequisite/alternative）, confidence, source, reviewed` | 种子 | `dim_skill_relation` |
| `dim_skill_blocklist` | norm_key | `norm_key, reason, source` | 种子 + `ods_gov_alias`（action=block） | `dim_skill_blocklist` |

### 3.5 DWD 层（3 张）

| 表 | 粒度 | 主要列 | 来源节点 | 回流 |
|---|---|---|---|---|
| `dwd_job_base` | 一行一岗位（去重后） | 解析后的规模档、城市/省/国家、`is_overseas`、薪资 min/max/avg、经验 min/max、学历、发布日期与月份、`dup_cnt` | `dwd_job_base` | — |
| `dwd_job_detail` | 一行一岗位 | `dwd_job_base` 全部 + 规范标题、`job_category`（大模型优先、规则兜底，来源记在 `category_source`）、行业大类、区域、城市档、`has_salary`、三种分档、`edu_rank`、四个标志位、`in_scope`、`window_id`、脱敏后的职责/要求/描述正文、`has_text`、`is_llm_sampled`、`category_source` | `dwd_job_detail` | `srv_job_detail`（主键 `job_id`） |
| `dwd_job_skill` | 一行一岗位一技能 | `skill_id, skill_name, skill_raw, norm_key, skill_type, category_l1, emerging_group, level, evidence, grounded, extract_method（llm/rule/both/manual）, model, prompt_version, extract_run_id, alias_rule_id, review_status, is_effective` | `dwd_job_skill` | `srv_job_skill`（主键 `job_id, skill_id`） |

### 3.6 DWS 层（5 张）

| 表 | 粒度 | 主要列 |
|---|---|---|
| `dws_job_skill_profile` | 一行一境内岗位 | 维度列、`salary_avg`（仅 `has_salary = 1`）、`skill_ids` / `required_ids`（有序数组，无技能时为 NULL）、`skill_cnt`、四个 `has_<新兴技能组>` |
| `dws_job_agg` | 城市 × 类别 × 学历 × 经验档 × 发布月 | `job_cnt, salary_cnt, salary_sum, fresh_cnt, ai_cnt, llm_cnt, ai_tool_cnt, skill_job_cnt` |
| `dws_skill_agg` | 技能 × 类别 × 城市档 × 时间窗 | `job_cnt, required_cnt, salary_cnt, salary_sum, fresh_cnt` |
| `dws_skill_pair` | 类别 × 技能对（a < b） | `pair_cnt` |
| `dws_group_skill_stat` | 岗位群 × 技能（岗位群三种：ALL、category、category_tier） | `n_group, job_cnt, required_cnt, pen, req_ratio, salary_n_with/without, median_with/without, prem, weight` |

DWS 不回流；分位数不能由汇总再聚合，所有中位数与四分位都从 DWD 或画像表直接计算。

### 3.7 ADS 层（18 张，全部回流）

| 表 | 粒度 | 主要列 | 节点 | MariaDB 表 | 供给 |
|---|---|---|---|---|---|
| `ads_overview_kpi` | 指标 | `metric_key, metric_value, metric_text, sort_no`（16 个指标） | `ads_market` | 同名 | 驾驶舱、大屏 |
| `ads_category_dist` | 类别 | 岗位数、占比、薪资中位数、应届/AI/大模型占比、`tier_mix`、`edu_mix`（JSON） | `ads_market` | 同名 | 维度① |
| `ads_salary_box` | 分组 | `group_type`（city/city_tier/edu/exp/category/size/industry/city_category）、`n, p05, q1, median, q3, p95, mean` | `ads_market` | 同名 | 维度②、S4 |
| `ads_salary_cross` | 学历 × 经验档 | `n, median, small_sample` | `ads_market` | 同名 | 维度② 热力图 |
| `ads_salary_sample` | 分组 × 岗位 | 每组按 `job_id` 哈希取前 200 个 `salary_avg` | `ads_market` | 同名 | 箱线图散点 |
| `ads_skill_rank` | 范围 × 技能 | `scope_category`（ALL 或类别）、`job_cnt, n_scope, pen, req_ratio, salary_median_with, prem, rank_no`（每范围前 200） | `ads_skill` | 同名 | 维度③、词云 |
| `ads_skill_cooccur` | 范围 × 技能对 | `pair_cnt, support, conf_ab, conf_ba, lift`（每范围前 400） | `ads_skill` | 同名 | 维度③ 网络 |
| `ads_skill_community` | 范围 × 技能 | `community_id, community_label, degree, weighted_degree, betweenness, x, y` | `ads_community` | 同名 | 维度③、S3 |
| `ads_city_opportunity` | 城市 | 岗位数、技术岗数、薪资中位数、应届/AI 占比、`opportunity_index, rank_no, top_skills`（JSON 前 5） | `ads_market` | 同名 | 维度④、大屏地图 |
| `ads_industry_dist` | 行业大类 | 岗位数、占比、薪资中位数、AI/应届占比、`top_skills`、`category_mix` | `ads_market` | 同名 | 维度⑤ |
| `ads_emerging_trend` | 时间窗 × 技能组（× 技能） | `n_jobs, hit_cnt, pen, ci_low, ci_high`（`skill_id = '_ALL_'` 表示整组） | `ads_emerging` | 同名 | 维度⑥ |
| `ads_emerging_cross` | 维度值 × 技能组 | `dim_type`（category/city_tier/salary_bucket/edu）、`n, hit_cnt, pen, ci_low, ci_high, salary_median_hit/nohit` | `ads_emerging` | 同名 | 维度⑥ |
| `ads_skill_market_profile` | 技能 | 全量口径的 `pen_all, req_ratio, salary_median_with, prem_all, fresh_ratio`，`top_categories / top_cities / top_cooccur`（JSON 前 5） | `ads_skill` | 同名 | S1 |
| `ads_category_skill_profile` | 岗位群 × 技能 | `region_scope`（ALL/一线/新一线/其他）、`n_group, pen, req_ratio, prem, weight, rank_no`（每群按 weight 前 40） | `ads_student` | 同名 | S2、S3 |
| `ads_job_skill_index` | 有技能的境内岗位 | 筛选维度 + `skill_ids / required_ids`（逗号分隔）+ `skill_cnt` | `ads_student` | 同名 | S2、S3、S4 内存索引 |
| `ads_new_skill_candidate` | norm_key | 写法样例、岗位数、提及数、样例证据、Spec-2 的建议（alias/new/block） | `dwd_job_skill` | `skill_candidate` | S7 |
| `ads_llm_eval` | 评测运行 × 系统 × 拆分 | P/R/F1（micro）、F1 置信区间、macro-F1、覆盖率、幻觉率、JSON 有效率、level 准确率、自一致性、延迟、千条成本、综合分 | `ads_llm_eval` | 同名 | S7 竞技场 |
| `ads_data_quality` | 断言 | `check_id, layer, table_name, metric, value, threshold, op, severity, passed, note` | `dq_check` | 同名 | S7、答辩 |

### 3.8 交换层 `jobinsight_stg`（不分区，每次整体覆盖）

| 表 | 方向 | 写入者 → 读取者 |
|---|---|---|
| `stg_enrich_in` | Hive → Python | `dwd_job_base.sql` → `text_enrich` |
| `stg_enrich_out` | Python → Hive | `text_enrich` → `dwd_job_detail.sql`、`dq_check.sql`（`py_*` 一致性列） |
| `stg_month_count` | Hive → Python | `dwd_job_base.sql` → `build_window` |
| `stg_window` | Python → Hive | `build_window` → `dwd_job_detail.sql`（载入 `dim_window`） |
| `stg_skill_mention` | Python → Hive | `text_enrich`（`rule.jsonl`）与 Spec-2 解析节点（各写自己的文件）→ `dwd_job_skill.sql` |
| `stg_llm_input` | Hive → Python | `llm_input.sql` → Spec-2 抽取节点 |
| `stg_cooccur` | Hive → Python | `ads_skill.sql` → `skill_community` |
| `stg_community` | Python → Hive | `skill_community` → `ads_community.sql` |
| `stg_skill_suggest` | Python → Hive | Spec-2 T2 建议 → `dwd_job_skill.sql`（候选表） |
| `stg_llm_eval` | Python → Hive | Spec-2 评测脚本 → `ads_llm_eval.sql` |
| `stg_pull_review_record`、`stg_pull_gov_alias`、`stg_pull_gov_skill` | 云端 → Hive | `pull_review` → `ods_pull_review.sql` |
| `seed_*`（10 张，OpenCSVSerde，跳过表头） | 文件 → Hive | `dim_load.sh` 上传 → `dim_load.sql` |
| `exp_*`（29 张，`70_export_json.sql`） | Hive → 文件 | 降级回流（`EXPORT_MODE=json`）时由 Hive 写出 |

`stg_skill_mention` 是规则 R0 与 Spec-2 大模型解析**共用的契约**：`job_id, skill_raw, norm_key, level, evidence, grounded, extract_method, model, prompt_version, extract_run_id`。Spec-2 只需按这 10 列写一个新文件（例如 `llm.jsonl`），下游 SQL 不改。

---

## 4. 关键口径

公式以 SQL 文件为准；本节说明「是什么、为什么」。

### 4.1 会话设置与宏（`warehouse/common/init.sql`）

- 动态分区非严格、允许笛卡尔积（行业规则与正则别名需要交叉匹配）、小任务本地模式（`${hivevar:local_auto}`，输入 ≤ 256 MB 且 ≤ 32 个文件）、MapJoin 自动转换、合并小文件。
- **关闭向量化**：mini-Hive 实测 Hive 3.1.3「向量化 + MapJoin + INSERT」把 `dws_job_skill_profile` 的 LEFT JOIN 全部算成未命中（同一个 SELECT 单独执行结果正确）。2 万级数据向量化收益可忽略，正确性优先。
- **默认文件格式 ORC**，且所有 `CREATE TEMPORARY TABLE` 显式 `STORED AS ORC`：TEXTFILE 临时表遇到 JD 正文中的换行会把一行拆成多行（mini-Hive 实测把 543 行算成 683 行）。
- 宏：`ji_blank`（去首尾空白、空串转 NULL）、`ji_nfkc`（薪资解析所需的全角转半角）、`ji_jstr`（JSON 字符串转义，用于拼 `top_*` 列）、`ji_unit_mult` / `ji_sal_val`（薪资单位换算）、`ji_cn1` / `ji_cnint`（中文数字）、`ji_wilson_lo` / `ji_wilson_hi`（Wilson 95% 区间）、`ji_ratio`。

### 4.2 去重与岗位 ID（`dwd_job_base.sql`）

```text
job_id = source:source_job_id                      源站 ID 齐全时
       | source:h:<content_hash 前 16 位>            否则用内容哈希
       | source:m:<md5(title|company|city|desc) 前 16 位>   都没有时
同一 job_id 只保留 crawled_at 最新（其次 posted_at_date 最新）的一条，dup_cnt 记重复条数。
```

### 4.3 字段标准化（逐条镜像旧 jobclean）

- **薪资**：NFKC → 去空白 → 面议、无数字、按天/周/时/月/年计价的文本一律不解析 → 去掉「·13薪」类后缀 → 识别数字与单位（万/千/k/K/元，缺单位时沿用最后一个单位）；单值「以下」只给上限、「以上」只给下限；均值两端都有时取均值（**复现 Python 的银行家舍入**），否则取有值的一端。`has_salary = salary_avg ∈ [HV_min_salary, HV_max_salary]`。
- **经验**：「不限 / 无要求 / 经验不限」为空；「a-b 年」「a 年以下」「a 年（以上）」三种句式，支持中文数字。
- **学历**：博士 > 硕士（含研究生）> 本科（含学士）> 大专（含专科、高职）> 不限；旧代码未识别时，含高中/中专/中技/初中/职高/技校记「中专及以下」，其余记「未注明」（这两个值是新增的哨兵，旧代码为空串）。
- **城市**：原值按 `· - — 空白 / , ， 、` 切开，取第一段为城市、第二段为区；先精确匹配 `dim_city_alias`，不中再去掉「市 / 地区 / 自治州 / 盟」后缀按 `kind = 'city'` 匹配。
- **境外口径**：`is_overseas = 1` 当且仅当解析出的国家既不是「中国」也不是「未知」（港澳台按 `dim_city_alias` 的国家标注处理）。**所有分析指标只用 `is_overseas = 0`**；城市未知的岗位保留。
- **规模档**：取规模文本中的第一个数字，<20 或含「以下」为 z1，<100 z2，<500 z3，<1000 z4，<10000 z5，其余 z6，无数字 zx。
- **行业**：本批出现过的原始行业名与 `industry_rules.csv` 做包含匹配，取优先级数字最小、其次关键词最长的规则；腾讯招聘没有行业字段，按来源归「互联网/IT」；都不中为「未分类」。
- **薪资档 / 经验档**：阈值与 `dims/dim_bucket.csv` 一致，DQ `bucket_codes` 检查编码都存在于 `dim_bucket`。
- **缺失值**：数值字段不插补；类别字段用哨兵（学历「未注明」、城市档「未知」、行业「未分类」、薪资档 `sx`）。

`text_enrich` 节点把旧 Python 的解析结果（`py_salary_min` 等）一起写出，`dq_check` 逐岗位比较两边，作为「迁到 Hive 后口径不变」的证据（见 §6）。

### 4.4 文本增强与隐私（`text_enrich`）

- 复用旧 `jobclean.pipeline.clean_record` 与 `exporters.clean_schema.to_clean_schema`（作为黑盒调用，不在 SQL 中重写）：规范标题、11 类岗位类别、技术/AI/大模型/应届友好标志、`in_scope`、JD 切段。
- **脱敏**：职责、要求、描述正文中的手机号、座机、邮箱、微信/QQ 号替换为「[已脱敏]」后才写出；R0 证据同样脱敏。
- 单条失败计数，失败率超过 `--max-error-rate`（默认 0.5%）时节点失败。

### 4.5 技能抽取与归一（R0 → `dwd_job_skill`）

1. **R0 规则抽取**（`text_enrich`）：旧 `skills.py` 的命中词回到原文定位表面写法；证据取命中所在分句，分句超过 160 字时以命中位置为中心截取 ±70 字；证据含「优先 / 加分 / 者佳 / plus …」记 `preferred`，否则 `required`；在原文找到即 `grounded = 1`。`extract_method = 'rule'`、`model = 'R0'`、`prompt_version = 'rules.v1'`、`extract_run_id = 'R0-<dt>'`。
2. **norm_key**（`jiwh/normkey.py`）：NFKC → 小写 → 删除空白 → 删除标点与连接符，但保留 `+`、`#`。**不剥离版本号**（ROS/ROS2、UE/UE5 是不同技能），版本合并交给 `dim_skill_alias` 的 regex 规则。
3. **别名映射**：本批出现的每个 norm_key 先查黑名单（命中即 `blocked`）；再按 `priority, rule_id` 取 exact/manual 规则；都不中再按正则规则匹配；仍不中为 `unmatched`，进入新技能候选（只统计非规则来源的提及）。
4. **采用范围**：`rule_mode = all` 采用全部规则提及；`trusted` 只采用 `rule_trusted = 1` 的技能（混合方案 H1）；`off` 不用规则。
5. **同岗同技能合并**：证据优先级 grounded > required > 大模型 > 证据更长；任一来源为 required 则记 required；多种来源命中记 `both`。
6. **人工校验回写**：每个（岗位, 技能）取最近一次判定：`confirmed`、`rejected`、`corrected`（改写技能或 level）、`added`（补录漏抽，`extract_method = 'manual'`）。
7. **有效标记**：`is_effective = grounded = 1 AND review_status <> 'rejected'`。**只有有效技能进入任何指标。**
8. **治理优先级**（`dim_load`）：同一 norm_key 以最近一次审批为准；审批的 alias 覆盖种子映射，block 同时移除该键的别名；某技能自身的 exact 键被改映射到别的技能时，该技能标记 `merged`。

### 4.6 DWS 指标（`dws_build.sql`，岗位群 G 三种：ALL、类别、类别 × 城市档）

只用有技能（`skill_cnt > 0`）的境内岗位：

| 指标 | 定义 |
|---|---|
| `n_group` | G 中有技能的岗位数 |
| `pen(s,G)` | G 中要求 s 的岗位数 ÷ `n_group` |
| `req_ratio(s,G)` | G 中把 s 列为 required 的岗位数 ÷ G 中要求 s 的岗位数 |
| `median_with` / `median_without` | 要求 / 不要求 s 的岗位薪资中位数（`percentile` 精确计算） |
| `prem(s,G)` | `median_with ÷ median_without − 1`，**两侧有效薪资样本都 ≥ `HV_min_prem_n`** 才计算，否则 NULL |
| `weight(s,G)` | `pen × (0.5 + 0.5·req_ratio) × (1 + clip(prem, 0, 0.5))`，prem 为 NULL 时按 0 |

### 4.7 ADS 主要口径

- **分位数**：一律 `percentile` 精确计算（薪资是整数，可以精确）；箱线图须线取 P5 / P95；分组样本 < `HV_min_group_n` 不输出；学历 × 经验交叉格样本 < 10 时中位数置空，< `HV_min_prem_n` 时标 `small_sample = 1`。
- **共现**：`support = pair ÷ N`，`conf(a→b) = pair ÷ cnt(a)`，`lift = pair · N ÷ (cnt(a) · cnt(b))`；只保留 `pair ≥ HV_min_pair_all`（ALL）或 `≥ HV_min_pair_cat`（类别内）且 `lift > 1` 的边，每个范围按 pair 取前 400 条。
- **机会指数**：只在岗位数 ≥ `HV_min_city_n` 的城市之间做 z 标准化与排名：`0.4·z(岗位数) + 0.3·z(薪资中位数) + 0.3·z(应届友好率)`；样本不足的城市 `opportunity_index` 与 `rank_no` 为 NULL。
- **新兴技能（维度⑥）**：分母是时间窗或分组内**有技能的岗位数**，分子是命中该技能组（或单个技能）的岗位数；每个点附 Wilson 95% 区间（z = 1.96）；WX 稀疏月份不参与趋势；横截面表按类别、城市档、薪资档、学历给出渗透率与「命中 / 未命中」薪资中位数（薪资档维度下不给薪资中位数，避免循环论证）。
- **有序 JSON 列**：`top_*` 列先给每个元素加 3 位序号前缀，`sort_array` 排序后再去掉前缀（`collect_list` 本身不保证顺序）。

### 4.8 自适应时间窗（`build_window`）

早于 `HV_window_start` 的月份记为 WX（不参与趋势）；其余月份从早到晚累加，岗位数达到 `HV_min_window_n` 即切出一个窗口；末尾不足的月份并入前一个窗口。窗口写入 `dim_window`（一行一个月份），`dwd_job_detail` 按 `posted_month` 关联得到 `window_id`。

### 4.9 技能社区（`skill_community`）

每个范围（ALL 与各类别）：按渗透率取前 `--max-nodes`（120）个技能，边按 lift 取前 `--max-edges`（400）条；Louvain 以 lift 为权重，`seed = 42` 固定，结果可复现；社区按大小排序编号，社区名取渗透率前 3 的技能名用「/」连接；介数中心性以 `1/lift` 为距离；`spring_layout` 坐标缩放到 [-1, 1]，前端直接用作力导向图的初始位置。

---

## 5. ETL 节点说明

所有 Hive 写入一律 `INSERT OVERWRITE … PARTITION (dt = …)`，交换文件整体覆盖（先写临时文件再改名或上传），**任何节点都可以单独重跑，不会产生重复数据**。下表「执行」列是脚本与参数；在 `.flow` 里每条命令前面还有 `env JI_NODE=<节点名> JI_DT=${dt} bash ${ji_home}/`（§7.1）。

| 节点 | 执行 | 输入 | 输出 | 要点 |
|---|---|---|---|---|
| `check_env` | `bin/check_env.sh <dt>` | — | `check_env` 报告块 | 逐项 OK/FAIL：HiveServer2 可连、数仓根目录存在、venv 能导入 `jiwh`/`jobclean`/`networkx`/`pymysql`/`yaml`、日志目录剩余 > 2GB、机密目录权限 700；`INGEST_MODE=datax` 时查 DataX 与 `SRC_CNF`；`EXPORT_MODE=datax` 时建立隧道并登录 MariaDB；`LLM_ENABLED=1` 时查 `llm.env` 权限 600。任一 FAIL 即失败 |
| `ingest_ods` | `bin/ingest_ods.sh <dt>` | `job_raw_db.job_raw` | `ods_job_raw`（dt）+ `ingest_ods` 报告块 | `datax`：mysql 客户端统计源库行数 → 清空本批分区目录 → `datax_render` 渲染任务到 600 临时文件 → DataX 写 ORC（日志中口令打码）→ `ods_add_partition.sql` 登记分区并回报行数；源库行数 ≠ ODS 行数即失败。`fixture`：载入夹具，按夹具行数核对 |
| `dim_load` | `bin/dim_load.sh` | 10 个种子 CSV、`ods_gov_*`、本批 `ods_job_raw` 的行业原值 | 10 张 DIM（dt） | **依赖 `ingest_ods`**：`dim_industry` 只为本批出现过的行业名建映射 |
| `dwd_job_base` | `run_hive.sh warehouse/dml/dwd/dwd_job_base.sql` | `ods_job_raw`、`dim_city_alias` | `dwd_job_base`、`stg_enrich_in`、`stg_month_count` | 去重 + 标准化（§4.2–4.3） |
| `dwd_text_enrich` | `run_py.sh jiwh.nodes.text_enrich --dt <dt>` | `stg_enrich_in` | `stg_enrich_out`、`stg_skill_mention/rule.jsonl` | jobclean 增强、脱敏、R0 提及 |
| `build_window` | `run_py.sh jiwh.nodes.build_window` | `stg_month_count` | `stg_window` | 参数默认取 `HV_window_start`、`HV_min_window_n` |
| `llm_input` | `run_hive.sh warehouse/dml/dwd/llm_input.sql` | `dwd_job_base`、`stg_enrich_out` | `stg_llm_input` | 有正文、境内、在抽样范围内的岗位（Spec-2） |
| `llm_extract` | `bin/llm_stage.sh extract <dt>` | `stg_llm_input` | `ods_llm_extract_raw`（dt, model） | Spec-2 `jiwh.llm.extract`：调用大模型（限流、按输入哈希缓存）；`retries: 0` |
| `llm_ground` | `bin/llm_stage.sh ground <dt>` | `ods_llm_extract_raw`、`stg_skill_dict` | `stg_skill_mention/llm.jsonl`、`stg_llm_category` | Spec-2 `jiwh.llm.ground`：解析、证据定位、多模型投票；`retries: 0` |
| `skill_suggest` | `bin/llm_stage.sh suggest <dt>` | 上一步的提及 | `stg_skill_suggest` | Spec-2 `jiwh.llm.suggest`：新技能候选建议；`retries: 0` |
| `dwd_job_detail` | `run_hive.sh warehouse/dml/dwd/dwd_job_detail.sql` | `dwd_job_base`、`stg_enrich_out`、`stg_window`、`stg_llm_category`、DIM | `dim_window`、`dwd_job_detail` | 宽表联接、分档、行业映射；岗位类别取大模型结果，没有则取规则 |
| `dwd_job_skill` | `run_hive.sh warehouse/dml/dwd/dwd_job_skill.sql` | `stg_skill_mention`、别名/黑名单/技能 DIM、`ods_review_record`、`stg_skill_suggest` | `dwd_job_skill`、`ads_new_skill_candidate` | §4.5；规则变更只需从本节点重跑，零 API 成本 |
| `dws_build` | `run_hive.sh warehouse/dml/dws/dws_build.sql` | `dwd_job_detail`、`dwd_job_skill` | 5 张 DWS | §4.6 |
| `ads_market` | `run_hive.sh warehouse/dml/ads/ads_market.sql` | DWD、DWS、DIM | KPI、类别、薪资 3 张、城市、行业 | 维度①②④⑤ |
| `ads_skill` | `run_hive.sh warehouse/dml/ads/ads_skill.sql` | DWS、DIM | `ads_skill_rank`、`ads_skill_cooccur`、`ads_skill_market_profile`、`stg_cooccur` | 维度③、S1 |
| `skill_community` | `run_py.sh jiwh.nodes.skill_community` | `stg_cooccur` | `stg_community` | §4.9 |
| `ads_community` | `run_hive.sh warehouse/dml/ads/ads_community.sql` | `stg_community` | `ads_skill_community` | — |
| `ads_emerging` | `run_hive.sh warehouse/dml/ads/ads_emerging.sql` | DWS、DIM | `ads_emerging_trend`、`ads_emerging_cross` | 维度⑥ |
| `ads_student` | `run_hive.sh warehouse/dml/ads/ads_student.sql` | DWS、DWD | `ads_category_skill_profile`、`ads_job_skill_index` | S2–S4；群样本 < `HV_min_profile_n` 的群不输出，后端回退到「类别 × ALL」 |
| `dq_check` | `bin/dq_assert.sh` | 各层 | `ads_data_quality` + 报告块 | §6；存在 block 未通过项即失败 |
| `export_mariadb` | `bin/export_mariadb.sh [dt] [逗号分隔的 MariaDB 表名]` | 29 张回流表各自 ≤ dt 的最新分区；`ads_llm_eval`、`skill_candidate` 允许没有分区，缺分区时跳过 | 云端 `ji_ads`（或 `json` 模式下的导出包） | §8.2；第二个参数缺省为全部回流表 |
| `report_and_refresh` | `bin/report_and_refresh.sh <dt>` | 本地运行日志 | `ji_ads.pipeline_run_log`、后端缓存刷新、`collect_report` 报告块 | MariaDB 能 ping 通才同步运行日志（`load_mariadb runlog`，按行哈希去重）；`REFRESH_URL` 或令牌文件为空时跳过刷新；云端不可达只告警，不让 Flow 失败 |
| `pull_review` | `bin/pull_review.sh <dt>` | 云端业务库三张表（经隧道，`REVIEW_CNF`）或 `REVIEW_FROM_DIR` 下的 S7 导出文件 | `stg_pull_*` → `ods_review_record`、`ods_gov_alias`、`ods_gov_skill`（dt） | 只在回流 Flow；云端表是全量快照，`dim_load` 与 `dwd_job_skill` 按键取最新一条 |
| `eval_run` | `bin/llm_stage.sh eval <dt>` | 金标准集 | `stg_llm_eval` | 只在评测 Flow；Spec-2 `jiwh.llm.eval`，复用抽取缓存；`retries: 0` |
| `ads_llm_eval` | `run_hive.sh warehouse/dml/ads/ads_llm_eval.sql` | `stg_llm_eval` | `ads_llm_eval`（dt） | 只在评测 Flow；Spec-2 前没有分区 |

四个大模型节点都经 `bin/llm_stage.sh`：`LLM_ENABLED≠1` 时记 `skip` 并成功退出，下游照常用 R0 结果；`LLM_ENABLED=1` 时先检查 `llm.env` 权限为 600，再确认 `jiwh.llm.<step>` 存在（Spec-2 未落地时退出码 2，提示先设回 0）。三个抽取节点各自的输入输出以 Spec-2 为准，上表只写当前 DDL 预留的表。

---

## 6. DQ 断言清单（`warehouse/dq/dq_check.sql`）

`severity = block` 未通过时 `dq_check` 节点失败，Flow 停在回流之前；`warn` 只告警，写入 `ads_data_quality` 供 S7 展示。共 34 项。

| check_id | 层 / 表 | 指标 | 判定 | 级别 | 阈值来源 |
|---|---|---|---|---|---|
| `ods_rows` | ODS `ods_job_raw` | 当批行数 | = | block | `HV_expect_ods_rows` |
| `dwd_dedup_ratio` | DWD `dwd_job_detail` | 去重后 ÷ 入仓 | ≥ 0.9 | warn | 固定 |
| `dwd_vs_prev` | DWD `dwd_job_detail` | 与上一批行数相对差 | ≤ 0.01 | warn | 固定（无上一批记 0） |
| `category_valid` | DWD | 类别合法率 | = 1 | block | 固定（11 个冻结枚举） |
| `salary_coverage` | DWD | 有效薪资占比（境内） | ≥ | block | `HV_min_salary_cov` |
| `city_resolved` | DWD | 有城市的岗位中解析出省份的占比 | ≥ 0.95 | warn | 固定 |
| `industry_unmapped` | DWD | 有行业原值却未命中规则的占比 | ≤ 0.05 | warn | 固定；补 `industry_rules.csv` |
| `bucket_codes` | DWD | 分档编码不在 `dim_bucket` 的行数 | = 0 | block | 固定 |
| `consistency_salary` | DWD `dwd_job_base` | 薪资解析与旧 Python 一致率 | ≥ 0.98 | block | 固定；不一致样例用 `bin/dq_diff.sh salary` |
| `consistency_exp` | DWD | 经验解析一致率 | ≥ 0.98 | block | 固定 |
| `consistency_edu` | DWD | 学历解析一致率（新增哨兵对应旧空串） | ≥ 0.98 | block | 固定 |
| `consistency_city` | DWD | 城市一致率 | ≥ 0.95 | warn | 固定（补齐的地级市旧代码保留原写法） |
| `grounded_ratio` | DWD `dwd_job_skill` | 证据可定位的技能占比 | ≥ 0.95 | block | 固定 |
| `skill_coverage` | DWD | 有文本岗位的技能覆盖率 | ≥ | `HV_skill_cov_severity` | `HV_min_skill_cov` |
| `dws_reconcile` | DWS `dws_job_agg` | DWS 岗位数 − DWD 境内岗位数 | = 0 | block | 固定 |
| `pen_range` | ADS `ads_skill_rank` | 渗透率/必备占比越界行数 | = 0 | block | 固定 |
| `category_share_sum` | ADS `ads_category_dist` | 类别占比之和与 1 的差 | ≤ 0.001 | block | 固定 |
| `box_monotonic` | ADS `ads_salary_box` | 分位数不单调的分组数 | = 0 | block | 固定 |
| `prem_min_sample` | DWS `dws_group_skill_stat` | 样本不足却给出溢价的行数 | = 0 | block | `HV_min_prem_n` |
| `window_min_n` | DIM `dim_window` | 最小窗口岗位数 | ≥ | warn | `HV_min_window_n` |
| `rows_<表>` × 14 | ADS | 当批行数 ≥ 1 | ≥ 1 | 13 张 block，`ads_skill_community` 为 warn | 固定 |

`rows_*` 覆盖的 14 张表：`ads_overview_kpi`、`ads_category_dist`、`ads_salary_box`、`ads_salary_cross`、`ads_skill_rank`、`ads_skill_cooccur`、`ads_skill_community`、`ads_city_opportunity`、`ads_industry_dist`、`ads_emerging_trend`、`ads_emerging_cross`、`ads_skill_market_profile`、`ads_category_skill_profile`、`ads_job_skill_index`。

---

## 7. Azkaban 编排

### 7.1 约定

- Flow 2.0（`azkaban/jobinsight.project` 声明 `azkaban-flow-version: 2.0`），节点统一 `type: command`，命令只调用 `bin/` 下的脚本。
- **Flow 参数**：
  - `dt`：主 Flow 与评测 Flow 缺省为 Flow 启动日期（`${azkaban.flow.start.year}-${azkaban.flow.start.month}-${azkaban.flow.start.day}`），回流 Flow 缺省 `latest`（§7.3）；执行时都可以覆盖。
  - `ji_home`：`.flow` 里写的是占位符 `__JI_HOME__`，由 `bin/pack_azkaban.sh` 打包时替换成本机仓库路径，不需要在 Azkaban 界面填写。
- **命令写法**：`env JI_NODE=<节点名> JI_DT=${dt} bash ${ji_home}/bin/<脚本> … ${dt}`。Azkaban 的 command 不经 shell 执行，所以用 `env` 设变量、用 `bash` 显式调用脚本；`JI_NODE` 决定运行日志里的节点名和节点日志文件名。
- **项目包**：`bash bin/pack_azkaban.sh` 生成 `run/jobinsight_azkaban.zip`，**只含 `.project` 与 `.flow`**，代码、配置与机密都留在 `ji_home` 与 `$JI_SECRET_DIR`。
- **重试**：Flow 级 `retries: 2`、`retry.backoff: 60000`（60 秒）。以下节点单独设 `retries: 0`：`llm_extract`、`llm_ground`、`skill_suggest`、`eval_run`（Spec-2 自带断点续传与缓存，失败后人工重跑即从断点继续）；`dq_check`（断言失败重跑无意义）。
- **大模型门控**：`LLM_ENABLED=0` 时三个大模型节点只记 `skip`，`dwd_job_skill` 照常用 R0 结果。Spec-2 落地后把开关改为 1，不改 Flow。
- **不经 Azkaban 运行**（D2–D7 调试，或 Azkaban 不可用时的应急入口）：

```bash
bin/run_py.sh jiwh.tools.flow_local azkaban/jobinsight_main.flow [--dt YYYY-MM-DD] [--from 节点] [--only a,b] [--dry-run]
```

`flow_local` 读同一份 `.flow`，按依赖拓扑顺序串行执行同样的命令（与 Azkaban 一样不经 shell），替换 `${dt}`、`${azkaban.flow.start.*}`，`${ji_home}` 直接取本机仓库路径（不必先打包）。`--from` 从某节点起续跑，`--only` 只跑列出的节点，`--dry-run` 只打印命令。节点失败立即停止，并提示「修复后用 `--from <节点>` 续跑」。

### 7.2 主 Flow：`jobinsight_main`

```mermaid
flowchart TB
  c0["check_env"] --> i1["ingest_ods<br/>DataX 写 ORC + 登记分区"]
  i1 --> d0["dim_load<br/>种子 + 已审批治理记录"]
  d0 --> w1["dwd_job_base<br/>去重 + 标准化"]
  w1 --> w2["dwd_text_enrich<br/>Python jobclean + R0"]
  w1 --> w3["build_window<br/>Python 自适应时间窗"]
  w2 --> l0["llm_input<br/>大模型输入"]
  l0 --> l1["llm_extract<br/>Spec-2；LLM_ENABLED=0 时跳过"]
  l1 --> l2["llm_ground<br/>解析 证据定位 投票"]
  l2 --> l3["skill_suggest<br/>新技能候选"]
  l2 --> w4["dwd_job_detail<br/>宽表联接（大模型类别优先）"]
  w3 --> w4
  w4 --> k1["dwd_job_skill<br/>归一 + 校验回写"]
  l3 --> k1
  k1 --> s1["dws_build"]
  s1 --> a1["ads_market<br/>维度 1 2 4 5"]
  s1 --> a2["ads_skill<br/>维度 3 + S1"]
  a2 --> a3["skill_community<br/>Python Louvain"]
  a3 --> a4["ads_community"]
  s1 --> a5["ads_emerging<br/>维度 6"]
  s1 --> a6["ads_student<br/>S2 S3 S4"]
  a1 --> q1["dq_check<br/>block 不通过即失败"]
  a4 --> q1
  a5 --> q1
  a6 --> q1
  q1 --> e1["export_mariadb<br/>影子表 + 原子切换"]
  e1 --> r1["report_and_refresh"]
```

`dim_load` 必须在 `ingest_ods` 之后：`dim_industry` 只为本批 ODS 出现过的行业名建映射。

### 7.3 回流 Flow：`jobinsight_review_feedback`（人工校验与审批生效，不调用大模型）

```mermaid
flowchart LR
  c0["check_env"] --> p1["pull_review<br/>云端 → stg_pull → ODS"]
  p1 --> d0["dim_load"]
  d0 --> l2["dwd_job_skill"]
  l2 --> s1["dws_build"]
  s1 --> a1["ads_market"]
  s1 --> a2["ads_skill"]
  a2 --> a3["skill_community"]
  a3 --> a4["ads_community"]
  s1 --> a5["ads_emerging"]
  s1 --> a6["ads_student"]
  a1 --> q1["dq_check"]
  a4 --> q1
  a5 --> q1
  a6 --> q1
  q1 --> e1["export_mariadb"]
  e1 --> r1["report_and_refresh"]
```

本 Flow 不新开批次，也不重跑入仓与 DWD 宽表，而是覆盖某一批的 DIM、技能事实、DWS 与 ADS 分区。`dt` 缺省 `latest`：各脚本经 `env.sh` 的 `ji_dt` 解析为 `dwd_job_detail` 已有的最新分区，即最近一批主 Flow；要修正更早的批次时显式传 `dt`。

### 7.4 评测 Flow：`jobinsight_llm_eval`

```mermaid
flowchart LR
  c0["check_env"] --> e0["eval_run<br/>Spec-2 评测 → stg_llm_eval"]
  e0 --> a1["ads_llm_eval"]
  a1 --> x1["export_mariadb<br/>只同步 ads_llm_eval"]
  x1 --> r1["report_and_refresh"]
```

`export_mariadb` 在这里的命令是 `bin/export_mariadb.sh ${dt} ads_llm_eval`。

---

## 8. 入仓与回流

### 8.1 入仓（`INGEST_MODE`）

| 模式 | 链路 | 用途 |
|---|---|---|
| `datax`（默认） | SQLite → `bin/load_source.sh`（`sqlite_to_mariadb`，一次性，缺省读 `job_records` 表中 `is_latest = 1` 的行）→ master MariaDB `job_raw_db.job_raw` → DataX `mysqlreader → hdfswriter`（ORC）写到 `${wh}/ods/ods_job_raw/dt=<dt>/` → `ods_add_partition.sql` | 虚拟机正式运行 |
| `fixture` | 夹具 JSON → `dev/minihive/load_fixture.sql` | 只用于 Agent 侧验证 |

DataX 任务模板 `datax/ingest_job_raw.json` 不含凭据：运行时由 `datax_render` 从 `job_raw_db.cnf` 读取连接信息，渲染到 `$JI_SECRET_DIR` 下权限 600 的临时任务文件，用完即删。ODS 全部列为 STRING，DataX 列类型统一 `string`。

### 8.2 回流（`EXPORT_MODE`）

`gen_export.py` 从 DDL 的 `ji.*` 属性得到 29 张回流表及其列，生成三样东西：`sql/mariadb/ji_ads_mirror.sql`（云端镜像表 `t`、影子表 `t__stg`、`ads_sync_batch`、`pipeline_run_log`）、`warehouse/ddl/70_export_json.sql`（降级导出用的 `exp_*` 表）以及运行时的 DataX 任务。**Hive DDL 改动后重新运行 `gen_export.py --write`**，云端执行新的镜像 DDL 前先删除改过列的 `t` 与 `t__stg`（`ji_ads` 全是可重算数据）。

```mermaid
sequenceDiagram
  participant X as export_mariadb.sh
  participant H as Hive（VM）
  participant M as 云端 MariaDB ji_ads
  X->>X: load_mariadb plan：解析各表 ≤ dt 的最新分区，生成 count.sql 与 export.sql
  X->>H: 执行 count.sql，得到每张表的行数
  alt EXPORT_MODE=datax
    X->>X: tunnel_up.sh 建立 13306 → 3306 隧道
    loop 每张回流表
      X->>X: gen_export --datax 写 600 临时任务文件
      X->>M: DataX hdfsreader → mysqlwriter 写 t__stg
    end
    X->>M: load_mariadb swap：核对行数 → 一条 RENAME 切换 → 写 ads_sync_batch
  else EXPORT_MODE=json
    X->>H: 执行 export.sql，写 exp_* JSON Lines
    X->>X: load_mariadb package：打包到 EXPORT_PKG_DIR
    alt MariaDB 能 ping 通
      X->>M: load_mariadb load：装载影子表 → 核对 → 切换 → 写批次
    else 连不上
      Note over X,M: 打印 export_pending 报告块；把包拿到能连的机器上执行 load
    end
  end
```

**步骤**（`bin/export_mariadb.sh [dt] [逗号分隔的 MariaDB 表名]`）：

1. **plan**：批次号为 `<dt>_<时间戳>`，工作目录 `$JI_HOME/run/export/<批次>/`。`load_mariadb plan` 解析每张回流表 ≤ dt 的最新分区，写 `plan.tsv`、行数查询 `count.sql` 与 JSON 导出 `export.sql`；`ads_llm_eval`、`skill_candidate` 允许没有分区，缺分区时跳过，其余表缺分区即失败。
2. **行数**：Hive 执行 `count.sql`，行数条数与 `plan.tsv` 不一致即失败。
3. **`EXPORT_MODE=datax`**：先 `tunnel_up.sh`；逐表 `gen_export --datax` 生成 DataX 任务（含 `ji_ads.cnf` 里的连接信息）写到权限 600 的临时文件，DataX 写 `t__stg`（输出进节点日志，口令打码）；全部写完后 `load_mariadb swap` 核对行数并切换。
4. **`EXPORT_MODE=json`**：Hive 执行 `export.sql` 写 `exp_*`；`load_mariadb package` 把各表打成 `$EXPORT_PKG_DIR/ji_ads_<批次>.tar.gz`（`EXPORT_PKG_DIR` 缺省 `$JI_HOME/run/packages`）。MariaDB 能 ping 通就直接 `load`；否则只告警并打印 `export_pending` 报告块（含包路径），节点仍成功退出。之后把包拿到能连 MariaDB 的机器上执行：

```bash
python -m jiwh.tools.load_mariadb load --package <包> --cnf <ji_ads.cnf>
```

**`load_mariadb` 要点**（子命令 `plan` / `swap` / `package` / `load` / `ping` / `runlog`，见文件头注释）：

- **连接只来自 `--cnf`**（my.cnf 风格 `[client]` 段），不接受命令行口令，也不打印口令。
- **包格式**：每表一个 `.jsonl` + `manifest.json`（格式版本、批次、dt、每表的分区、行数与列顺序）；每行是一个**按 manifest 列顺序排列的数组**。`NaN` / `Inf` 转为 `NULL`，并在报告块里按表计数（`nan_to_null` 列）。包内行数与 Hive 行数不一致时不出包。
- **装载**：`TRUNCATE t__stg` → 分批插入 → 逐表核对影子表行数 = 包内行数，任一不一致即不切换；manifest 格式不认识或缺失即拒绝导入。
- **防并发**：装载与切换前取 `GET_LOCK('ji_ads_load', 0)`，拿不到即退出，避免两个回流任务交错。
- **原子切换**：一条语句完成全部表 `RENAME TABLE t TO t__old, t__stg TO t, t__old TO t__stg, …`。多表 RENAME 是原子的，页面不会读到半套数据；上一版数据留在 `t__stg`，下一次导入前清空。切换后写 `ads_sync_batch`。
- **运行日志**：`runlog` 把 `logs/pipeline_run_log.tsv` 写入 `ji_ads.pipeline_run_log`，`line_hash`（主机 + 原始行的 sha1）唯一，`INSERT IGNORE` 去重，可反复同步。
- **授权按库给**：表级授权会随 RENAME 丢失，所以授权都在 `ji_ads.*` 上：`ji_loader` 为 `SELECT, INSERT, UPDATE, DELETE, CREATE, DROP, ALTER`，后端账号只读 `SELECT`（见 `ji_ads_mirror.sql` 文件头注释）。

**校验结果拉回**：`pull_review` 用 pymysql 从云端业务库只读账号拉取三张小表（人工校验记录全量；别名/黑名单与新技能只取 `status = 'approved'`），列契约见 `sql/mariadb/review_pull_contract.sql`；设了 `REVIEW_FROM_DIR` 时改读 S7 导出的 `review_record.jsonl` / `gov_alias.jsonl` / `gov_skill.jsonl`（缺哪个就当空）。输出整体覆盖 `stg/pull/*`，再由 `ods_pull_review.sql` 载入 ODS 当批分区。DataX 只用于 2 万行入仓与 ADS 回流。

### 8.3 三种连通情况（Q1 未确认，三条都已设计）

| 情况 | 入仓 | 回流 | 校验结果拉回 |
|---|---|---|---|
| VM 能 SSH 到云 | DataX | `EXPORT_MODE=datax`（隧道） | `pull_review` 经隧道 |
| VM 能出网但不能 SSH 到云 | DataX | `EXPORT_MODE=json`，包传到 Windows 或云端后运行 `load_mariadb load` | S7 导出文件 → `pull_review` 读文件 |
| VM 不能出网 | DataX | 同上（经共享目录或 scp 到 Windows） | 同上；大模型批处理改在 Windows 运行（Spec-2） |

---

## 9. 虚拟机协作协议

Agent 连不上虚拟机，所以每一步都是：**你运行脚本 → 把 JI-REPORT 块贴回对话 → Agent 判断与修正**。命令都在 `$JI_HOME` 下运行；第一次运行前先按 `conf/jobinsight.env.example` 填好 `conf/jobinsight.env`，并把机密文件放进 `$JI_SECRET_DIR`（权限 600）。

| 天 | 你运行 | 贴回 | Agent 据此确认 |
|---|---|---|---|
| D1 | `bash bin/probe_env.sh` | `probe_env` 报告块 | 见下方「probe_env 检查项」；据此回答 Q1（出网与 SSH）、定 `JSON_SERDE`、计数器上限与执行引擎 |
| D2 | `bash bin/load_source.sh`（等价于 `bin/run_py.sh jiwh.tools.sqlite_to_mariadb --sqlite "$SRC_SQLITE" --cnf "$SRC_CNF"`，额外参数如 `--all-versions` 原样透传） | 脚本打印的报告块：SQLite 读出行数与库内行数，按来源的行数与发布日期范围 | 源库行数 = 20,000，来源 17,366 / 2,634。脚本自己执行 `job_raw_db.sql` 建库建表；全量刷新在一个事务里完成（失败回滚）；缺省只取 `is_latest = 1` |
| D2 | `bash bin/init_warehouse.sh` | `init_warehouse` 报告块 | 6 个库、全部表建成 |
| D2 | 在云端执行 `sql/mariadb/ji_ads_mirror.sql` 并按文件头注释授权 | 建表结果 | 镜像表、影子表、同步批次表、运行日志表 |
| D2–D3 | `bin/run_py.sh jiwh.tools.flow_local azkaban/jobinsight_main.flow`（`LLM_ENABLED=0`；云端还没准备好时先设 `EXPORT_MODE=json`，导出包留在本机） | `check_env`、`ingest_ods`、`dq_check`、`collect_report` 报告块 | 34 项断言；block 未通过时按下表排查 |
| D3 | 一致率未达标时 `bash bin/dq_diff.sh <salary\|exp\|edu\|city> [dt]` | `dq_diff` 报告块（20 条样例） | 不一致样例，Agent 修正 SQL 后你用 `flow_local --from dwd_job_base` 续跑 |
| D4–D6 | 接入大模型：按 `spec2.md` §10 执行 | 见该节 | 技能覆盖率 ≥ 0.90 后把 `HV_skill_cov_severity` 改 `block` |
| D8 | `EXPORT_MODE=datax` 后 `bash bin/tunnel_up.sh`、`bash bin/export_mariadb.sh` | `export_mariadb` 相关报告块 | 回流表行数一致、`ads_sync_batch` 有记录 |
| D8 | `bash bin/pack_azkaban.sh` → 上传 `run/jobinsight_azkaban.zip` → 执行 `jobinsight_main` | `pack_azkaban` 报告块（包内文件清单）+ Azkaban 执行结果 + `collect_report` 报告块 | 一键全绿；保存 DAG 截图 |
| D13 | 在 S7 改一条别名后执行 `jobinsight_review_feedback`（`dt` 缺省 `latest`） | `collect_report` 报告块 | 回流后图表数字变化 |

**probe_env 检查项**（只读，不安装、不修改任何东西）：配置文件路径；操作系统与内核；CPU 与内存；根分区余量；java；hadoop；`fs.defaultFS`；`hdfs dfs -ls /`；YARN `RUNNING` 节点数；Hive `version()`；执行引擎；`mapreduce.job.counters.max`；向量化设置；两种 JsonSerDe 各建一张临时表写读中文；系统 `python3`；venv 的 Python 版本与 `ssl.OPENSSL_VERSION`；venv 模块；DataX 与所需插件；DataX 用的 Python；mysql 客户端；`job_raw_db` 连通与行数；Azkaban Web 状态码（`AZKABAN_URL`）；机密目录权限；云主机 DNS；SSH 连通；可选的 `LLM_PROBE_URL` HTTPS 连通。

**出错时**：运行 `bash bin/collect_report.sh [dt]`，整段贴回。它包含：本批运行日志的最后 60 行；最后一次事件仍是 `fail` 的节点（失败后已重跑成功的不算）的错误行与末尾 60 行，取自 `logs/nodes/<dt>/<节点>.log`；内存与磁盘余量。它**不输出**各层行数与 DQ 结果（这些在 `dq_check` 报告块里），也不输出任何口令。不要贴 `conf/jobinsight.env` 与 `$JI_SECRET_DIR` 里的文件，也不要贴整段 JD 正文。

**常见失败与对策**：

| 现象 | 对策 |
|---|---|
| `Counters limit exceeded … max=120` | 集群 `mapred-site.xml` 把 `mapreduce.job.counters.max` 调到 2000 后重启相关服务；`probe_env` 会报告当前值 |
| HiveServer2 `OutOfMemoryError` 或长时间无响应 | `JI_LOCAL_AUTO=false`，让任务交给 YARN；或调大 HiveServer2 堆内存 |
| 建 stg 表报 `ClassNotFoundException … hcatalog.data.JsonSerDe` | `JSON_SERDE=org.apache.hadoop.hive.serde2.JsonSerDe` 后重跑 `init_warehouse.sh` |
| `consistency_*` 未通过 | `dq_diff.sh` 取样例贴回 |
| `ods_rows` 未通过 | 核对 `HV_expect_ods_rows` 与 `load_source.sh` 打印的行数 |
| 某个节点失败 | 修复后 `bin/run_py.sh jiwh.tools.flow_local azkaban/jobinsight_main.flow --from <节点>` 续跑；`check_env` 失败时看它报告块里的 `FAIL` 项 |

---

## 10. 已知问题与限制

| 问题 | 影响 | 处理 |
|---|---|---|
| Hive 3.1.3 向量化 MapJoin 在 INSERT 中写错结果（mini-Hive 实测） | 画像表技能全部丢失 | `init.sql` 全局关闭向量化 |
| Tez/MR 计数器上限 120（mini-Hive 实测：9 路 UNION 超限） | 大 SQL 失败 | 集群设 `mapreduce.job.counters.max=2000`；DQ SQL 已拆成多条 INSERT |
| 本地模式任务占用 HiveServer2 堆内存（mini-Hive 实测 OOM 后服务卡死） | 节点失败或挂起 | `JI_LOCAL_AUTO=false` 或调大堆内存 |
| TEXTFILE 临时表遇到正文换行会拆行（mini-Hive 实测 543 行变 683 行） | 计数错误 | 默认 ORC + 临时表显式 `STORED AS ORC` |
| `collect_report.sh` 在 `set -e` / `pipefail` 下遇到 `grep` 无匹配即退出（mini 实测） | `report_and_refresh` 节点失败 | 已修正：报告脚本自身关闭 `-e` 与 `pipefail`，不会失败；只报告「最后一次事件仍是 `fail`」的节点，失败后已重跑成功的不再报 |
| hcatalog JsonSerDe 可能不在 HiveServer2 classpath | 交换层建表失败 | `JSON_SERDE` 可切 Hive 自带的 `org.apache.hadoop.hive.serde2.JsonSerDe`（未在虚拟机验证） |
| 旧规则分类器把「数字IC设计工程师」等归入 `product_ops_design`（关键词「设计」） | 类别分布与类别内技能失真（夹具中 PLC 主要出现在该类） | Spec-2 用大模型分类修正；在此之前文档注明 |
| R0 规则覆盖率低（约 0.36–0.45） | 技能类指标样本少 | Spec-2 大模型抽取；`skill_coverage` 先 warn |
| 城市档 `city_tier.csv` 由 Agent 整理 | 城市档口径 | D2 请你核对 19 个城市 |
| `is_llm_sampled` 的抽样比例 | 无 | Spec-2 已改为宏 `ji_llm_sampled`，由 `HV_llm_sample_permille` 控制（缺省 1000‰，即全部） |
| 发布时间多为刷新时间、各月份样本量悬殊 | 趋势易误读 | 渗透率 + 自适应时间窗 + Wilson 区间 + 横截面为主 |

---

## 附录 A：Agent 侧 mini-Hive 验证方法

**用途**：在交给虚拟机之前，校验 HiveQL 的语法与口径。它不验证 DataX、Azkaban、HDFS 权限、集群性能与 2 万行规模。

- `dev/minihive/` 下的文件只在 Agent 侧使用：容器起停脚本（`up.sh` / `down.sh`）、计数器上限配置（`conf/mapred-site.xml`）、夹具生成（`make_fixture.py`：旧仓库 `data/sample/jobs_sample_balanced_600.jsonl` → RAW 25 字段字符串，不添加任何个人信息）、夹具载入（`load_fixture.sql`，代替 DataX 写 ODS）、验证用配置（`minihive.env`：`JI_FS=local`、`INGEST_MODE=fixture`、`EXPORT_MODE=json`、`LLM_ENABLED=0`）。
- 夹具只有 550 行、少数月份，所以阈值按规模下调：`HV_expect_ods_rows=550`、`HV_min_window_n=100`、`HV_min_group_n=10`、`HV_min_prem_n=10`、`HV_min_city_n=15`、`HV_min_pair_all=5`、`HV_min_pair_cat=3`、`HV_min_skill_cov=0.30`、`HV_min_salary_cov=0.70`、`HV_min_profile_n=5`。
- 已验证范围见 §0.1；在 mini 环境中发现并已修正的问题见 §10 前五行。
