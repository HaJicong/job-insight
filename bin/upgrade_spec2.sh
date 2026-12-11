#!/usr/bin/env bash
# 一次性：已按 Spec-1 建过表的数仓升级到 Spec-2 表结构（新建 init_warehouse 的不用跑）。可重复执行。
# 云端 MariaDB 另按 sql/mariadb/ji_ads_mirror.sql 文件头说明，DROP srv_job_detail、skill_candidate、ads_llm_eval 的 t 与 t__stg 后重新执行该文件。
source "$(dirname "$0")/env.sh"
"$JI_HOME/bin/run_hive.sh" warehouse/upgrade/spec2_drop.sql > /dev/null
"$JI_HOME/bin/init_warehouse.sh"
"$JI_HOME/bin/run_hive.sh" warehouse/upgrade/spec2_msck.sql > /dev/null
ji_log done "upgrade_spec2"
