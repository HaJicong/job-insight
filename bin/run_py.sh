#!/usr/bin/env bash
# 用法：bin/run_py.sh <python 模块> [参数...]   例：bin/run_py.sh jiwh.nodes.build_window --min-n 1500
# Python 节点自己经 jiwh.whio 读写 HDFS 交换目录；这里只负责环境与日志。
source "$(dirname "$0")/env.sh"
mod="$1"; shift
PY="$JI_VENV/bin/python"
[[ -x "$PY" ]] || { echo "找不到 $PY（conf 里设置 JI_VENV）" >&2; exit 2; }
ji_log start "py $mod"
start=$(date +%s)
log="$(ji_node_log)"
if "$PY" -m "$mod" "$@" 2>&1 | tee -a "$log"; then
  ji_log done "py $mod $(( $(date +%s) - start ))s"
else
  rc=$?; ji_log fail "py $mod rc=$rc"; exit "$rc"
fi
