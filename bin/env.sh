#!/usr/bin/env bash
# 公共环境：所有 bin/*.sh 的第一行 source 它。配置来自 conf/jobinsight.env（不入库，模板见 conf/jobinsight.env.example）；
# 机密只放在仓库外 ~/.jobinsight/（权限 600），这里只记录文件路径。
set -euo pipefail
JI_HOME="${JI_HOME:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
: "${JI_ENV_FILE:=$JI_HOME/conf/jobinsight.env}"
# 调用前已在环境里给出的 HV_*（阈值）与 JI_DT 优先于配置文件，便于单次覆盖：HV_min_city_n=30 bin/run_hive.sh ...
_ji_pre="$(for v in $(compgen -v HV_ || true) $([[ -n "${JI_DT:-}" ]] && echo JI_DT); do declare -p "$v"; done)"
[[ -f "$JI_ENV_FILE" ]] && source "$JI_ENV_FILE"
eval "$_ji_pre"; unset _ji_pre
: "${HV_llm_sample_permille:=1000}"          # 旧配置文件没有这一项时的缺省（全部进入大模型抽取）
for _v in $(compgen -v HV_ || true); do export "$_v"; done   # Python 节点也读这些阈值
for _v in $(compgen -v LLM_ || true); do export "$_v"; done  # 大模型节点的运行参数（不含 Key：Key 只在 LLM_ENV_FILE 里）
: "${JI_SQL_HOME:=$JI_HOME}"                  # beeline 看到的仓库路径（mini-Hive 容器里是 /work/repo）
: "${JI_WH:=/jobinsight/wh}"                  # 数仓根目录（Python 侧看到的路径；虚拟机上是 HDFS 路径）
: "${JI_WH_HIVE:=$JI_WH}"                     # Hive 侧看到的路径（只有 mini-Hive 容器不同）
: "${JI_FS:=hdfs}"
: "${JI_ORC_CODEC:=ZLIB}"
: "${JI_DT:=$(date +%F)}"
: "${HIVE_JDBC:=jdbc:hive2://localhost:10000}"
: "${HIVE_USER:=$(whoami)}"
: "${BEELINE:=beeline}"
: "${JI_VENV:=/opt/jobinsight/venv}"
: "${JI_SECRET_DIR:=$HOME/.jobinsight}"
: "${JI_LOG_DIR:=$JI_HOME/logs}"
: "${INGEST_MODE:=datax}"; : "${EXPORT_MODE:=datax}"; : "${LLM_ENABLED:=0}"
: "${EXPORT_PKG_DIR:=$JI_HOME/run/packages}"
export INGEST_MODE EXPORT_MODE LLM_ENABLED EXPORT_PKG_DIR EVAL_DIR JI_HOME JI_SQL_HOME JI_WH JI_WH_HIVE JI_ENV_FILE JI_FS JI_ORC_CODEC JI_DT HIVE_JDBC HIVE_USER BEELINE JI_VENV JI_SECRET_DIR JI_LOG_DIR
mkdir -p "$JI_LOG_DIR"

# 运行日志：一行一事件，report_and_refresh 节点同步到云端 data_pipeline_run_log
ji_log() {
  local node="${JI_NODE:-manual}"
  printf '%s\t%s\t%s\t%s\t%s\n' "$(date '+%F %T')" "${JI_DT}" "$node" "$1" "${2:-}" >> "$JI_LOG_DIR/pipeline_run_log.tsv"
  echo "[$(date '+%T')] $node $1 ${2:-}" >&2
}

# 粘贴回报块：虚拟机上跑完一步后，把两条分隔线之间的内容整段贴回对话
ji_report_begin() { echo "===== JI-REPORT BEGIN $1 $(date '+%F %T') ====="; }
ji_report_end() { echo "===== JI-REPORT END $1 ====="; }

# 批次日期：缺省取 JI_DT；传 latest 时取 dwd_job_detail 已有的最新分区（回流 Flow 只重算最近一批，不新开批次）
ji_dt() {
  local d="${1:-$JI_DT}"
  if [[ "$d" == latest ]]; then
    if [[ "$JI_FS" == local ]]; then
      d="$(ls -1 "$JI_WH/dwd/dwd_job_detail" 2>/dev/null | sed -n 's/^dt=//p' | sort | tail -1)"
    else
      d="$(hdfs dfs -ls -C "$JI_WH/dwd/dwd_job_detail" 2>/dev/null | sed -n 's#.*/dt=##p' | sort | tail -1)"
    fi
    [[ -n "$d" ]] || { echo "dwd_job_detail 还没有任何分区，先跑主 Flow" >&2; return 2; }
  fi
  [[ "$d" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]] || { echo "批次日期格式应为 YYYY-MM-DD：$d" >&2; return 2; }
  echo "$d"
}

ji_py() { "$JI_VENV/bin/python" "$@"; }

# 节点日志：logs/nodes/<dt>/<节点>.log（run_hive / run_py 的完整输出），collect_report 出错时截取
ji_node_log() {
  local f="$JI_LOG_DIR/nodes/${JI_DT}/${JI_NODE:-manual}.log"
  mkdir -p "$(dirname "$f")"; echo "$f"
}

JI_DT="$(ji_dt "$JI_DT")"; export JI_DT     # 统一把 latest 解析成具体日期并校验格式（Python 节点与日志都用解析后的值）
