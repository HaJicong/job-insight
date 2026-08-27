#!/usr/bin/env bash
# Run in CentOS7 VM:
# Upload the clean JSONL input into the stable HDFS clean input path.
# Fill TODO paths or override variables before running.

set -euo pipefail

LOCAL_PROJECT_ROOT="${LOCAL_PROJECT_ROOT:-/home/hadoop/job-insight}"
LOCAL_CLEAN_FILE="${LOCAL_CLEAN_FILE:-${LOCAL_PROJECT_ROOT}/data/clean/clean_jobs_mixed_20000.jsonl}"

HDFS_PROJECT_ROOT="${HDFS_PROJECT_ROOT:-/job-insight}"
HDFS_CLEAN_DIR="${HDFS_CLEAN_DIR:-${HDFS_PROJECT_ROOT}/clean/v1/jobs_jsonl}"
HDFS_ARCHIVE_DIR="${HDFS_ARCHIVE_DIR:-${HDFS_PROJECT_ROOT}/archive}"
HDFS_TMP_DIR="${HDFS_TMP_DIR:-${HDFS_PROJECT_ROOT}/tmp}"
HDFS_TARGET_FILE="${HDFS_TARGET_FILE:-${HDFS_CLEAN_DIR}/clean_jobs_mixed_20000.jsonl}"

# Set OVERWRITE=1 only for repeatable test uploads.
OVERWRITE="${OVERWRITE:-0}"
EXPECTED_LINES="${EXPECTED_LINES:-20000}"

if [ ! -f "${LOCAL_CLEAN_FILE}" ]; then
  echo "ERROR: local clean JSONL not found: ${LOCAL_CLEAN_FILE}" >&2
  exit 1
fi

echo "Local clean file: ${LOCAL_CLEAN_FILE}"
ls -lh "${LOCAL_CLEAN_FILE}"
LOCAL_LINES="$(wc -l < "${LOCAL_CLEAN_FILE}" | tr -d ' ')"
echo "Local line count: ${LOCAL_LINES}"

echo "Create HDFS directories"
hdfs dfs -mkdir -p "${HDFS_CLEAN_DIR}" "${HDFS_ARCHIVE_DIR}" "${HDFS_TMP_DIR}"

if hdfs dfs -test -e "${HDFS_TARGET_FILE}"; then
  if [ "${OVERWRITE}" = "1" ]; then
    echo "Overwrite enabled; removing old HDFS test file: ${HDFS_TARGET_FILE}"
    hdfs dfs -rm -f "${HDFS_TARGET_FILE}"
  else
    echo "ERROR: HDFS target already exists: ${HDFS_TARGET_FILE}" >&2
    echo "Re-run with OVERWRITE=1 only if this is old test data." >&2
    exit 2
  fi
fi

echo "Upload JSONL to HDFS"
hdfs dfs -put "${LOCAL_CLEAN_FILE}" "${HDFS_TARGET_FILE}"

echo "HDFS directory listing"
hdfs dfs -ls "${HDFS_CLEAN_DIR}"

echo "HDFS disk usage"
hdfs dfs -du -h "${HDFS_TARGET_FILE}"

HDFS_LINES="$(hdfs dfs -cat "${HDFS_TARGET_FILE}" | wc -l | tr -d ' ')"
echo "HDFS line count: ${HDFS_LINES}"

if [ "${HDFS_LINES}" != "${LOCAL_LINES}" ]; then
  echo "ERROR: line count mismatch. local=${LOCAL_LINES}, hdfs=${HDFS_LINES}" >&2
  exit 3
fi

if [ -n "${EXPECTED_LINES}" ] && [ "${HDFS_LINES}" != "${EXPECTED_LINES}" ]; then
  echo "WARN: expected ${EXPECTED_LINES} lines, got ${HDFS_LINES}."
fi

echo "HDFS sample"
hdfs dfs -cat "${HDFS_TARGET_FILE}" | sed -n '1,2p'

echo "Done. Stable Spark input path:"
echo "${HDFS_TARGET_FILE}"
