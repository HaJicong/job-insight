#!/usr/bin/env bash
# 出错或跑完后执行：bin/collect_report.sh [dt]，把整段报告块贴回对话。
# 内容：本批运行日志、各节点耗时、最近一次失败节点的错误行与末尾 60 行、资源余量。不含任何口令与密钥。
source "$(dirname "$0")/env.sh"
set +e +o pipefail   # 报告脚本自身不因 grep 无匹配等原因失败
JI_DT="$(ji_dt "${1:-}" 2>/dev/null || echo "$JI_DT")"
runlog="$JI_LOG_DIR/pipeline_run_log.tsv"
ji_report_begin "collect_report dt=$JI_DT host=$(hostname)"
echo "## run log (dt=$JI_DT, last 60)"
awk -F'\t' -v d="$JI_DT" '$2 == d' "$runlog" 2>/dev/null | tail -60
# 只报告「最后一次事件仍是 fail」的节点（失败后已重跑成功的不算）
last_fail="$(awk -F'\t' -v d="$JI_DT" '$2 == d && ($4 == "fail" || $4 == "done") {e[$3] = $4; t[$3] = NR}
  END {for (n in e) if (e[n] == "fail") print t[n] "\t" n}' "$runlog" 2>/dev/null | sort -n | tail -1 | cut -f2)"
if [[ -n "$last_fail" ]]; then
  f="$JI_LOG_DIR/nodes/$JI_DT/$last_fail.log"
  echo "## last failed node: $last_fail"
  if [[ -f "$f" ]]; then
    echo "### error lines"; grep -nE 'Error|ERROR|Exception|FAILED|Traceback' "$f" | grep -v 'SLF4J' | tail -20
    echo "### tail"; grep -vE 'SLF4J|^\s*$' "$f" | tail -60 | cut -c1-400
  fi
fi
echo "## resources"; free -m | head -2; df -Ph "$JI_LOG_DIR" | tail -1
ji_report_end collect_report
