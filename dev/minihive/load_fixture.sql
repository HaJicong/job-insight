-- 仅 Agent 侧 mini-Hive 验证使用：用 JSON 夹具代替 DataX 入仓，写入 ODS 当批分区。
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.dev_fixture (
  source STRING,
  source_job_id STRING,
  job_url STRING,
  title STRING,
  company_name STRING,
  city STRING,
  district STRING,
  location_text STRING,
  company_url STRING,
  company_size STRING,
  industry_name STRING,
  salary_text STRING,
  experience_text STRING,
  education_text STRING,
  responsibility_text STRING,
  requirement_text STRING,
  description_text STRING,
  posted_at_raw STRING,
  posted_at_date STRING,
  tags STRING,
  skill_tags STRING,
  welfare_tags STRING,
  is_active STRING,
  crawled_at STRING,
  content_hash STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/dev_fixture';

INSERT OVERWRITE TABLE jobinsight_ods.ods_job_raw PARTITION (dt = '${hivevar:dt}')
SELECT source, source_job_id, job_url, title, company_name, city, district, location_text, company_url, company_size, industry_name, salary_text, experience_text, education_text, responsibility_text, requirement_text, description_text, posted_at_raw, posted_at_date, tags, skill_tags, welfare_tags, is_active, crawled_at, content_hash, 'dev_fixture' FROM jobinsight_stg.dev_fixture;
