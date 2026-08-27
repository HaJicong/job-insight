-- V2 enhancement migration for an existing job_insight database.
-- It creates v2 analysis tables and adds clean_jobs indexes that are needed by
-- detail drill-down filters. Safe to run multiple times.

USE job_insight;

DROP PROCEDURE IF EXISTS add_index_if_missing;
DROP PROCEDURE IF EXISTS add_column_if_missing;

DELIMITER //

CREATE PROCEDURE add_index_if_missing(
  IN p_table_name VARCHAR(64),
  IN p_index_name VARCHAR(64),
  IN p_index_sql TEXT
)
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = p_table_name
      AND INDEX_NAME = p_index_name
  ) THEN
    SET @ddl = p_index_sql;
    PREPARE stmt FROM @ddl;
    EXECUTE stmt;
    DEALLOCATE PREPARE stmt;
  END IF;
END//

CREATE PROCEDURE add_column_if_missing(
  IN p_table_name VARCHAR(64),
  IN p_column_name VARCHAR(64),
  IN p_column_sql TEXT
)
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = p_table_name
      AND COLUMN_NAME = p_column_name
  ) THEN
    SET @ddl = p_column_sql;
    PREPARE stmt FROM @ddl;
    EXECUTE stmt;
    DEALLOCATE PREPARE stmt;
  END IF;
END//

DELIMITER ;

CALL add_index_if_missing('clean_jobs', 'idx_clean_jobs_province_city', 'CREATE INDEX idx_clean_jobs_province_city ON clean_jobs (province, city)');
CALL add_index_if_missing('clean_jobs', 'idx_clean_jobs_education', 'CREATE INDEX idx_clean_jobs_education ON clean_jobs (education_level)');
CALL add_index_if_missing('clean_jobs', 'idx_clean_jobs_experience_min', 'CREATE INDEX idx_clean_jobs_experience_min ON clean_jobs (experience_min)');
CALL add_index_if_missing('clean_jobs', 'idx_clean_jobs_company', 'CREATE INDEX idx_clean_jobs_company ON clean_jobs (company_name)');
CALL add_index_if_missing('clean_jobs', 'idx_clean_jobs_fresh', 'CREATE INDEX idx_clean_jobs_fresh ON clean_jobs (is_fresh_graduate_friendly)');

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

ALTER TABLE analysis_salary_distribution
  MODIFY salary_bucket VARCHAR(64) NOT NULL COMMENT '0-10k/10-20k/20-30k/30-50k/50k+/unknown';

CALL add_column_if_missing(
  'analysis_salary_distribution',
  'bucket_order',
  'ALTER TABLE analysis_salary_distribution ADD COLUMN bucket_order INT NOT NULL DEFAULT 0 AFTER salary_bucket'
);

CALL add_column_if_missing(
  'analysis_salary_distribution',
  'fresh_graduate_friendly_count',
  'ALTER TABLE analysis_salary_distribution ADD COLUMN fresh_graduate_friendly_count BIGINT AFTER llm_related_count'
);

CALL add_index_if_missing(
  'analysis_salary_distribution',
  'idx_salary_distribution_order',
  'CREATE INDEX idx_salary_distribution_order ON analysis_salary_distribution (bucket_order)'
);

CALL add_index_if_missing(
  'analysis_salary_distribution',
  'idx_salary_distribution_count',
  'CREATE INDEX idx_salary_distribution_count ON analysis_salary_distribution (job_count)'
);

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

DROP PROCEDURE add_column_if_missing;
DROP PROCEDURE add_index_if_missing;
