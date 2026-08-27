#!/usr/bin/env bash
# Run in CentOS7 VM:
# Generate and run DataX jobs that sync Spark clean detail and analysis CSV outputs to MariaDB.

set -euo pipefail

LOCAL_PROJECT_ROOT="${LOCAL_PROJECT_ROOT:-/home/hadoop/job-insight}"
DATAX_HOME="${DATAX_HOME:-/opt/module/datax}"
MYSQL_HOST="${MYSQL_HOST:-127.0.0.1}"
MYSQL_PORT="${MYSQL_PORT:-3306}"
MYSQL_DB="${MYSQL_DB:-job_insight}"
MYSQL_USER="${MYSQL_USER:-root}"
HDFS_DEFAULT_FS="${HDFS_DEFAULT_FS:-hdfs://master:9000}"
HDFS_ANALYSIS_TABULAR_ROOT="${HDFS_ANALYSIS_TABULAR_ROOT:-/job-insight/analysis_tabular/v1}"
HDFS_CLEAN_TABULAR_ROOT="${HDFS_CLEAN_TABULAR_ROOT:-/job-insight/clean_tabular/v1}"
JOB_DIR="${JOB_DIR:-${LOCAL_PROJECT_ROOT}/runtime/datax/jobs/analysis_v1}"

if [ -z "${MYSQL_PASSWORD:-}" ]; then
  echo "ERROR: MYSQL_PASSWORD is not set. Do not write passwords into repository files." >&2
  echo "Example: export MYSQL_PASSWORD='your_password'" >&2
  exit 1
fi

if [ ! -f "${LOCAL_PROJECT_ROOT}/scripts/datax/generate_analysis_jobs.py" ]; then
  echo "ERROR: generator not found under ${LOCAL_PROJECT_ROOT}" >&2
  exit 2
fi

if [ ! -f "${DATAX_HOME}/bin/datax.py" ]; then
  echo "ERROR: DataX not found: ${DATAX_HOME}/bin/datax.py" >&2
  exit 3
fi

cd "${LOCAL_PROJECT_ROOT}"

python3 scripts/datax/generate_analysis_jobs.py \
  --output-dir "${JOB_DIR}" \
  --hdfs-default-fs "${HDFS_DEFAULT_FS}" \
  --hdfs-root "${HDFS_ANALYSIS_TABULAR_ROOT}" \
  --clean-hdfs-root "${HDFS_CLEAN_TABULAR_ROOT}" \
  --mysql-host "${MYSQL_HOST}" \
  --mysql-port "${MYSQL_PORT}" \
  --mysql-db "${MYSQL_DB}" \
  --mysql-user "${MYSQL_USER}" \
  --mysql-password "${MYSQL_PASSWORD}"

for job in "${JOB_DIR}"/*.json; do
  echo "Running DataX job: ${job}"
  python "${DATAX_HOME}/bin/datax.py" "${job}"
done

echo "Done. Synced analysis tables into ${MYSQL_HOST}:${MYSQL_PORT}/${MYSQL_DB}"
