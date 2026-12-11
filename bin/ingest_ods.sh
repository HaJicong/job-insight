#!/usr/bin/env bash
# 节点 ingest_ods：master MariaDB job_raw_db.job_raw → DataX（mysqlreader → hdfswriter ORC）→ ods_job_raw 当批分区 → 行数核对。
# INGEST_MODE=fixture 只用于 Agent 侧 mini-Hive：用旧仓库 600 条样本（去重后 550 行）代替 DataX。
source "$(dirname "$0")/env.sh"
JI_DT="$(ji_dt "${1:-}")"
part="$JI_WH/ods/ods_job_raw/dt=$JI_DT"
case "${INGEST_MODE:-datax}" in
  datax)
    src_n="$(mysql --defaults-extra-file="$SRC_CNF" -N -e 'SELECT count(*) FROM job_raw')"
    hdfs dfs -rm -r -f -skipTrash "$part" > /dev/null; hdfs dfs -mkdir -p "$part"
    job="$(umask 077; mktemp "$JI_SECRET_DIR/datax.XXXXXX.json")"; trap 'rm -f "$job"' EXIT
    ji_py -m jiwh.tools.datax_render --template "$JI_HOME/datax/ingest_job_raw.json" --cnf "$SRC_CNF" \
      --set "dt=$JI_DT" --set "wh=$JI_WH" --set "defaultFS=$HDFS_DEFAULT_FS" > "$job"
    ji_log start "datax ingest_job_raw"
    # DataX 自身会把 password 打码；这里再兜底一次，节点日志里不出现口令
    "$DATAX_PYTHON" "$DATAX_HOME/bin/datax.py" "$job" 2>&1 | sed -E 's/("password"[[:space:]]*:[[:space:]]*")[^"]*"/\1***"/' | tee -a "$(ji_node_log)" | tail -15
    ;;
  fixture)
    src_n="$(wc -l < "$FIXTURE_JSONL")"
    mkdir -p "$JI_WH/stg/dev_fixture"
    ji_py "$JI_HOME/dev/minihive/make_fixture.py" "$FIXTURE_JSONL" "$JI_WH/stg/dev_fixture/fixture.jsonl" > /dev/null
    "$JI_HOME/bin/run_hive.sh" dev/minihive/load_fixture.sql "$JI_DT" > /dev/null
    ;;
  *) echo "未知 INGEST_MODE=$INGEST_MODE" >&2; exit 2 ;;
esac
ods_n="$("$JI_HOME/bin/run_hive.sh" warehouse/dml/ods/ods_add_partition.sql "$JI_DT" | awk -F'\t' '$1 == "ods_job_raw_rows" {print $2}')"
ji_report_begin "ingest_ods dt=$JI_DT mode=${INGEST_MODE:-datax}"
echo "source_rows $src_n"; echo "ods_rows    $ods_n"
ji_report_end ingest_ods
[[ -n "$ods_n" && "$ods_n" == "$src_n" ]] || { ji_log fail "ingest: source=$src_n ods=$ods_n"; exit 1; }
ji_log done "ingest: $ods_n rows"
