#!/usr/bin/env bash
# 节点 export_mariadb：Hive（各表 <= dt 的最新分区）→ 云端 MariaDB ji_ads 影子表 → 行数核对 → 一条 RENAME 原子切换 → ads_sync_batch。
# 用法：bin/export_mariadb.sh [dt] [逗号分隔的 MySQL 表名，缺省全部回流表]
#   EXPORT_MODE=datax：经 SSH 隧道，DataX hdfsreader(ORC) → mysqlwriter 写 <表>__stg，再 load_mariadb swap
#   EXPORT_MODE=json ：Hive 写 jobinsight_stg.exp_<表>（JSON Lines）→ 打包；能连上 MariaDB 就直接导入，否则把包交给能连的机器执行 load
source "$(dirname "$0")/env.sh"
JI_DT="$(ji_dt "${1:-}")"; tables="${2:-}"
batch="${JI_DT}_$(date +%Y%m%d%H%M%S)"
rel="run/export/$batch"; work="$JI_HOME/$rel"; mkdir -p "$work"
ji_py -m jiwh.tools.load_mariadb plan --repo "$JI_HOME" --dt "$JI_DT" ${tables:+--tables "$tables"} \
  --out "$work/plan.tsv" --count-sql "$work/count.sql" --export-sql "$work/export.sql"
"$JI_HOME/bin/run_hive.sh" "$rel/count.sql" "$JI_DT" | awk -F'\t' 'NF == 2 && $2 ~ /^[0-9]+$/' > "$work/counts.tsv"
[[ "$(wc -l < "$work/counts.tsv")" == "$(wc -l < "$work/plan.tsv")" ]] || { ji_log fail "export: 行数统计不完整"; exit 1; }

case "${EXPORT_MODE:-datax}" in
  datax)
    "$JI_HOME/bin/tunnel_up.sh"
    job="$(umask 077; mktemp "$JI_SECRET_DIR/datax.XXXXXX.json")"; trap 'rm -f "$job"' EXIT
    exec 4< "$work/plan.tsv"
    while IFS=$'\t' read -r -u 4 mysql_table _ _ part_dt; do
      tbl_n="$(awk -F'\t' -v t="$mysql_table" '$1 == t {print $2}' "$work/counts.tsv")"
      if [[ "${tbl_n:-0}" == "0" ]]; then
        ji_log skip "datax $mysql_table (0 rows, truncate stg)"
        mysql --defaults-extra-file="$ADS_CNF" -e "TRUNCATE TABLE \`${mysql_table}__stg\`" \
          || { ji_log fail "truncate ${mysql_table}__stg"; exit 1; }
        continue
      fi
      ji_py -m jiwh.tools.gen_export --repo "$JI_HOME" --datax "$mysql_table" --dt "$part_dt" --wh "$JI_WH" \
        --default-fs "$HDFS_DEFAULT_FS" --cnf "$ADS_CNF" > "$job"
      ji_log start "datax $mysql_table"
      "$DATAX_PYTHON" "$DATAX_HOME/bin/datax.py" "$job" 2>&1 \
        | sed -E 's/("password"[[:space:]]*:[[:space:]]*")[^"]*"/\1***"/' >> "$(ji_node_log)" \
        || { ji_log fail "datax $mysql_table"; exit 1; }
    done
    ji_py -m jiwh.tools.load_mariadb swap --plan "$work/plan.tsv" --counts "$work/counts.tsv" --cnf "$ADS_CNF" \
      --mode datax --batch "$batch" --dt "$JI_DT"
    ;;
  json)
    "$JI_HOME/bin/run_hive.sh" "$rel/export.sql" "$JI_DT" > /dev/null
    mkdir -p "$EXPORT_PKG_DIR"; pkg="$EXPORT_PKG_DIR/ji_ads_$batch.tar.gz"
    ji_py -m jiwh.tools.load_mariadb package --plan "$work/plan.tsv" --counts "$work/counts.tsv" --dt "$JI_DT" \
      --batch "$batch" --out "$pkg"
    if [[ -s "${ADS_CNF:-}" ]] && ji_py -m jiwh.tools.load_mariadb ping --cnf "$ADS_CNF" > /dev/null 2>&1; then
      ji_py -m jiwh.tools.load_mariadb load --package "$pkg" --cnf "$ADS_CNF"
    else
      ji_log warn "export: MariaDB 不可达，导出包 $pkg 待在可连接的机器上执行 load"
      ji_report_begin "export_pending"; echo "package $pkg"; ji_report_end export_pending
    fi
    ;;
  *) echo "未知 EXPORT_MODE=$EXPORT_MODE" >&2; exit 2 ;;
esac
ji_log done "export: batch $batch"
