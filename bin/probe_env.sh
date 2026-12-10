#!/usr/bin/env bash
# D1 环境探测（只读，不安装、不修改任何东西）：bin/probe_env.sh，把整段报告块贴回对话。
# 未建 conf/jobinsight.env 时用模板里的缺省值探测。
JI_ENV_FILE="${JI_ENV_FILE:-$(cd "$(dirname "$0")/.." && pwd)/conf/jobinsight.env}"
[[ -f "$JI_ENV_FILE" ]] || JI_ENV_FILE="$(cd "$(dirname "$0")/.." && pwd)/conf/jobinsight.env.example"
export JI_ENV_FILE
source "$(dirname "$0")/env.sh"
set +eu +o pipefail   # 探测脚本逐项报告，不因单项失败或变量未配置而中止
row() { printf '%-28s %s\n' "$1" "$(echo "$2" | head -1 | cut -c1-160)"; }
try() { local out; out="$(set -o pipefail; eval "$2" 2>&1)"; local rc=$?; if (( rc == 0 )); then row "$1" "OK  ${out}"; else row "$1" "FAIL(rc=$rc) ${out}"; fi; }
bl() { $BEELINE -u "$HIVE_JDBC" -n "$HIVE_USER" --silent=true --showHeader=false --outputformat=tsv2 -e "$1" 2>&1 \
  | grep -vE 'SLF4J|log4j|^\s*$|WARN|^\[|No such file or directory|^(Connecting|Connected|Driver|Transaction isolation|Beeline version|Closing)' ; }

ji_report_begin "probe_env $(hostname)"
row conf "$JI_ENV_FILE"
row os "$(. /etc/os-release 2>/dev/null; echo "$PRETTY_NAME") kernel=$(uname -r)"
row cpu_mem "cpus=$(nproc) $(free -g | awk 'NR==2{print "mem_total_g="$2" avail_g="$7}')"
row disk_root "$(df -Ph / | awk 'NR==2{print $4" free of "$2}')"
try java "java -version 2>&1 | head -1"
try hadoop "hadoop version | head -1"
try fs.defaultFS "hdfs getconf -confKey fs.defaultFS"
try hdfs_ls_root "hdfs dfs -ls / | wc -l"
try yarn_nodes "yarn node -list 2>/dev/null | grep -c RUNNING"
try hive_version "bl 'select version()' | tail -1"
row hive_engine "$(bl 'set hive.execution.engine' | tail -1)"
row counters_max "$(bl 'set mapreduce.job.counters.max' | tail -1)"
row hs2_vectorized "$(bl 'set hive.vectorized.execution.enabled' | tail -1)"
for serde in org.apache.hive.hcatalog.data.JsonSerDe org.apache.hadoop.hive.serde2.JsonSerDe; do
  out="$(bl "CREATE TEMPORARY TABLE ji_probe_json (a STRING, b INT) ROW FORMAT SERDE '$serde' STORED AS TEXTFILE;
             INSERT INTO ji_probe_json VALUES ('中文', 1); SELECT concat(a, ':', b) FROM ji_probe_json;" | tail -1)"
  row "serde ${serde##*.hive.}" "$out"
done
row python_system "$(python3 --version 2>&1)"
try venv_python "'$JI_VENV/bin/python' -c 'import sys, ssl; print(sys.version.split()[0], ssl.OPENSSL_VERSION)'"
try venv_modules "'$JI_VENV/bin/python' -c 'import jiwh, jobclean, networkx, pymysql, yaml, httpx, openpyxl, jiwh.llm.extract; print(\"jiwh jobclean networkx pymysql yaml httpx openpyxl jiwh.llm\")'"
try datax "ls '$DATAX_HOME/bin/datax.py' && ls '$DATAX_HOME/plugin/reader' '$DATAX_HOME/plugin/writer' | grep -E 'mysqlreader|hdfsreader|hdfswriter|mysqlwriter' | tr '\n' ' '"
try datax_python "'$DATAX_PYTHON' --version 2>&1"
try mysql_client "mysql --version"
[[ -s "${SRC_CNF:-}" ]] && try job_raw_db "mysql --defaults-extra-file='$SRC_CNF' -N -e 'select version(), (select count(*) from job_raw)'" || row job_raw_db "SKIP 未配置 SRC_CNF"
try azkaban_web "curl -s -o /dev/null -w '%{http_code}' --max-time 5 '${AZKABAN_URL:-http://localhost:8081}/'"
try secret_dir "stat -c '%a %U' '$JI_SECRET_DIR'"
host="${TUNNEL_SSH#*@}"
try cloud_dns "getent hosts '$host' | awk '{print \$1}'"
[[ -f "${TUNNEL_KEY:-}" ]] && try cloud_ssh "ssh -i '$TUNNEL_KEY' -o BatchMode=yes -o ConnectTimeout=8 -o StrictHostKeyChecking=yes '$TUNNEL_SSH' true && echo reachable" \
  || row cloud_ssh "SKIP 未配置隧道密钥"
[[ -n "${LLM_PROBE_URL:-}" ]] && try internet_https "curl -s -o /dev/null -w '%{http_code}' --max-time 8 '$LLM_PROBE_URL'" || row internet_https "SKIP 未配置 LLM_PROBE_URL"
ji_report_end probe_env
