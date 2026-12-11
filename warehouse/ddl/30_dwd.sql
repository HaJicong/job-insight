-- DWD：一行一岗位（去重、标准化）与一行一岗位一技能（桥接事实）。
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dwd.dwd_job_base (
  job_id STRING, source STRING, source_job_id STRING, job_url STRING, title_raw STRING,
  company_name STRING, company_size STRING, size_bucket STRING, industry_raw STRING,
  city_raw STRING, city STRING, district STRING, province STRING, country STRING, is_domestic INT,
  is_overseas INT COMMENT '境外或港澳台：不进入分析口径；城市未知的岗位保留',
  salary_text STRING, salary_min BIGINT, salary_max BIGINT, salary_avg BIGINT,
  experience_text STRING, experience_min INT, experience_max INT,
  education_text STRING, education_level STRING,
  posted_date STRING, posted_month STRING, crawl_date STRING, content_hash STRING, dup_cnt INT COMMENT '同一岗位的重复抓取条数'
) COMMENT 'Hive SQL 标准化结果（薪资/经验/学历/城市解析镜像旧 jobclean）'
PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dwd/dwd_job_base'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dwd.dwd_job_detail (
  job_id STRING, source STRING, source_job_id STRING, job_url STRING,
  job_title STRING, title_raw STRING, job_category STRING, category_cn STRING,
  company_name STRING, company_size STRING, size_bucket STRING, industry_raw STRING, industry_l1 STRING,
  city STRING, district STRING, province STRING, region STRING, city_tier STRING, is_domestic INT, is_overseas INT,
  salary_text STRING, salary_min BIGINT, salary_max BIGINT, salary_avg BIGINT, has_salary INT, salary_bucket STRING,
  experience_text STRING, experience_min INT, experience_max INT, exp_bucket STRING,
  education_text STRING, education_level STRING, edu_rank INT,
  is_tech_related INT, is_ai_related INT, is_llm_related INT, is_fresh_friendly INT, in_scope INT,
  posted_date STRING, posted_month STRING, window_id STRING, crawl_date STRING,
  responsibility_text STRING, requirement_text STRING, desc_cleaned STRING, seg_method STRING, has_text INT,
  content_hash STRING, is_llm_sampled INT COMMENT '是否进入大模型抽取（HV_llm_sample_permille 按 content_hash 抽样，缺省 1000‰ 即全部）',
  category_source STRING COMMENT 'job_category 的来源：llm（大模型）/ rule（jobclean 规则）'
) COMMENT '岗位明细宽表'
PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dwd/dwd_job_detail'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='srv_job_detail', 'ji.mysql.pk'='job_id',
  'ji.mysql.index'='job_category,city;city_tier;posted_month',
  'ji.mysql.text'='job_url,responsibility_text,requirement_text,desc_cleaned,salary_text,experience_text,education_text');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dwd.dwd_job_skill (
  job_id STRING, skill_id STRING, skill_name STRING, skill_raw STRING, norm_key STRING,
  skill_type STRING, category_l1 STRING, emerging_group STRING,
  level STRING COMMENT 'required / preferred', evidence STRING, grounded INT,
  extract_method STRING COMMENT 'llm / rule / both / manual', model STRING, prompt_version STRING,
  extract_run_id STRING, alias_rule_id STRING,
  review_status STRING COMMENT 'unreviewed / confirmed / corrected / rejected / added',
  is_effective INT COMMENT 'grounded=1 且未被驳回：进入所有指标'
) COMMENT '岗位-技能桥接事实（含证据与来源链）'
PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dwd/dwd_job_skill'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='srv_job_skill', 'ji.mysql.pk'='job_id,skill_id',
  'ji.mysql.index'='skill_id', 'ji.mysql.text'='evidence,skill_raw');
