-- 交换层：JSON Lines（hcatalog JsonSerDe）。每张表一个目录，由 bin/run_py.sh 负责 HDFS 上下行；
-- 写入方每次整体覆盖自己的文件，stg_skill_mention 允许多个生产者各写一个文件（rule.jsonl、llm_<model>.jsonl）。
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_enrich_in (
  job_id STRING,
  source STRING,
  source_job_id STRING,
  title STRING,
  company_name STRING,
  city STRING,
  district STRING,
  location_text STRING,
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
  crawled_at STRING,
  content_hash STRING
) COMMENT 'Hive → Python：待增强的去重后岗位（原始字段）'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_enrich_in';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_enrich_out (
  job_id STRING,
  job_title STRING,
  job_category STRING,
  is_tech_related INT,
  is_ai_related INT,
  is_llm_related INT,
  is_fresh_friendly INT,
  in_scope INT,
  responsibility_text STRING,
  requirement_text STRING,
  desc_cleaned STRING,
  seg_method STRING,
  has_text INT,
  py_salary_min BIGINT,
  py_salary_max BIGINT,
  py_exp_min INT,
  py_exp_max INT,
  py_edu STRING,
  py_city STRING,
  py_province STRING
) COMMENT 'Python → Hive：jobclean 文本增强结果 + 用于一致性比对的 Python 解析值'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_enrich_out';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_month_count (
  posted_month STRING,
  n_jobs BIGINT
) COMMENT 'Hive → Python：按发布月份计数'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_month_count';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_window (
  month STRING,
  window_id STRING,
  window_label STRING,
  start_month STRING,
  end_month STRING,
  n_jobs BIGINT,
  sort_no INT
) COMMENT 'Python → Hive：自适应时间窗'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_window';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_skill_mention (
  job_id STRING,
  skill_raw STRING,
  norm_key STRING,
  level STRING,
  evidence STRING,
  grounded INT,
  extract_method STRING,
  model STRING,
  prompt_version STRING,
  extract_run_id STRING
) COMMENT 'Python → Hive：技能提及（规则 R0 与大模型解析共用契约，一个生产者一个文件）'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_skill_mention';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_llm_input (
  job_id STRING,
  content_hash STRING,
  job_title STRING,
  job_category STRING,
  responsibility_text STRING,
  requirement_text STRING,
  desc_cleaned STRING
) COMMENT 'Hive → Python：大模型抽取输入（llm_input.sql 写出，llm_extract / llm_ground / 评测读取）'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_llm_input';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_cooccur (
  scope_category STRING,
  skill_a STRING,
  skill_b STRING,
  a_name STRING,
  b_name STRING,
  a_pen DOUBLE,
  b_pen DOUBLE,
  pair_cnt BIGINT,
  lift DOUBLE
) COMMENT 'Hive → Python：共现边（社区发现输入）'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_cooccur';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_community (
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
) COMMENT 'Python → Hive：社区与布局'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_community';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_skill_suggest (
  norm_key STRING,
  suggested_skill_id STRING,
  suggest_type STRING,
  suggest_reason STRING,
  suggest_payload STRING
) COMMENT 'Python → Hive：T2 候选建议（skill_suggest 写入；payload 为 JSON：新技能的规范名、类型、一级分类、新兴组、学习成本、置信度、模型）'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_skill_suggest';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_llm_eval (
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
) COMMENT 'Python → Hive：评测结果（jiwh.llm.eval 写入）'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_llm_eval';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_llm_category (
  job_id STRING,
  job_category STRING,
  model STRING,
  prompt_version STRING
) COMMENT 'Python → Hive：大模型给出的岗位类别（llm_ground 写出；dwd_job_detail 优先采用，缺失时回退规则类别）'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_llm_category';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_skill_dict (
  kind STRING COMMENT 'skill / alias / block',
  rule_id STRING,
  norm_key STRING,
  pattern STRING,
  skill_id STRING,
  skill_name STRING,
  skill_type STRING,
  category_l1 STRING,
  emerging_group STRING,
  status STRING,
  priority INT,
  rule_type STRING
) COMMENT 'Hive → Python：当批技能词典（dim_load 写出，含已审批的别名、黑名单与新技能），供投票、候选与评测归一'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/stg_skill_dict';

