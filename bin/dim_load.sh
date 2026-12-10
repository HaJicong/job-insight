#!/usr/bin/env bash
# 节点 dim_load：上传 dims/*.csv 种子到 stg/seed/<名称>/，再运行 dim_load.sql 生成 DIM 当批分区。
source "$(dirname "$0")/env.sh"
JI_DT="$(ji_dt "${1:-}")"
seeds=(dim_category dim_education dim_bucket dim_city dim_city_alias industry_rules
       skill_seed skill_alias_seed skill_relation_seed skill_blocklist_seed skill_l1)
for s in "${seeds[@]}"; do
  src="$JI_HOME/dims/$s.csv"
  [[ -s "$src" ]] || { echo "缺少种子文件 $src" >&2; exit 2; }
  if [[ "$JI_FS" == local ]]; then
    mkdir -p "$JI_WH/stg/seed/$s" && cp "$src" "$JI_WH/stg/seed/$s/$s.csv"
  else
    hdfs dfs -mkdir -p "$JI_WH/stg/seed/$s"
    hdfs dfs -put -f "$src" "$JI_WH/stg/seed/$s/$s.csv"
  fi
done
ji_log seeds "${#seeds[@]} files"
"$JI_HOME/bin/run_hive.sh" warehouse/dml/dim/dim_load.sql "$JI_DT"
