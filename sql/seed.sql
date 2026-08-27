-- Seed data for Smart Job Insight.
-- Password values below are BCrypt hashes generated with Spring Security
-- BCryptPasswordEncoder. Do not store plaintext passwords in this file.

USE job_insight;

INSERT IGNORE INTO sys_role (role_code, role_name, description) VALUES
  ('admin', '管理员', 'User, log, pipeline, and system management'),
  ('analyst', '分析师', 'Analysis dashboard, saved views, and agent chat'),
  ('viewer', '普通用户', 'Read-only dashboard and basic agent chat');

INSERT IGNORE INTO sys_user (username, password_hash, display_name, email, status) VALUES
  ('admin', '$2a$10$ok.cYvixIAqVHKFEVc9VvODc.CJG5KVuI2a2mOu23hkGsZoouslbW', '系统管理员', 'admin@job-insight.local', 'active'),
  ('analyst', '$2a$10$k6/ritsAIYTYWs3kcn0T0erlTc4B3AIyGzxO0Dq0VKBE590vcqizG', '数据分析师', 'analyst@job-insight.local', 'active');

INSERT IGNORE INTO sys_user_role (user_id, role_id)
SELECT u.user_id, r.role_id
FROM sys_user u
JOIN sys_role r ON r.role_code IN ('admin', 'analyst', 'viewer')
WHERE u.username = 'admin';

INSERT IGNORE INTO sys_user_role (user_id, role_id)
SELECT u.user_id, r.role_id
FROM sys_user u
JOIN sys_role r ON r.role_code IN ('analyst', 'viewer')
WHERE u.username = 'analyst';

INSERT INTO data_pipeline_run_log
  (pipeline_name, stage_name, status, input_path, output_path, row_count, message, started_at, finished_at)
SELECT
  'full_chain',
  'datax',
  'success',
  'hdfs:///job-insight/clean/v1/jobs_jsonl',
  'mariadb://master:3306/job_insight',
  550,
  'Demo seed: clean JSONL -> Flume -> HDFS -> Spark -> DataX -> MariaDB',
  '2026-06-26 09:30:00',
  '2026-06-26 09:38:00'
WHERE NOT EXISTS (
  SELECT 1
  FROM data_pipeline_run_log
  WHERE pipeline_name = 'full_chain'
    AND stage_name = 'datax'
    AND message = 'Demo seed: clean JSONL -> Flume -> HDFS -> Spark -> DataX -> MariaDB'
);
