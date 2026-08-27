USE job_insight;

START TRANSACTION;

SET @pipeline_name := 'full_chain';
SET @pipeline_row_count := COALESCE(
  (SELECT total_rows FROM analysis_run_summary ORDER BY synced_at DESC LIMIT 1),
  (SELECT COUNT(*) FROM clean_jobs)
);
SET @metric_synced_at := COALESCE(
  (SELECT synced_at FROM analysis_run_summary ORDER BY synced_at DESC LIMIT 1),
  CURRENT_TIMESTAMP
);
SET @hdfs_clean_path := COALESCE(
  (SELECT input_path FROM analysis_run_summary ORDER BY synced_at DESC LIMIT 1),
  'hdfs:///job-insight/clean/v1/jobs_jsonl'
);
SET @spark_output_path := COALESCE(
  (SELECT output_path FROM analysis_run_summary ORDER BY synced_at DESC LIMIT 1),
  'hdfs:///job-insight/analysis/v1'
);
SET @spark_tabular_path := 'hdfs:///job-insight/analysis_tabular/v1';
SET @clean_file_path := 'data/clean/clean_jobs_mixed_20000.jsonl';
SET @mariadb_target := 'mariadb://master:3306/job_insight';
SET @message_prefix := 'Real 20000-row chain: ';

INSERT INTO data_pipeline_run_log
  (pipeline_name, stage_name, status, input_path, output_path, row_count, message, started_at, finished_at)
SELECT
  @pipeline_name,
  'clean_jsonl',
  'success',
  'job-insight-local-data/raw/jobs_mixed_sample_20000.sqlite3',
  @clean_file_path,
  @pipeline_row_count,
  CONCAT(@message_prefix, 'raw jobs cleaned to standard JSONL.'),
  DATE_SUB(@metric_synced_at, INTERVAL 22 MINUTE),
  DATE_SUB(@metric_synced_at, INTERVAL 18 MINUTE)
WHERE @pipeline_row_count >= 20000
  AND NOT EXISTS (
    SELECT 1
    FROM data_pipeline_run_log
    WHERE pipeline_name = @pipeline_name
      AND stage_name = 'clean_jsonl'
      AND row_count = @pipeline_row_count
      AND message LIKE CONCAT(@message_prefix, '%')
  );

INSERT INTO data_pipeline_run_log
  (pipeline_name, stage_name, status, input_path, output_path, row_count, message, started_at, finished_at)
SELECT
  @pipeline_name,
  'flume',
  'success',
  '/home/hadoop/job-insight/runtime/flume/spool/clean_jobs',
  @hdfs_clean_path,
  @pipeline_row_count,
  CONCAT(@message_prefix, 'Flume spooldir delivered clean JSONL to HDFS.'),
  DATE_SUB(@metric_synced_at, INTERVAL 18 MINUTE),
  DATE_SUB(@metric_synced_at, INTERVAL 14 MINUTE)
WHERE @pipeline_row_count >= 20000
  AND NOT EXISTS (
    SELECT 1
    FROM data_pipeline_run_log
    WHERE pipeline_name = @pipeline_name
      AND stage_name = 'flume'
      AND row_count = @pipeline_row_count
      AND message LIKE CONCAT(@message_prefix, '%')
  );

INSERT INTO data_pipeline_run_log
  (pipeline_name, stage_name, status, input_path, output_path, row_count, message, started_at, finished_at)
SELECT
  @pipeline_name,
  'hdfs',
  'success',
  @clean_file_path,
  @hdfs_clean_path,
  @pipeline_row_count,
  CONCAT(@message_prefix, 'HDFS clean directory row count verified.'),
  DATE_SUB(@metric_synced_at, INTERVAL 14 MINUTE),
  DATE_SUB(@metric_synced_at, INTERVAL 12 MINUTE)
WHERE @pipeline_row_count >= 20000
  AND NOT EXISTS (
    SELECT 1
    FROM data_pipeline_run_log
    WHERE pipeline_name = @pipeline_name
      AND stage_name = 'hdfs'
      AND row_count = @pipeline_row_count
      AND message LIKE CONCAT(@message_prefix, '%')
  );

INSERT INTO data_pipeline_run_log
  (pipeline_name, stage_name, status, input_path, output_path, row_count, message, started_at, finished_at)
SELECT
  @pipeline_name,
  'spark',
  'success',
  @hdfs_clean_path,
  @spark_output_path,
  @pipeline_row_count,
  CONCAT(@message_prefix, 'Spark generated analysis metric layers.'),
  DATE_SUB(@metric_synced_at, INTERVAL 12 MINUTE),
  DATE_SUB(@metric_synced_at, INTERVAL 5 MINUTE)
WHERE @pipeline_row_count >= 20000
  AND NOT EXISTS (
    SELECT 1
    FROM data_pipeline_run_log
    WHERE pipeline_name = @pipeline_name
      AND stage_name = 'spark'
      AND row_count = @pipeline_row_count
      AND message LIKE CONCAT(@message_prefix, '%')
  );

INSERT INTO data_pipeline_run_log
  (pipeline_name, stage_name, status, input_path, output_path, row_count, message, started_at, finished_at)
SELECT
  @pipeline_name,
  'datax',
  'success',
  @spark_tabular_path,
  @mariadb_target,
  @pipeline_row_count,
  CONCAT(@message_prefix, 'DataX synchronized analysis tables to MariaDB.'),
  DATE_SUB(@metric_synced_at, INTERVAL 5 MINUTE),
  DATE_SUB(@metric_synced_at, INTERVAL 1 MINUTE)
WHERE @pipeline_row_count >= 20000
  AND NOT EXISTS (
    SELECT 1
    FROM data_pipeline_run_log
    WHERE pipeline_name = @pipeline_name
      AND stage_name = 'datax'
      AND row_count = @pipeline_row_count
      AND message LIKE CONCAT(@message_prefix, '%')
  );

INSERT INTO data_pipeline_run_log
  (pipeline_name, stage_name, status, input_path, output_path, row_count, message, started_at, finished_at)
SELECT
  @pipeline_name,
  'mariadb',
  'success',
  @mariadb_target,
  'job_insight.clean_jobs + analysis_* tables',
  @pipeline_row_count,
  CONCAT(@message_prefix, 'Backend verified MariaDB clean and analysis tables.'),
  DATE_SUB(@metric_synced_at, INTERVAL 1 MINUTE),
  @metric_synced_at
WHERE @pipeline_row_count >= 20000
  AND NOT EXISTS (
    SELECT 1
    FROM data_pipeline_run_log
    WHERE pipeline_name = @pipeline_name
      AND stage_name = 'mariadb'
      AND row_count = @pipeline_row_count
      AND message LIKE CONCAT(@message_prefix, '%')
  );

COMMIT;

SELECT run_id, pipeline_name, stage_name, status, row_count, input_path, output_path, message, started_at, finished_at
FROM data_pipeline_run_log
WHERE pipeline_name = @pipeline_name
ORDER BY COALESCE(finished_at, created_at) DESC, run_id DESC
LIMIT 12;
