-- ADS：每张表对应一个页面/服务的数据契约（见 Plan §2.6、§4.6），全部经 export_mariadb 回流到云端 ji_ads 库。
-- 约定：比率列取值 [0,1]；样本不足时数值列为 NULL 而不是 0；json 列为合法 JSON 文本。
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_overview_kpi (
  metric_key STRING, metric_value DOUBLE, metric_text STRING, sort_no INT
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_overview_kpi'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_overview_kpi', 'ji.mysql.pk'='metric_key');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_category_dist (
  job_category STRING, category_cn STRING, sort_no INT, job_cnt BIGINT, share DOUBLE,
  salary_n BIGINT, salary_median DOUBLE, fresh_ratio DOUBLE, ai_ratio DOUBLE, llm_ratio DOUBLE,
  tier_mix STRING COMMENT 'json {城市档: 岗位数}', edu_mix STRING COMMENT 'json {学历: 岗位数}'
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_category_dist'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_category_dist', 'ji.mysql.pk'='job_category',
  'ji.mysql.text'='tier_mix,edu_mix');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_salary_box (
  group_type STRING COMMENT 'city/city_tier/edu/exp/category/size/industry/city_category', group_value STRING,
  group_label STRING, sort_no INT, n BIGINT,
  p05 DOUBLE, q1 DOUBLE, median DOUBLE, q3 DOUBLE, p95 DOUBLE, mean DOUBLE
) COMMENT '真实分位数（percentile 精确计算），须线取 P5/P95；n < min_group_n 的组不输出'
PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_salary_box'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_salary_box', 'ji.mysql.pk'='group_type,group_value');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_salary_cross (
  education_level STRING, edu_sort INT, exp_bucket STRING, exp_label STRING, exp_sort INT,
  n BIGINT, median DOUBLE, small_sample INT
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_salary_cross'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_salary_cross', 'ji.mysql.pk'='education_level,exp_bucket');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_salary_sample (
  group_type STRING, group_value STRING, job_id STRING, salary_avg BIGINT
) COMMENT '箱线图叠加散点：每组按 job_id 哈希取前 200 个' PARTITIONED BY (dt STRING) STORED AS ORC
LOCATION '${hivevar:wh}/ads/ads_salary_sample'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_salary_sample', 'ji.mysql.pk'='group_type,group_value,job_id');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_skill_rank (
  scope_category STRING COMMENT 'ALL 或类别代码', skill_id STRING, skill_name STRING, category_l1 STRING,
  emerging_group STRING, job_cnt BIGINT, n_scope BIGINT, pen DOUBLE, req_ratio DOUBLE,
  salary_median_with DOUBLE, prem DOUBLE, rank_no INT
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_skill_rank'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_skill_rank', 'ji.mysql.pk'='scope_category,skill_id');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_skill_cooccur (
  scope_category STRING, skill_a STRING, skill_b STRING, a_name STRING, b_name STRING,
  pair_cnt BIGINT, support DOUBLE, conf_ab DOUBLE, conf_ba DOUBLE, lift DOUBLE
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_skill_cooccur'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_skill_cooccur', 'ji.mysql.pk'='scope_category,skill_a,skill_b');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_skill_community (
  scope_category STRING, skill_id STRING, skill_name STRING, community_id INT, community_label STRING,
  degree INT, weighted_degree DOUBLE, betweenness DOUBLE, x DOUBLE, y DOUBLE
) COMMENT 'Python networkx Louvain + spring_layout 预计算' PARTITIONED BY (dt STRING) STORED AS ORC
LOCATION '${hivevar:wh}/ads/ads_skill_community'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_skill_community', 'ji.mysql.pk'='scope_category,skill_id');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_city_opportunity (
  city STRING, province STRING, region STRING, city_tier STRING, lng DOUBLE, lat DOUBLE,
  job_cnt BIGINT, tech_cnt BIGINT, salary_n BIGINT, salary_median DOUBLE, fresh_ratio DOUBLE, ai_ratio DOUBLE,
  opportunity_index DOUBLE COMMENT '0.4·z(岗位数)+0.3·z(薪资中位数)+0.3·z(应届友好率)；岗位数 < min_city_n 为 NULL',
  rank_no INT, top_skills STRING COMMENT 'json [{id,name,pen}] 前 5'
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_city_opportunity'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_city_opportunity', 'ji.mysql.pk'='city',
  'ji.mysql.text'='top_skills');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_industry_dist (
  industry_l1 STRING, job_cnt BIGINT, share DOUBLE, salary_n BIGINT, salary_median DOUBLE,
  ai_ratio DOUBLE, fresh_ratio DOUBLE,
  top_skills STRING COMMENT 'json [{id,name,pen}] 前 5', category_mix STRING COMMENT 'json {类别: 岗位数}'
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_industry_dist'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_industry_dist', 'ji.mysql.pk'='industry_l1',
  'ji.mysql.text'='top_skills,category_mix');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_emerging_trend (
  window_id STRING, window_label STRING, sort_no INT, emerging_group STRING,
  skill_id STRING COMMENT '_ALL_ 表示技能组整体', skill_name STRING,
  n_jobs BIGINT, hit_cnt BIGINT, pen DOUBLE, ci_low DOUBLE, ci_high DOUBLE
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_emerging_trend'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_emerging_trend', 'ji.mysql.pk'='window_id,emerging_group,skill_id');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_emerging_cross (
  dim_type STRING COMMENT 'category/city_tier/salary_bucket/edu', dim_value STRING, dim_label STRING, sort_no INT,
  emerging_group STRING, n BIGINT, hit_cnt BIGINT, pen DOUBLE, ci_low DOUBLE, ci_high DOUBLE,
  salary_median_hit DOUBLE, salary_median_nohit DOUBLE
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_emerging_cross'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_emerging_cross', 'ji.mysql.pk'='dim_type,dim_value,emerging_group');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_skill_market_profile (
  skill_id STRING, skill_name STRING, category_l1 STRING, category_l1_cn STRING, emerging_group STRING, learn_cost INT,
  job_cnt BIGINT, pen_all DOUBLE, req_ratio DOUBLE, salary_median_with DOUBLE, prem_all DOUBLE, fresh_ratio DOUBLE,
  top_categories STRING COMMENT 'json [{code,name,cnt,pen}]', top_cities STRING COMMENT 'json [{city,cnt}]',
  top_cooccur STRING COMMENT 'json [{id,name,lift,pair}]'
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_skill_market_profile'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_skill_market_profile', 'ji.mysql.pk'='skill_id',
  'ji.mysql.text'='top_categories,top_cities,top_cooccur');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_category_skill_profile (
  job_category STRING, region_scope STRING COMMENT 'ALL / 一线 / 新一线 / 其他', skill_id STRING, skill_name STRING,
  category_l1 STRING, n_group BIGINT, pen DOUBLE, req_ratio DOUBLE, prem DOUBLE, weight DOUBLE, rank_no INT
) COMMENT '岗位群目标技能集 T_G（每组按 weight 取前 40）' PARTITIONED BY (dt STRING) STORED AS ORC
LOCATION '${hivevar:wh}/ads/ads_category_skill_profile'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_category_skill_profile',
  'ji.mysql.pk'='job_category,region_scope,skill_id');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_job_skill_index (
  job_id STRING, job_title STRING, company_name STRING, job_category STRING, city STRING, province STRING,
  city_tier STRING, edu_rank INT, education_level STRING, experience_min INT, is_fresh_friendly INT,
  salary_min BIGINT, salary_max BIGINT, salary_avg BIGINT, posted_date STRING,
  skill_ids STRING COMMENT '逗号分隔，全部有效技能', required_ids STRING COMMENT '逗号分隔，必备技能', skill_cnt INT
) COMMENT '学生服务内存索引（S2/S3/S4），后端启动时全量载入' PARTITIONED BY (dt STRING) STORED AS ORC
LOCATION '${hivevar:wh}/ads/ads_job_skill_index'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_job_skill_index', 'ji.mysql.pk'='job_id',
  'ji.mysql.index'='job_category,city_tier', 'ji.mysql.text'='skill_ids,required_ids');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_new_skill_candidate (
  norm_key STRING, raw_examples STRING COMMENT 'json 数组，最多 5 种原始写法', freq BIGINT COMMENT '涉及岗位数',
  mention_cnt BIGINT, sample_evidence STRING, sample_job_id STRING, top_category STRING,
  suggested_skill_id STRING, suggest_type STRING COMMENT 'alias / new / block（T2 建议）', suggest_reason STRING,
  suggest_payload STRING COMMENT 'JSON：新技能的规范名、类型、一级分类、新兴组、学习成本、置信度、模型'
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_new_skill_candidate'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='skill_candidate', 'ji.mysql.pk'='norm_key',
  'ji.mysql.text'='raw_examples,sample_evidence,suggest_reason,suggest_payload');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_llm_eval (
  run_id STRING, system STRING COMMENT 'R0 / 各供应商系统名 / H2 投票 / A1 零样本消融', model STRING, prompt_version STRING, split STRING,
  n_jobs BIGINT, precision_micro DOUBLE, recall_micro DOUBLE, f1 DOUBLE, f1_ci_low DOUBLE, f1_ci_high DOUBLE,
  macro_f1 DOUBLE, coverage DOUBLE, halluc_rate DOUBLE, json_valid DOUBLE, level_acc DOUBLE, self_consistency DOUBLE,
  latency_p50 DOUBLE, latency_p95 DOUBLE, cost_per_1k DOUBLE, composite_score DOUBLE, category_acc DOUBLE, created_at STRING
) COMMENT '由 jobinsight_llm_eval Flow 写入（jiwh.llm.eval 输出 stg_llm_eval）' PARTITIONED BY (dt STRING) STORED AS ORC
LOCATION '${hivevar:wh}/ads/ads_llm_eval'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_llm_eval', 'ji.mysql.pk'='run_id,system,split');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ads.ads_data_quality (
  check_id STRING, layer STRING, table_name STRING, metric STRING, value DOUBLE, threshold DOUBLE,
  op STRING COMMENT '>= / <= / = / between', severity STRING COMMENT 'block 不通过即 Flow 失败 / warn 只告警',
  passed INT, note STRING
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/ads/ads_data_quality'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='ads_data_quality', 'ji.mysql.pk'='check_id',
  'ji.mysql.text'='note');
