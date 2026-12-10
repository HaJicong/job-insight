#!/usr/bin/env bash
# 节点 dq_check：运行断言 SQL，打印结果（可直接贴回对话），存在 block 级未通过项时以 1 退出让 Flow 失败。
source "$(dirname "$0")/env.sh"
JI_DT="$(ji_dt "${1:-}")"
"$JI_HOME/bin/run_hive.sh" warehouse/dq/dq_check.sql "$JI_DT"
out="$(mktemp)"; trap 'rm -f "$out"' EXIT
$BEELINE -u "$HIVE_JDBC" -n "$HIVE_USER" --silent=true --showHeader=false --outputformat=tsv2 \
  -e "SELECT check_id, severity, passed, value, op, threshold, metric FROM jobinsight_ads.ads_data_quality WHERE dt = '$JI_DT' ORDER BY passed, severity, check_id" \
  2>/dev/null | grep -vE '^\s*$' > "$out"
ji_report_begin "dq_check dt=$JI_DT"
column -t -s $'\t' "$out" 2>/dev/null || cat "$out"
ji_report_end dq_check
failed=$(awk -F'\t' '$2 == "block" && $3 == "0"' "$out" | wc -l)
total=$(wc -l < "$out")
if (( total == 0 )); then ji_log fail "dq: no rows"; exit 1; fi
if (( failed > 0 )); then ji_log fail "dq: $failed block checks failed"; exit 1; fi
ji_log done "dq: $total checks, 0 block failures"
