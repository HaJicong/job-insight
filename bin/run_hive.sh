#!/usr/bin/env bash
# 用法：bin/run_hive.sh <相对仓库根的 SQL 文件> [dt]
# 统一载入 warehouse/common/init.sql（会话设置 + 清洗宏），并把 conf 中的 HV_* 变量作为 --hivevar 传入。
source "$(dirname "$0")/env.sh"
sql="$1"; JI_DT="$(ji_dt "${2:-}")"
if [[ "${JI_HIVE_SERIAL:-0}" == 1 ]]; then
  exec 9>"$JI_LOG_DIR/.hive_beeline.lock"
  flock 9
fi
init_sql="$JI_SQL_HOME/warehouse/common/init.sql"
tmp_init=""
if [[ -n "${HIVE_ADD_JARS:-}" ]]; then
  tmp_init="$(mktemp)"
  trap 'rm -f "$tmp_init"' EXIT
  for _j in ${HIVE_ADD_JARS//,/ }; do
    [[ -f "$_j" ]] && printf 'ADD JAR %s;\n' "$_j" >> "$tmp_init"
  done
  cat "$init_sql" >> "$tmp_init"
  init_sql="$tmp_init"
fi
args=(-u "$HIVE_JDBC" -n "$HIVE_USER" --silent=true --outputformat=tsv2
      --hivevar "dt=$JI_DT" --hivevar "wh=$JI_WH_HIVE" --hivevar "orc_codec=$JI_ORC_CODEC" --hivevar "local_auto=${JI_LOCAL_AUTO:-true}"
      --hivevar "json_serde=${JSON_SERDE:-org.apache.hive.hcatalog.data.JsonSerDe}")
for v in $(compgen -v HV_ || true); do args+=(--hivevar "${v#HV_}=${!v}"); done
# 额外 beeline 参数（如 --hiveconf hive.execution.engine=mr），写在 conf 的 HIVE_EXTRA_ARGS
read -r -a extra <<< "${HIVE_EXTRA_ARGS:-}"
args+=("${extra[@]}")
ji_log start "$sql"
start=$(date +%s)
log="$(ji_node_log)"
if $BEELINE "${args[@]}" -i "$init_sql" -f "$JI_SQL_HOME/$sql" 2>&1 | tee -a "$log"; then
  ji_log done "$sql $(( $(date +%s) - start ))s"
else
  rc=$?; ji_log fail "$sql rc=$rc"; exit "$rc"
fi
