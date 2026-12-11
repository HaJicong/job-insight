-- 由 gen_export.py 生成，勿手改。降级导出（EXPORT_MODE=json）：Hive 写 JSON Lines，jiwh.tools.load_mariadb 读入影子表。
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_dim_category (
  category_code STRING,
  category_cn STRING,
  is_tech INT,
  sort_no INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/dim_category';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_dim_education (
  education_level STRING,
  edu_rank INT,
  sort_no INT,
  note STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/dim_education';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_dim_bucket (
  bucket_type STRING,
  bucket_code STRING,
  bucket_label STRING,
  lo BIGINT,
  hi BIGINT,
  sort_no INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/dim_bucket';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_dim_city (
  city STRING,
  province STRING,
  region STRING,
  city_tier STRING,
  lng DOUBLE,
  lat DOUBLE,
  source STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/dim_city';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_dim_window (
  month STRING,
  window_id STRING,
  window_label STRING,
  start_month STRING,
  end_month STRING,
  n_jobs BIGINT,
  sort_no INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/dim_window';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_dim_skill (
  skill_id STRING,
  skill_name STRING,
  skill_type STRING,
  category_l1 STRING,
  category_l1_cn STRING,
  category_l2 STRING,
  emerging_group STRING,
  learn_cost INT,
  domain STRING,
  status STRING,
  source STRING,
  rule_trusted INT,
  taxonomy_version STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/dim_skill';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_dim_skill_alias (
  rule_id STRING,
  norm_key STRING,
  pattern STRING,
  skill_id STRING,
  rule_type STRING,
  priority INT,
  approved_by STRING,
  approved_at STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/dim_skill_alias';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_dim_skill_relation (
  skill_a STRING,
  skill_b STRING,
  relation STRING,
  confidence DOUBLE,
  source STRING,
  reviewed INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/dim_skill_relation';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_dim_skill_blocklist (
  norm_key STRING,
  reason STRING,
  source STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/dim_skill_blocklist';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_srv_job_detail (
  job_id STRING,
  source STRING,
  source_job_id STRING,
  job_url STRING,
  job_title STRING,
  title_raw STRING,
  job_category STRING,
  category_cn STRING,
  company_name STRING,
  company_size STRING,
  size_bucket STRING,
  industry_raw STRING,
  industry_l1 STRING,
  city STRING,
  district STRING,
  province STRING,
  region STRING,
  city_tier STRING,
  is_domestic INT,
  is_overseas INT,
  salary_text STRING,
  salary_min BIGINT,
  salary_max BIGINT,
  salary_avg BIGINT,
  has_salary INT,
  salary_bucket STRING,
  experience_text STRING,
  experience_min INT,
  experience_max INT,
  exp_bucket STRING,
  education_text STRING,
  education_level STRING,
  edu_rank INT,
  is_tech_related INT,
  is_ai_related INT,
  is_llm_related INT,
  is_fresh_friendly INT,
  in_scope INT,
  posted_date STRING,
  posted_month STRING,
  window_id STRING,
  crawl_date STRING,
  responsibility_text STRING,
  requirement_text STRING,
  desc_cleaned STRING,
  seg_method STRING,
  has_text INT,
  content_hash STRING,
  is_llm_sampled INT,
  category_source STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/srv_job_detail';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_srv_job_skill (
  job_id STRING,
  skill_id STRING,
  skill_name STRING,
  skill_raw STRING,
  norm_key STRING,
  skill_type STRING,
  category_l1 STRING,
  emerging_group STRING,
  level STRING,
  evidence STRING,
  grounded INT,
  extract_method STRING,
  model STRING,
  prompt_version STRING,
  extract_run_id STRING,
  alias_rule_id STRING,
  review_status STRING,
  is_effective INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/srv_job_skill';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_overview_kpi (
  metric_key STRING,
  metric_value DOUBLE,
  metric_text STRING,
  sort_no INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_overview_kpi';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_category_dist (
  job_category STRING,
  category_cn STRING,
  sort_no INT,
  job_cnt BIGINT,
  share DOUBLE,
  salary_n BIGINT,
  salary_median DOUBLE,
  fresh_ratio DOUBLE,
  ai_ratio DOUBLE,
  llm_ratio DOUBLE,
  tier_mix STRING,
  edu_mix STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_category_dist';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_salary_box (
  group_type STRING,
  group_value STRING,
  group_label STRING,
  sort_no INT,
  n BIGINT,
  p05 DOUBLE,
  q1 DOUBLE,
  median DOUBLE,
  q3 DOUBLE,
  p95 DOUBLE,
  mean DOUBLE
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_salary_box';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_salary_cross (
  education_level STRING,
  edu_sort INT,
  exp_bucket STRING,
  exp_label STRING,
  exp_sort INT,
  n BIGINT,
  median DOUBLE,
  small_sample INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_salary_cross';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_salary_sample (
  group_type STRING,
  group_value STRING,
  job_id STRING,
  salary_avg BIGINT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_salary_sample';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_skill_rank (
  scope_category STRING,
  skill_id STRING,
  skill_name STRING,
  category_l1 STRING,
  emerging_group STRING,
  job_cnt BIGINT,
  n_scope BIGINT,
  pen DOUBLE,
  req_ratio DOUBLE,
  salary_median_with DOUBLE,
  prem DOUBLE,
  rank_no INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_skill_rank';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_skill_cooccur (
  scope_category STRING,
  skill_a STRING,
  skill_b STRING,
  a_name STRING,
  b_name STRING,
  pair_cnt BIGINT,
  support DOUBLE,
  conf_ab DOUBLE,
  conf_ba DOUBLE,
  lift DOUBLE
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_skill_cooccur';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_skill_community (
  scope_category STRING,
  skill_id STRING,
  skill_name STRING,
  community_id INT,
  community_label STRING,
  degree INT,
  weighted_degree DOUBLE,
  betweenness DOUBLE,
  x DOUBLE,
  y DOUBLE
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_skill_community';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_city_opportunity (
  city STRING,
  province STRING,
  region STRING,
  city_tier STRING,
  lng DOUBLE,
  lat DOUBLE,
  job_cnt BIGINT,
  tech_cnt BIGINT,
  salary_n BIGINT,
  salary_median DOUBLE,
  fresh_ratio DOUBLE,
  ai_ratio DOUBLE,
  opportunity_index DOUBLE,
  rank_no INT,
  top_skills STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_city_opportunity';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_industry_dist (
  industry_l1 STRING,
  job_cnt BIGINT,
  share DOUBLE,
  salary_n BIGINT,
  salary_median DOUBLE,
  ai_ratio DOUBLE,
  fresh_ratio DOUBLE,
  top_skills STRING,
  category_mix STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_industry_dist';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_emerging_trend (
  window_id STRING,
  window_label STRING,
  sort_no INT,
  emerging_group STRING,
  skill_id STRING,
  skill_name STRING,
  n_jobs BIGINT,
  hit_cnt BIGINT,
  pen DOUBLE,
  ci_low DOUBLE,
  ci_high DOUBLE
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_emerging_trend';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_emerging_cross (
  dim_type STRING,
  dim_value STRING,
  dim_label STRING,
  sort_no INT,
  emerging_group STRING,
  n BIGINT,
  hit_cnt BIGINT,
  pen DOUBLE,
  ci_low DOUBLE,
  ci_high DOUBLE,
  salary_median_hit DOUBLE,
  salary_median_nohit DOUBLE
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_emerging_cross';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_skill_market_profile (
  skill_id STRING,
  skill_name STRING,
  category_l1 STRING,
  category_l1_cn STRING,
  emerging_group STRING,
  learn_cost INT,
  job_cnt BIGINT,
  pen_all DOUBLE,
  req_ratio DOUBLE,
  salary_median_with DOUBLE,
  prem_all DOUBLE,
  fresh_ratio DOUBLE,
  top_categories STRING,
  top_cities STRING,
  top_cooccur STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_skill_market_profile';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_category_skill_profile (
  job_category STRING,
  region_scope STRING,
  skill_id STRING,
  skill_name STRING,
  category_l1 STRING,
  n_group BIGINT,
  pen DOUBLE,
  req_ratio DOUBLE,
  prem DOUBLE,
  weight DOUBLE,
  rank_no INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_category_skill_profile';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_job_skill_index (
  job_id STRING,
  job_title STRING,
  company_name STRING,
  job_category STRING,
  city STRING,
  province STRING,
  city_tier STRING,
  edu_rank INT,
  education_level STRING,
  experience_min INT,
  is_fresh_friendly INT,
  salary_min BIGINT,
  salary_max BIGINT,
  salary_avg BIGINT,
  posted_date STRING,
  skill_ids STRING,
  required_ids STRING,
  skill_cnt INT
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_job_skill_index';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_skill_candidate (
  norm_key STRING,
  raw_examples STRING,
  freq BIGINT,
  mention_cnt BIGINT,
  sample_evidence STRING,
  sample_job_id STRING,
  top_category STRING,
  suggested_skill_id STRING,
  suggest_type STRING,
  suggest_reason STRING,
  suggest_payload STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/skill_candidate';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_llm_eval (
  run_id STRING,
  system STRING,
  model STRING,
  prompt_version STRING,
  split STRING,
  n_jobs BIGINT,
  precision_micro DOUBLE,
  recall_micro DOUBLE,
  f1 DOUBLE,
  f1_ci_low DOUBLE,
  f1_ci_high DOUBLE,
  macro_f1 DOUBLE,
  coverage DOUBLE,
  halluc_rate DOUBLE,
  json_valid DOUBLE,
  level_acc DOUBLE,
  self_consistency DOUBLE,
  latency_p50 DOUBLE,
  latency_p95 DOUBLE,
  cost_per_1k DOUBLE,
  composite_score DOUBLE,
  category_acc DOUBLE,
  created_at STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_llm_eval';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.exp_ads_data_quality (
  check_id STRING,
  layer STRING,
  table_name STRING,
  metric STRING,
  value DOUBLE,
  threshold DOUBLE,
  op STRING,
  severity STRING,
  passed INT,
  note STRING
)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/exp/ads_data_quality';
