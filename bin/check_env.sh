#!/usr/bin/env bash
# 节点 check_env：Flow 开头的快速门禁，任何一项不满足就失败，避免跑到一半才报错。
source "$(dirname "$0")/env.sh"
fail=0
check() { if eval "$2" > /dev/null 2>&1; then echo "OK    $1"; else echo "FAIL  $1"; fail=1; fi; }
ji_report_begin "check_env dt=${1:-$JI_DT}"
check "HiveServer2 可连接" "$BEELINE -u '$HIVE_JDBC' -n '$HIVE_USER' --silent=true -e 'select 1'"
if [[ "$JI_FS" == local ]]; then check "数仓根目录存在" "test -d '$JI_WH'"; else check "数仓根目录存在" "hdfs dfs -test -d '$JI_WH'"; fi
check "Python 环境" "'$JI_VENV/bin/python' -c 'import jiwh, jobclean, networkx, pymysql, yaml'"
check "日志目录剩余空间 > 2GB" "[ \$(df -Pk '$JI_LOG_DIR' | awk 'NR==2{print \$4}') -gt 2097152 ]"
check "机密目录权限 700" "[ ! -d '$JI_SECRET_DIR' ] || [ \$(stat -c %a '$JI_SECRET_DIR') = 700 ]"
if [[ "${INGEST_MODE:-datax}" == datax ]]; then
  check "DataX 可用" "test -f '$DATAX_HOME/bin/datax.py'"
  check "源库连接配置" "test -s '$SRC_CNF'"
fi
if [[ "${EXPORT_MODE:-datax}" == datax ]]; then
  check "SSH 隧道与云端 MariaDB" "'$JI_HOME/bin/tunnel_up.sh'"
fi
if [[ "${LLM_ENABLED:-0}" == 1 ]]; then
  check "大模型密钥文件存在且权限 600" "[ \$(stat -c %a '$LLM_ENV_FILE') = 600 ]"
  check "大模型模块与供应商配置" "'$JI_VENV/bin/python' -c 'import httpx, jiwh.llm.extract; from jiwh.llm.config import load_settings; s = load_settings(); [s.provider(n) for n in s.extract_systems]'"
fi
ji_report_end check_env
(( fail == 0 )) || { ji_log fail "check_env"; exit 1; }
ji_log done "check_env"
