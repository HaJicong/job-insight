-- DWS：可加性汇总 + 岗位技能画像。分位数不可再聚合，ADS 的中位数/四分位一律从 DWD 或画像表直接算。
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dws.dws_job_skill_profile (
  job_id STRING, job_category STRING, city STRING, city_tier STRING, industry_l1 STRING,
  education_level STRING, exp_bucket STRING, salary_bucket STRING, posted_month STRING, window_id STRING,
  salary_avg BIGINT, has_salary INT, is_fresh_friendly INT,
  skill_ids ARRAY<STRING>, required_ids ARRAY<STRING>, skill_cnt INT,
  has_ai_tool INT, has_llm_app INT, has_ai_core INT, has_bigdata_base INT
) COMMENT '一行一岗位的技能画像（只含 is_effective=1 的技能；无技能岗位 skill_cnt=0）'
PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dws/dws_job_skill_profile'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dws.dws_job_agg (
  city STRING, job_category STRING, education_level STRING, exp_bucket STRING, posted_month STRING,
  job_cnt BIGINT, salary_cnt BIGINT, salary_sum BIGINT, fresh_cnt BIGINT, ai_cnt BIGINT, llm_cnt BIGINT,
  ai_tool_cnt BIGINT, skill_job_cnt BIGINT
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dws/dws_job_agg'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dws.dws_skill_agg (
  skill_id STRING, job_category STRING, city_tier STRING, window_id STRING,
  job_cnt BIGINT, required_cnt BIGINT, salary_cnt BIGINT, salary_sum BIGINT, fresh_cnt BIGINT
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dws/dws_skill_agg'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dws.dws_skill_pair (
  job_category STRING, skill_a STRING, skill_b STRING, pair_cnt BIGINT
) COMMENT 'skill_a < skill_b' PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dws/dws_skill_pair'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

-- 岗位群 × 技能的需求统计（§2.4 的 pen/req/prem/w），供 ads_skill_rank 与 ads_category_skill_profile 共用
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dws.dws_group_skill_stat (
  group_type STRING COMMENT 'ALL / category / category_tier', group_key STRING,
  job_category STRING, city_tier STRING, skill_id STRING,
  n_group BIGINT COMMENT '群内技能非空岗位数', job_cnt BIGINT, required_cnt BIGINT,
  pen DOUBLE, req_ratio DOUBLE,
  salary_n_with BIGINT, salary_n_without BIGINT, median_with DOUBLE, median_without DOUBLE,
  prem DOUBLE COMMENT '两侧有效薪资样本都不少于 min_prem_n（默认 30）才计算', weight DOUBLE
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dws/dws_group_skill_stat'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');