-- 种子 CSV（dims/*.csv，表头与列顺序必须一致；OpenCSVSerde 全部按 STRING 读取，dim_load.sql 负责类型转换）
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_dim_category (
  category_code STRING,
  category_cn STRING,
  is_tech STRING,
  sort_no STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/dim_category'
TBLPROPERTIES ('skip.header.line.count'='1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_dim_education (
  education_level STRING,
  edu_rank STRING,
  sort_no STRING,
  note STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/dim_education'
TBLPROPERTIES ('skip.header.line.count'='1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_dim_bucket (
  bucket_type STRING,
  bucket_code STRING,
  bucket_label STRING,
  lo STRING,
  hi STRING,
  sort_no STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/dim_bucket'
TBLPROPERTIES ('skip.header.line.count'='1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_dim_city (
  city STRING,
  province STRING,
  region STRING,
  city_tier STRING,
  lng STRING,
  lat STRING,
  source STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/dim_city'
TBLPROPERTIES ('skip.header.line.count'='1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_dim_city_alias (
  alias_name STRING,
  city STRING,
  province STRING,
  country STRING,
  is_china STRING,
  kind STRING,
  source STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/dim_city_alias'
TBLPROPERTIES ('skip.header.line.count'='1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_industry_rules (
  industry_l1 STRING,
  keyword STRING,
  priority STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/industry_rules'
TBLPROPERTIES ('skip.header.line.count'='1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_skill_seed (
  skill_id STRING,
  skill_name STRING,
  skill_type STRING,
  category_l1 STRING,
  category_l1_cn STRING,
  category_l2 STRING,
  emerging_group STRING,
  learn_cost STRING,
  domain STRING,
  status STRING,
  source STRING,
  rule_trusted STRING,
  taxonomy_version STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/skill_seed'
TBLPROPERTIES ('skip.header.line.count'='1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_skill_alias_seed (
  rule_id STRING,
  norm_key STRING,
  pattern STRING,
  skill_id STRING,
  rule_type STRING,
  priority STRING,
  approved_by STRING,
  approved_at STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/skill_alias_seed'
TBLPROPERTIES ('skip.header.line.count'='1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_skill_relation_seed (
  skill_a STRING,
  skill_b STRING,
  relation STRING,
  confidence STRING,
  source STRING,
  reviewed STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/skill_relation_seed'
TBLPROPERTIES ('skip.header.line.count'='1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_skill_blocklist_seed (
  norm_key STRING,
  reason STRING,
  source STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/skill_blocklist_seed'
TBLPROPERTIES ('skip.header.line.count'='1');

-- 云端 → Hive：人工校验与审批结果（jiwh.tools.pull_review 写出，字段与对应 ODS 表一致）
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_pull_review_record (
  review_id BIGINT, round_id STRING, job_id STRING, skill_id STRING, verdict STRING, corrected_skill_id STRING,
  level STRING, evidence STRING, reviewer STRING, reviewed_at STRING
) COMMENT '云端 → Hive：人工校验记录'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/pull/review_record';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_pull_gov_alias (
  change_id BIGINT, norm_key STRING, skill_id STRING, action STRING, reason STRING, approved_by STRING, approved_at STRING
) COMMENT '云端 → Hive：已审批别名与黑名单'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/pull/gov_alias';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.stg_pull_gov_skill (
  skill_id STRING, skill_name STRING, skill_type STRING, category_l1 STRING, category_l2 STRING, emerging_group STRING,
  learn_cost INT, approved_by STRING, approved_at STRING
) COMMENT '云端 → Hive：已审批新技能'
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/pull/gov_skill';

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_stg.seed_skill_l1 (
  l1 STRING,
  l1_cn STRING,
  definition STRING
)
ROW FORMAT SERDE 'org.apache.hadoop.hive.serde2.OpenCSVSerde'
WITH SERDEPROPERTIES ('separatorChar'=',', 'quoteChar'='"', 'escapeChar'='\\')
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/stg/seed/skill_l1'
TBLPROPERTIES ('skip.header.line.count'='1');
