-- Smart Job Insight database schema.
-- Canonical database: job_insight.
-- Clean detail table mirrors docs/data/CLEAN_SCHEMA.md v1.

CREATE DATABASE IF NOT EXISTS job_insight
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_unicode_ci;

USE job_insight;

CREATE TABLE IF NOT EXISTS clean_jobs (
  job_id VARCHAR(128) PRIMARY KEY COMMENT 'Project stable job id',
  source VARCHAR(64) COMMENT 'Data source, e.g. zhilian/tencent',
  source_dataset VARCHAR(128) COMMENT 'Source dataset name',
  source_job_id VARCHAR(128) COMMENT 'Original platform job id',
  job_url TEXT COMMENT 'Job detail URL',
  job_title VARCHAR(255) COMMENT 'Normalized job title',
  job_category VARCHAR(64) NOT NULL DEFAULT 'other' COMMENT 'Project job category enum',
  company_name VARCHAR(255) COMMENT 'Company name',
  city VARCHAR(64) COMMENT 'Normalized city',
  district VARCHAR(64) COMMENT 'District or sub-city area',
  province VARCHAR(64) COMMENT 'Province/municipality/region',
  country VARCHAR(64) COMMENT 'Country or region',
  salary_text VARCHAR(128) COMMENT 'Original salary text',
  salary_min INT COMMENT 'Monthly salary lower bound, CNY yuan',
  salary_max INT COMMENT 'Monthly salary upper bound, CNY yuan',
  salary_avg INT COMMENT 'Monthly salary average, CNY yuan',
  salary_unit VARCHAR(32) COMMENT 'Currently CNY/month when salary is parsed',
  experience_text VARCHAR(128) COMMENT 'Original experience text',
  experience_min INT COMMENT 'Minimum experience in years',
  experience_max INT COMMENT 'Maximum experience in years',
  education_text VARCHAR(128) COMMENT 'Original education text',
  education_level VARCHAR(32) COMMENT 'Normalized education enum',
  company_size VARCHAR(64) COMMENT 'Company size text',
  industry VARCHAR(128) COMMENT 'Industry name',
  skills TEXT COMMENT 'JSON array in JSON/JSONL flow or semicolon-joined skills in CSV flow',
  is_tech_related TINYINT(1) NOT NULL DEFAULT 0 COMMENT 'Whether job is technology-related',
  is_ai_related TINYINT(1) NOT NULL DEFAULT 0 COMMENT 'Whether job is AI-related',
  is_llm_related TINYINT(1) NOT NULL DEFAULT 0 COMMENT 'Whether job is LLM/AIGC-related',
  is_fresh_graduate_friendly TINYINT(1) NOT NULL DEFAULT 0 COMMENT 'Whether job is fresh-graduate friendly',
  posted_date VARCHAR(32) COMMENT 'Posted date or date-like source value',
  crawl_date DATE COMMENT 'Crawler date',
  description_cleaned MEDIUMTEXT COMMENT 'Cleaned job description',
  responsibility_text MEDIUMTEXT COMMENT 'Responsibility section',
  requirement_text MEDIUMTEXT COMMENT 'Requirement section',
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP COMMENT 'Database insert timestamp',
  KEY idx_clean_jobs_source (source),
  KEY idx_clean_jobs_category (job_category),
  KEY idx_clean_jobs_city (city),
  KEY idx_clean_jobs_province (province),
  KEY idx_clean_jobs_province_city (province, city),
  KEY idx_clean_jobs_education (education_level),
  KEY idx_clean_jobs_experience_min (experience_min),
  KEY idx_clean_jobs_salary_avg (salary_avg),
  KEY idx_clean_jobs_company (company_name),
  KEY idx_clean_jobs_flags (is_tech_related, is_ai_related, is_llm_related),
  KEY idx_clean_jobs_fresh (is_fresh_graduate_friendly),
  KEY idx_clean_jobs_crawl_date (crawl_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Company financing stage is intentionally excluded from clean_jobs v1 because
-- the clean schema does not output it. If it is added later, model it in a
-- company profile extension table or a dedicated analysis table.

-- Spark/DataX analysis tables v1.
-- These tables mirror scripts/datax/create_analysis_tables.sql, but the global
-- schema uses CREATE IF NOT EXISTS so applying it does not drop synced data.

CREATE TABLE IF NOT EXISTS analysis_run_summary (
  total_rows BIGINT,
  distinct_job_ids BIGINT,
  salary_record_count BIGINT,
  ai_related_count BIGINT,
  llm_related_count BIGINT,
  fresh_graduate_friendly_count BIGINT,
  column_count BIGINT,
  input_path VARCHAR(255),
  output_path VARCHAR(255),
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_run_summary_synced_at (synced_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS analysis_job_category_summary (
  job_category VARCHAR(64) PRIMARY KEY,
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  salary_avg_min BIGINT,
  salary_avg_max BIGINT,
  ai_related_count BIGINT,
  llm_related_count BIGINT,
  fresh_graduate_friendly_count BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_job_category_count (job_count),
  KEY idx_job_category_salary (salary_avg_mean)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS analysis_city_salary_summary (
  province VARCHAR(64),
  city VARCHAR(64),
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  salary_avg_min BIGINT,
  salary_avg_max BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_city_salary_city (city),
  KEY idx_city_salary_province_city (province, city),
  KEY idx_city_salary_count (job_count),
  KEY idx_city_salary_avg (salary_avg_mean)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS analysis_education_summary (
  education_level VARCHAR(64) PRIMARY KEY,
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  salary_avg_min BIGINT,
  salary_avg_max BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_education_count (job_count),
  KEY idx_education_salary (salary_avg_mean)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS analysis_experience_summary (
  experience_bucket VARCHAR(64) PRIMARY KEY,
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  salary_avg_min BIGINT,
  salary_avg_max BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_experience_count (job_count),
  KEY idx_experience_salary (salary_avg_mean)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS analysis_source_summary (
  source VARCHAR(64) PRIMARY KEY,
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  salary_avg_min BIGINT,
  salary_avg_max BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_source_count (job_count),
  KEY idx_source_salary (salary_avg_mean)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS analysis_skill_frequency (
  skill VARCHAR(128) PRIMARY KEY,
  skill_count BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_skill_frequency_count (skill_count)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Spark/DataX analysis tables v2.
-- These tables support data quality, detail drill-down, comparison analysis,
-- skill co-occurrence, and stronger agent answers.

CREATE TABLE IF NOT EXISTS analysis_data_quality_summary (
  metric_name VARCHAR(128) PRIMARY KEY COMMENT 'Quality metric key',
  metric_value DECIMAL(18, 4) COMMENT 'Numeric metric value',
  metric_text VARCHAR(255) COMMENT 'Human-readable metric text or unit',
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_data_quality_synced_at (synced_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS analysis_salary_distribution (
  salary_bucket VARCHAR(64) PRIMARY KEY COMMENT '0-10k/10-20k/20-30k/30-50k/50k+/unknown',
  bucket_order INT NOT NULL DEFAULT 0,
  job_count BIGINT,
  ai_related_count BIGINT,
  llm_related_count BIGINT,
  fresh_graduate_friendly_count BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_salary_distribution_order (bucket_order),
  KEY idx_salary_distribution_count (job_count)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS analysis_city_category_matrix (
  province VARCHAR(64),
  city VARCHAR(64) NOT NULL,
  job_category VARCHAR(64) NOT NULL,
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  ai_related_count BIGINT,
  llm_related_count BIGINT,
  fresh_graduate_friendly_count BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (city, job_category),
  KEY idx_city_category_province_city (province, city),
  KEY idx_city_category_category (job_category),
  KEY idx_city_category_count (job_count),
  KEY idx_city_category_salary (salary_avg_mean)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS analysis_skill_cooccurrence (
  skill_a VARCHAR(128) NOT NULL,
  skill_b VARCHAR(128) NOT NULL,
  pair_count BIGINT NOT NULL,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (skill_a, skill_b),
  KEY idx_skill_cooccurrence_count (pair_count),
  KEY idx_skill_cooccurrence_skill_b (skill_b)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Product-system tables.
-- These tables support login, role-based menus, operation logs, saved views,
-- pipeline run display, and agent chat history. They do not change the clean
-- schema or Spark analysis metric contracts.

CREATE TABLE IF NOT EXISTS sys_user (
  user_id BIGINT PRIMARY KEY AUTO_INCREMENT,
  username VARCHAR(64) NOT NULL UNIQUE COMMENT 'Login username',
  password_hash VARCHAR(255) NOT NULL COMMENT 'BCrypt or compatible password hash',
  display_name VARCHAR(64) COMMENT 'Display name',
  email VARCHAR(128) COMMENT 'User email',
  status VARCHAR(32) NOT NULL DEFAULT 'active' COMMENT 'active/disabled',
  last_login_at TIMESTAMP NULL,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_sys_user_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sys_role (
  role_id BIGINT PRIMARY KEY AUTO_INCREMENT,
  role_code VARCHAR(64) NOT NULL UNIQUE COMMENT 'admin/analyst/viewer',
  role_name VARCHAR(64) NOT NULL,
  description VARCHAR(255),
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sys_user_role (
  user_id BIGINT NOT NULL,
  role_id BIGINT NOT NULL,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id, role_id),
  KEY idx_sys_user_role_role (role_id),
  CONSTRAINT fk_sys_user_role_user
    FOREIGN KEY (user_id) REFERENCES sys_user (user_id)
    ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT fk_sys_user_role_role
    FOREIGN KEY (role_id) REFERENCES sys_role (role_id)
    ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sys_login_log (
  log_id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT,
  username VARCHAR(64),
  success TINYINT(1) NOT NULL DEFAULT 0,
  ip_address VARCHAR(64),
  user_agent VARCHAR(255),
  failure_reason VARCHAR(255),
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_login_log_user_time (username, created_at),
  KEY idx_login_log_success_time (success, created_at),
  CONSTRAINT fk_login_log_user
    FOREIGN KEY (user_id) REFERENCES sys_user (user_id)
    ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS sys_operation_log (
  log_id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT,
  username VARCHAR(64),
  module_name VARCHAR(64) COMMENT 'dashboard/user/log/pipeline/agent',
  action_name VARCHAR(128) COMMENT 'Human-readable operation name',
  http_method VARCHAR(16),
  request_path VARCHAR(255),
  response_status INT,
  latency_ms BIGINT,
  ip_address VARCHAR(64),
  error_message VARCHAR(512),
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_operation_log_user_time (username, created_at),
  KEY idx_operation_log_module_time (module_name, created_at),
  KEY idx_operation_log_status_time (response_status, created_at),
  CONSTRAINT fk_operation_log_user
    FOREIGN KEY (user_id) REFERENCES sys_user (user_id)
    ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS user_saved_view (
  view_id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  view_name VARCHAR(128) NOT NULL,
  page_key VARCHAR(64) NOT NULL COMMENT 'overview/city/skills/education/experience',
  filters_json TEXT COMMENT 'Saved filters as JSON text',
  chart_config_json TEXT COMMENT 'Optional chart configuration as JSON text',
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_saved_view_user_page (user_id, page_key),
  CONSTRAINT fk_saved_view_user
    FOREIGN KEY (user_id) REFERENCES sys_user (user_id)
    ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS data_pipeline_run_log (
  run_id BIGINT PRIMARY KEY AUTO_INCREMENT,
  pipeline_name VARCHAR(64) NOT NULL COMMENT 'clean_to_hdfs/spark_analysis/datax_sync/full_chain',
  stage_name VARCHAR(64) NOT NULL COMMENT 'flume/spark/datax/backend',
  status VARCHAR(32) NOT NULL COMMENT 'running/success/failed',
  input_path VARCHAR(255),
  output_path VARCHAR(255),
  row_count BIGINT,
  message VARCHAR(512),
  started_at TIMESTAMP NULL,
  finished_at TIMESTAMP NULL,
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_pipeline_run_stage_time (stage_name, created_at),
  KEY idx_pipeline_run_status_time (status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS agent_chat_session (
  session_id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT,
  title VARCHAR(128),
  intent_summary VARCHAR(255),
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_agent_session_user_time (user_id, updated_at),
  CONSTRAINT fk_agent_session_user
    FOREIGN KEY (user_id) REFERENCES sys_user (user_id)
    ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS agent_chat_message (
  message_id BIGINT PRIMARY KEY AUTO_INCREMENT,
  session_id BIGINT NOT NULL,
  user_id BIGINT,
  role VARCHAR(32) NOT NULL COMMENT 'user/assistant/system',
  content MEDIUMTEXT NOT NULL,
  intent VARCHAR(64),
  data_available TINYINT(1),
  metrics_json TEXT COMMENT 'Referenced metrics as JSON text',
  created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_agent_message_session_time (session_id, created_at),
  KEY idx_agent_message_user_time (user_id, created_at),
  CONSTRAINT fk_agent_message_session
    FOREIGN KEY (session_id) REFERENCES agent_chat_session (session_id)
    ON DELETE CASCADE ON UPDATE CASCADE,
  CONSTRAINT fk_agent_message_user
    FOREIGN KEY (user_id) REFERENCES sys_user (user_id)
    ON DELETE SET NULL ON UPDATE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
