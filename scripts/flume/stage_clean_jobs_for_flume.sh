#!/usr/bin/env bash
# Run in CentOS7 VM:
# Atomically stage the clean JSONL file into Flume spooldir.

set -euo pipefail

LOCAL_PROJECT_ROOT="${LOCAL_PROJECT_ROOT:-/home/hadoop/job-insight}"
LOCAL_CLEAN_FILE="${LOCAL_CLEAN_FILE:-${LOCAL_PROJECT_ROOT}/data/clean/clean_jobs_mixed_20000.jsonl}"
SPOOLDIR="${SPOOLDIR:-${LOCAL_PROJECT_ROOT}/runtime/flume/spool/clean_jobs}"
RUN_ID="${RUN_ID:-$(date +%Y%m%d%H%M%S)}"
EXPECTED_LINES="${EXPECTED_LINES:-20000}"

if [ ! -f "${LOCAL_CLEAN_FILE}" ]; then
  echo "ERROR: local clean JSONL not found: ${LOCAL_CLEAN_FILE}" >&2
  exit 1
fi

mkdir -p "${SPOOLDIR}"

SOURCE_LINES="$(wc -l < "${LOCAL_CLEAN_FILE}" | tr -d ' ')"
echo "Local clean file: ${LOCAL_CLEAN_FILE}"
echo "Local line count: ${SOURCE_LINES}"

if [ -n "${EXPECTED_LINES}" ] && [ "${SOURCE_LINES}" != "${EXPECTED_LINES}" ]; then
  echo "WARN: expected ${EXPECTED_LINES} lines, got ${SOURCE_LINES}."
fi

TARGET_NAME="clean_jobs_mixed_20000_${RUN_ID}.jsonl"
TMP_FILE="${SPOOLDIR}/.${TARGET_NAME}.tmp"
TARGET_FILE="${SPOOLDIR}/${TARGET_NAME}"

if [ -e "${TARGET_FILE}" ] || [ -e "${TARGET_FILE}.COMPLETED" ]; then
  echo "ERROR: staged file already exists: ${TARGET_FILE}" >&2
  echo "Use a new RUN_ID or clean the old test spool file after confirming it is safe." >&2
  exit 2
fi

cp "${LOCAL_CLEAN_FILE}" "${TMP_FILE}"
TMP_LINES="$(wc -l < "${TMP_FILE}" | tr -d ' ')"

if [ "${TMP_LINES}" != "${SOURCE_LINES}" ]; then
  rm -f "${TMP_FILE}"
  echo "ERROR: staged temp file line count mismatch. source=${SOURCE_LINES}, temp=${TMP_LINES}" >&2
  exit 3
fi

mv "${TMP_FILE}" "${TARGET_FILE}"

echo "Staged for Flume spooldir:"
ls -lh "${TARGET_FILE}"
echo "Flume should rename it to ${TARGET_NAME}.COMPLETED after successful ingestion."
