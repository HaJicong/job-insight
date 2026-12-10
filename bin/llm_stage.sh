#!/usr/bin/env bash
# 大模型相关节点的统一入口：bin/llm_stage.sh <extract|ground|suggest|eval> [dt]
# LLM_ENABLED != 1 时直接跳过（只用规则抽取 R0），下游照常运行。模块由 Spec-2 提供：jiwh.llm.<step>。
source "$(dirname "$0")/env.sh"
step="$1"; JI_DT="$(ji_dt "${2:-}")"
if [[ "${LLM_ENABLED:-0}" != 1 ]]; then ji_log skip "llm $step (LLM_ENABLED=0)"; exit 0; fi
[[ "$(stat -c %a "$LLM_ENV_FILE")" == 600 ]] || { echo "$LLM_ENV_FILE 权限须为 600" >&2; exit 2; }
set -a; source "$LLM_ENV_FILE"; set +a       # Key 只进本进程环境，不写日志、不进 Azkaban 项目包
ji_py -c "import jiwh.llm.$step" 2>/dev/null || { echo "jiwh.llm.$step 不存在：Spec-2 尚未落地，先设 LLM_ENABLED=0" >&2; exit 2; }
exec "$JI_HOME/bin/run_py.sh" "jiwh.llm.$step" --dt "$JI_DT"
