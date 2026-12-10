#!/usr/bin/env bash
# 节点 pull_review：云端人工校验与审批结果 → 交换文件 → ODS（review_record / gov_alias / gov_skill）。
# 正常：经隧道直连云端业务库（REVIEW_CNF）；降级：设 REVIEW_FROM_DIR 为 S7 导出文件所在目录。
source "$(dirname "$0")/env.sh"
JI_DT="$(ji_dt "${1:-}")"
if [[ -n "${REVIEW_FROM_DIR:-}" ]]; then
  "$JI_HOME/bin/run_py.sh" jiwh.tools.pull_review --dt "$JI_DT" --from-dir "$REVIEW_FROM_DIR"
else
  "$JI_HOME/bin/tunnel_up.sh"
  "$JI_HOME/bin/run_py.sh" jiwh.tools.pull_review --dt "$JI_DT" --cnf "$REVIEW_CNF"
fi
"$JI_HOME/bin/run_hive.sh" warehouse/dml/ods/ods_pull_review.sql "$JI_DT" > /dev/null
