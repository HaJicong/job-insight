#!/usr/bin/env bash
# 大模型相关步骤的统一入口：
#   bin/llm_stage.sh <extract|ground|suggest> [dt]   主 Flow 节点；LLM_ENABLED != 1 时跳过（只用规则 R0），extract 跳过时顺带清空上一批大模型输出，避免串批
#   bin/llm_stage.sh eval [dt]                       评测 Flow 节点（专门启动的 Flow，不看 LLM_ENABLED）
#   bin/llm_stage.sh probe [dt]                      每个供应商发一次极小请求，核对 Key、模型名与 JSON 模式
#   bin/llm_stage.sh gold <sample|workbook|import|agree> [参数...]   金标准工具（workbook 会调用模型，所以也经这里载入 Key）
# 供应商与模型见 conf/llm_providers.yaml；Key 只在 $LLM_ENV_FILE（600），只载入本进程环境，不写日志、不进 Azkaban 项目包。
source "$(dirname "$0")/env.sh"
step="${1:-}"; shift || true
case "$step" in
  extract|ground|suggest|eval|probe) JI_DT="$(ji_dt "${1:-}")" ;;
  gold) ;;
  *) echo "用法：llm_stage.sh <extract|ground|suggest|eval|probe> [dt] | gold <sample|workbook|import|agree> [参数...]" >&2; exit 2 ;;
esac
if [[ "${LLM_ENABLED:-0}" != 1 && "$step" =~ ^(extract|ground|suggest)$ ]]; then
  [[ "$step" == extract ]] && "$JI_HOME/bin/run_py.sh" jiwh.llm.reset
  ji_log skip "llm $step (LLM_ENABLED=0)"; exit 0
fi
[[ -f "$LLM_ENV_FILE" && "$(stat -c %a "$LLM_ENV_FILE")" == 600 ]] || { echo "$LLM_ENV_FILE 不存在或权限不是 600" >&2; exit 2; }
set -a; source "$LLM_ENV_FILE"; set +a
case "$step" in
  gold) exec "$JI_HOME/bin/run_py.sh" jiwh.llm.gold "$@" ;;
  eval|probe) exec "$JI_HOME/bin/run_py.sh" "jiwh.llm.$step" --dt "$JI_DT" ;;   # 这两步自己输出报告块
esac
ji_report_begin "llm_$step dt=$JI_DT"
"$JI_HOME/bin/run_py.sh" "jiwh.llm.$step" --dt "$JI_DT"
if [[ "$step" == extract ]]; then   # Python 直接写分区目录，这里登记分区并按系统数行
  out="$("$JI_HOME/bin/run_hive.sh" warehouse/dml/ods/ods_llm_partition.sql "$JI_DT")"   # Hive 失败时 set -e 在这里退出
  grep '^ods_llm_extract_raw_rows' <<< "$out" || true
fi
ji_report_end "llm_$step"
