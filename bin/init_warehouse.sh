#!/usr/bin/env bash
# 一次性（可重复执行）：建库建表。全部 CREATE ... IF NOT EXISTS，已有表不受影响；表结构变更时先 DROP 对应外部表再执行（数据目录保留）。
source "$(dirname "$0")/env.sh"
[[ "$JI_FS" == local ]] && mkdir -p "$JI_WH" || hdfs dfs -mkdir -p "$JI_WH"
for f in "$JI_HOME"/warehouse/ddl/[0-9]*.sql; do
  "$JI_HOME/bin/run_hive.sh" "warehouse/ddl/$(basename "$f")" > /dev/null
done
ji_report_begin init_warehouse
$BEELINE -u "$HIVE_JDBC" -n "$HIVE_USER" --silent=true --showHeader=false --outputformat=tsv2 -e "
  SHOW TABLES IN jobinsight_ods; SHOW TABLES IN jobinsight_dim; SHOW TABLES IN jobinsight_dwd;
  SHOW TABLES IN jobinsight_dws; SHOW TABLES IN jobinsight_ads; SHOW TABLES IN jobinsight_stg;" 2>/dev/null \
  | grep -vE '^\s*$' | awk '{n++} END {print "tables", n}'
ji_report_end init_warehouse
