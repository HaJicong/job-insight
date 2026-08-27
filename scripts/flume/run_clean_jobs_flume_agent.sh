#!/usr/bin/env bash
# Run in CentOS7 VM:
# Start the Flume agent that writes clean JSONL events from spooldir to HDFS.

set -euo pipefail

LOCAL_PROJECT_ROOT="${LOCAL_PROJECT_ROOT:-/home/hadoop/job-insight}"
FLUME_HOME="${FLUME_HOME:-/opt/module/flume}"
HDFS_CLEAN_DIR="${HDFS_CLEAN_DIR:-hdfs:///job-insight/clean/v1/jobs_jsonl}"
HDFS_PROJECT_ROOT="${HDFS_PROJECT_ROOT:-/job-insight}"

CONF_TEMPLATE="${CONF_TEMPLATE:-${LOCAL_PROJECT_ROOT}/scripts/flume/clean_jobs_spooldir_to_hdfs.conf.template}"
RUNTIME_DIR="${RUNTIME_DIR:-${LOCAL_PROJECT_ROOT}/runtime/flume}"
RUNTIME_CONF="${RUNTIME_CONF:-${RUNTIME_DIR}/conf/clean_jobs_spooldir_to_hdfs.conf}"

if [ ! -f "${CONF_TEMPLATE}" ]; then
  echo "ERROR: Flume config template not found: ${CONF_TEMPLATE}" >&2
  exit 1
fi

if [ ! -x "${FLUME_HOME}/bin/flume-ng" ]; then
  echo "ERROR: flume-ng not executable: ${FLUME_HOME}/bin/flume-ng" >&2
  echo "Set FLUME_HOME to your CentOS7 Flume installation path." >&2
  exit 2
fi

mkdir -p \
  "${RUNTIME_DIR}/conf" \
  "${RUNTIME_DIR}/spool/clean_jobs" \
  "${RUNTIME_DIR}/tracker/clean_jobs" \
  "${RUNTIME_DIR}/checkpoint/clean_jobs" \
  "${RUNTIME_DIR}/data/clean_jobs" \
  "${RUNTIME_DIR}/logs"

hdfs dfs -mkdir -p \
  "${HDFS_PROJECT_ROOT}/clean/v1/jobs_jsonl" \
  "${HDFS_PROJECT_ROOT}/archive" \
  "${HDFS_PROJECT_ROOT}/tmp"

sed \
  -e "s|TODO_LOCAL_PROJECT_ROOT|${LOCAL_PROJECT_ROOT}|g" \
  -e "s|TODO_HDFS_CLEAN_DIR|${HDFS_CLEAN_DIR}|g" \
  "${CONF_TEMPLATE}" > "${RUNTIME_CONF}"

echo "Generated Flume config: ${RUNTIME_CONF}"
echo "Spooldir: ${RUNTIME_DIR}/spool/clean_jobs"
echo "HDFS output: ${HDFS_CLEAN_DIR}"
echo "Start Flume agent. Keep this terminal open while staging the JSONL file."

exec "${FLUME_HOME}/bin/flume-ng" agent \
  --conf "${FLUME_HOME}/conf" \
  --conf-file "${RUNTIME_CONF}" \
  --name a1 \
  -Dflume.root.logger=INFO,console
