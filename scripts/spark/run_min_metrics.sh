#!/usr/bin/env bash
# Run in CentOS7 VM:
# Submit the minimal Spark analysis job for clean job JSONL data.

set -euo pipefail

LOCAL_PROJECT_ROOT="${LOCAL_PROJECT_ROOT:-/home/hadoop/job-insight}"
SPARK_HOME="${SPARK_HOME:-/usr/local/spark}"
SPARK_MASTER="${SPARK_MASTER:-yarn}"
INPUT_PATH="${INPUT_PATH:-hdfs:///job-insight/clean/v1/jobs_jsonl}"
OUTPUT_ROOT="${OUTPUT_ROOT:-hdfs:///job-insight/analysis/v1}"
TABULAR_OUTPUT_ROOT="${TABULAR_OUTPUT_ROOT:-hdfs:///job-insight/analysis_tabular/v1}"
CLEAN_TABULAR_OUTPUT_ROOT="${CLEAN_TABULAR_OUTPUT_ROOT:-hdfs:///job-insight/clean_tabular/v1}"
MODE="${MODE:-overwrite}"
TOP_SKILLS="${TOP_SKILLS:-100}"
MIN_COOCCURRENCE="${MIN_COOCCURRENCE:-2}"

JOB_SCRIPT="${JOB_SCRIPT:-${LOCAL_PROJECT_ROOT}/spark-analysis/src/main/python/job_insight_min_metrics.py}"

if [ ! -f "${JOB_SCRIPT}" ]; then
  echo "ERROR: Spark job script not found: ${JOB_SCRIPT}" >&2
  exit 1
fi

if [ ! -x "${SPARK_HOME}/bin/spark-submit" ]; then
  echo "ERROR: spark-submit not executable: ${SPARK_HOME}/bin/spark-submit" >&2
  exit 2
fi

echo "Spark input: ${INPUT_PATH}"
echo "Spark output: ${OUTPUT_ROOT}"
echo "Spark tabular output: ${TABULAR_OUTPUT_ROOT}"
echo "Spark clean tabular output: ${CLEAN_TABULAR_OUTPUT_ROOT}"

if [[ "${SPARK_MASTER}" == local* ]]; then
  "${SPARK_HOME}/bin/spark-submit" \
    --master "${SPARK_MASTER}" \
    "${JOB_SCRIPT}" \
    --input "${INPUT_PATH}" \
    --output "${OUTPUT_ROOT}" \
    --tabular-output "${TABULAR_OUTPUT_ROOT}" \
    --clean-tabular-output "${CLEAN_TABULAR_OUTPUT_ROOT}" \
    --mode "${MODE}" \
    --top-skills "${TOP_SKILLS}" \
    --min-cooccurrence "${MIN_COOCCURRENCE}"
else
  "${SPARK_HOME}/bin/spark-submit" \
    --master "${SPARK_MASTER}" \
    --deploy-mode client \
    "${JOB_SCRIPT}" \
    --input "${INPUT_PATH}" \
    --output "${OUTPUT_ROOT}" \
    --tabular-output "${TABULAR_OUTPUT_ROOT}" \
    --clean-tabular-output "${CLEAN_TABULAR_OUTPUT_ROOT}" \
    --mode "${MODE}" \
    --top-skills "${TOP_SKILLS}" \
    --min-cooccurrence "${MIN_COOCCURRENCE}"
fi
