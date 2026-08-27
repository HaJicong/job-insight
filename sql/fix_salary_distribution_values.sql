-- Backfill analysis_salary_distribution values from clean_jobs.
-- This fixes existing rows after v2 columns were added to an older table.

USE job_insight;

CREATE TEMPORARY TABLE tmp_salary_distribution AS
SELECT
  salary_bucket,
  bucket_order,
  COUNT(*) AS job_count,
  SUM(CASE WHEN is_ai_related = 1 THEN 1 ELSE 0 END) AS ai_related_count,
  SUM(CASE WHEN is_llm_related = 1 THEN 1 ELSE 0 END) AS llm_related_count,
  SUM(CASE WHEN is_fresh_graduate_friendly = 1 THEN 1 ELSE 0 END) AS fresh_graduate_friendly_count
FROM (
  SELECT
    CASE
      WHEN salary_avg IS NULL THEN 'unknown'
      WHEN salary_avg < 10000 THEN '0-10k'
      WHEN salary_avg < 20000 THEN '10-20k'
      WHEN salary_avg < 30000 THEN '20-30k'
      WHEN salary_avg < 50000 THEN '30-50k'
      ELSE '50k+'
    END AS salary_bucket,
    CASE
      WHEN salary_avg IS NULL THEN 99
      WHEN salary_avg < 10000 THEN 1
      WHEN salary_avg < 20000 THEN 2
      WHEN salary_avg < 30000 THEN 3
      WHEN salary_avg < 50000 THEN 4
      ELSE 5
    END AS bucket_order,
    is_ai_related,
    is_llm_related,
    is_fresh_graduate_friendly
  FROM clean_jobs
) bucketed
GROUP BY salary_bucket, bucket_order;

INSERT INTO analysis_salary_distribution (
  salary_bucket,
  bucket_order,
  job_count,
  ai_related_count,
  llm_related_count,
  fresh_graduate_friendly_count
)
SELECT
  salary_bucket,
  bucket_order,
  job_count,
  ai_related_count,
  llm_related_count,
  fresh_graduate_friendly_count
FROM tmp_salary_distribution
ON DUPLICATE KEY UPDATE
  bucket_order = VALUES(bucket_order),
  job_count = VALUES(job_count),
  ai_related_count = VALUES(ai_related_count),
  llm_related_count = VALUES(llm_related_count),
  fresh_graduate_friendly_count = VALUES(fresh_graduate_friendly_count),
  synced_at = CURRENT_TIMESTAMP;

DROP TEMPORARY TABLE tmp_salary_distribution;
