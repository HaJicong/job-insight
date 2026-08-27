-- Run in CentOS7 VM:
-- mysql -uroot -p < scripts/datax/create_analysis_tables.sql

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
  skills TEXT COMMENT 'Semicolon-joined skills from Spark clean tabular export',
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
  KEY idx_clean_jobs_salary_avg (salary_avg),
  KEY idx_clean_jobs_flags (is_tech_related, is_ai_related, is_llm_related),
  KEY idx_clean_jobs_crawl_date (crawl_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

DROP TABLE IF EXISTS analysis_run_summary;
CREATE TABLE analysis_run_summary (
  total_rows BIGINT,
  distinct_job_ids BIGINT,
  salary_record_count BIGINT,
  ai_related_count BIGINT,
  llm_related_count BIGINT,
  fresh_graduate_friendly_count BIGINT,
  column_count BIGINT,
  input_path VARCHAR(255),
  output_path VARCHAR(255),
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_job_category_summary;
CREATE TABLE analysis_job_category_summary (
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
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_city_salary_summary;
CREATE TABLE analysis_city_salary_summary (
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
  KEY idx_city_salary_province_city (province, city)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_education_summary;
CREATE TABLE analysis_education_summary (
  education_level VARCHAR(64) PRIMARY KEY,
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  salary_avg_min BIGINT,
  salary_avg_max BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_experience_summary;
CREATE TABLE analysis_experience_summary (
  experience_bucket VARCHAR(64) PRIMARY KEY,
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  salary_avg_min BIGINT,
  salary_avg_max BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_source_summary;
CREATE TABLE analysis_source_summary (
  source VARCHAR(64) PRIMARY KEY,
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  salary_avg_min BIGINT,
  salary_avg_max BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_skill_frequency;
CREATE TABLE analysis_skill_frequency (
  skill VARCHAR(128) PRIMARY KEY,
  skill_count BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_skill_frequency_count (skill_count)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_data_quality_summary;
CREATE TABLE analysis_data_quality_summary (
  metric_name VARCHAR(64) PRIMARY KEY,
  metric_value DECIMAL(18, 6),
  metric_text VARCHAR(255),
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_salary_distribution;
CREATE TABLE analysis_salary_distribution (
  salary_bucket VARCHAR(64) PRIMARY KEY,
  bucket_order INT NOT NULL DEFAULT 0,
  job_count BIGINT,
  ai_related_count BIGINT,
  llm_related_count BIGINT,
  fresh_graduate_friendly_count BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_salary_distribution_order (bucket_order),
  KEY idx_salary_distribution_count (job_count)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_city_category_matrix;
CREATE TABLE analysis_city_category_matrix (
  province VARCHAR(64),
  city VARCHAR(64),
  job_category VARCHAR(64),
  job_count BIGINT,
  salary_record_count BIGINT,
  salary_avg_mean DECIMAL(12, 2),
  salary_avg_median BIGINT,
  ai_related_count BIGINT,
  llm_related_count BIGINT,
  fresh_graduate_friendly_count BIGINT,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  KEY idx_city_category_province_city (province, city),
  KEY idx_city_category_category (job_category),
  KEY idx_city_category_count (job_count),
  KEY idx_city_category_salary (salary_avg_mean)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

DROP TABLE IF EXISTS analysis_skill_cooccurrence;
CREATE TABLE analysis_skill_cooccurrence (
  skill_a VARCHAR(128),
  skill_b VARCHAR(128),
  pair_count BIGINT NOT NULL,
  synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (skill_a, skill_b),
  KEY idx_skill_cooccurrence_count (pair_count),
  KEY idx_skill_cooccurrence_skill_b (skill_b)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
