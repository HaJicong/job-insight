-- 由 pipeline/src/jiwh/tools/gen_export.py 生成，勿手改；Hive DDL 变更后重新生成。
-- 云端 MariaDB：ji_ads 库只放数仓回流表。回流账号 ji_loader 只对本库有权限；后端账号对本库只读。
-- 授权按库给（RENAME 切换后表级授权会跟着表名丢失）：
--   GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, DROP, ALTER ON ji_ads.* TO 'ji_loader'@'localhost';
--   GRANT SELECT ON ji_ads.* TO '<后端账号>'@'<后端主机>';
-- 表结构变更：本文件只做 CREATE IF NOT EXISTS；Hive DDL 改列后须 DROP 对应的 t 与 t__stg 再执行（ji_ads 全是可重算数据）。
CREATE DATABASE IF NOT EXISTS ji_ads DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE ji_ads;

CREATE TABLE IF NOT EXISTS ads_sync_batch (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  batch_id VARCHAR(64) NOT NULL COMMENT '一次回流的批次号（dt + 时间戳）',
  dt VARCHAR(10) NOT NULL,
  table_name VARCHAR(64) NOT NULL,
  row_count BIGINT NOT NULL,
  export_mode VARCHAR(16) NOT NULL COMMENT 'datax / json',
  finished_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_batch (batch_id), KEY idx_table (table_name, finished_at)
) ENGINE=InnoDB COMMENT='数仓回流批次记录';

CREATE TABLE IF NOT EXISTS pipeline_run_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  host VARCHAR(64) NOT NULL COMMENT '写日志的机器',
  logged_at DATETIME NOT NULL,
  dt VARCHAR(10) NULL,
  node VARCHAR(64) NOT NULL COMMENT 'Azkaban 节点名或 manual',
  event VARCHAR(16) NOT NULL COMMENT 'start / done / fail / skip ...',
  detail VARCHAR(1000) NULL,
  line_hash CHAR(40) NOT NULL COMMENT 'sha1(host + 原始行)，INSERT IGNORE 去重',
  UNIQUE KEY uk_line (line_hash), KEY idx_time (logged_at), KEY idx_dt_node (dt, node)
) ENGINE=InnoDB COMMENT='数仓运行日志（report_and_refresh 节点同步）';

-- 来源 jobinsight_dim.dim_category
CREATE TABLE IF NOT EXISTS `dim_category` (
  `category_code` VARCHAR(191) NOT NULL,
  `category_cn` VARCHAR(255) NULL,
  `is_tech` INT NULL,
  `sort_no` INT NULL,
  PRIMARY KEY (`category_code`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `dim_category__stg` LIKE `dim_category`;

-- 来源 jobinsight_dim.dim_education
CREATE TABLE IF NOT EXISTS `dim_education` (
  `education_level` VARCHAR(191) NOT NULL,
  `edu_rank` INT NULL,
  `sort_no` INT NULL,
  `note` VARCHAR(255) NULL,
  PRIMARY KEY (`education_level`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `dim_education__stg` LIKE `dim_education`;

-- 来源 jobinsight_dim.dim_bucket
CREATE TABLE IF NOT EXISTS `dim_bucket` (
  `bucket_type` VARCHAR(191) NOT NULL COMMENT 'salary / exp / size',
  `bucket_code` VARCHAR(191) NOT NULL,
  `bucket_label` VARCHAR(255) NULL,
  `lo` BIGINT NULL COMMENT '含',
  `hi` BIGINT NULL COMMENT '不含',
  `sort_no` INT NULL,
  PRIMARY KEY (`bucket_type`, `bucket_code`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `dim_bucket__stg` LIKE `dim_bucket`;

-- 来源 jobinsight_dim.dim_city
CREATE TABLE IF NOT EXISTS `dim_city` (
  `city` VARCHAR(191) NOT NULL,
  `province` VARCHAR(255) NULL,
  `region` VARCHAR(255) NULL COMMENT '华东/华北/华南/华中/西南/西北/东北/港澳台',
  `city_tier` VARCHAR(255) NULL COMMENT '一线/新一线/其他',
  `lng` DOUBLE NULL,
  `lat` DOUBLE NULL,
  `source` VARCHAR(255) NULL,
  PRIMARY KEY (`city`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `dim_city__stg` LIKE `dim_city`;

-- 来源 jobinsight_dim.dim_window
CREATE TABLE IF NOT EXISTS `dim_window` (
  `month` VARCHAR(191) NOT NULL COMMENT 'yyyy-MM',
  `window_id` VARCHAR(255) NULL COMMENT 'W1… / WX 表示被排除的稀疏月份',
  `window_label` VARCHAR(255) NULL,
  `start_month` VARCHAR(255) NULL,
  `end_month` VARCHAR(255) NULL,
  `n_jobs` BIGINT NULL COMMENT '窗口岗位数',
  `sort_no` INT NULL,
  PRIMARY KEY (`month`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `dim_window__stg` LIKE `dim_window`;

-- 来源 jobinsight_dim.dim_skill
CREATE TABLE IF NOT EXISTS `dim_skill` (
  `skill_id` VARCHAR(191) NOT NULL,
  `skill_name` VARCHAR(191) NULL,
  `skill_type` VARCHAR(255) NULL COMMENT 'language/framework/tool/method/knowledge/soft',
  `category_l1` VARCHAR(191) NULL,
  `category_l1_cn` VARCHAR(255) NULL,
  `category_l2` VARCHAR(255) NULL,
  `emerging_group` VARCHAR(255) NULL COMMENT 'none/ai_tool/llm_app/ai_core/bigdata_base',
  `learn_cost` INT NULL COMMENT '1-5',
  `domain` VARCHAR(255) NULL,
  `status` VARCHAR(255) NULL COMMENT 'active/merged/blocked',
  `source` VARCHAR(255) NULL COMMENT 'seed/manual/llm',
  `rule_trusted` INT NULL COMMENT 'H1 混合方案中规则命中可直接采信',
  `taxonomy_version` VARCHAR(255) NULL,
  PRIMARY KEY (`skill_id`),
  KEY `idx_skill_name` (`skill_name`),
  KEY `idx_category_l1` (`category_l1`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `dim_skill__stg` LIKE `dim_skill`;

-- 来源 jobinsight_dim.dim_skill_alias
CREATE TABLE IF NOT EXISTS `dim_skill_alias` (
  `rule_id` VARCHAR(191) NOT NULL,
  `norm_key` VARCHAR(191) NULL COMMENT 'exact/manual 规则的键',
  `pattern` VARCHAR(255) NULL COMMENT 'regex 规则（作用于 norm_key）',
  `skill_id` VARCHAR(191) NULL,
  `rule_type` VARCHAR(255) NULL COMMENT 'exact/manual/regex/llm_dedup',
  `priority` INT NULL,
  `approved_by` VARCHAR(255) NULL,
  `approved_at` VARCHAR(255) NULL,
  PRIMARY KEY (`rule_id`),
  KEY `idx_norm_key` (`norm_key`),
  KEY `idx_skill_id` (`skill_id`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `dim_skill_alias__stg` LIKE `dim_skill_alias`;

-- 来源 jobinsight_dim.dim_skill_relation
CREATE TABLE IF NOT EXISTS `dim_skill_relation` (
  `skill_a` VARCHAR(191) NOT NULL,
  `skill_b` VARCHAR(191) NOT NULL,
  `relation` VARCHAR(191) NOT NULL COMMENT 'prerequisite（a 先于 b）/ alternative',
  `confidence` DOUBLE NULL,
  `source` VARCHAR(255) NULL,
  `reviewed` INT NULL,
  PRIMARY KEY (`skill_a`, `skill_b`, `relation`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `dim_skill_relation__stg` LIKE `dim_skill_relation`;

-- 来源 jobinsight_dim.dim_skill_blocklist
CREATE TABLE IF NOT EXISTS `dim_skill_blocklist` (
  `norm_key` VARCHAR(191) NOT NULL,
  `reason` VARCHAR(255) NULL,
  `source` VARCHAR(255) NULL,
  PRIMARY KEY (`norm_key`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `dim_skill_blocklist__stg` LIKE `dim_skill_blocklist`;

-- 来源 jobinsight_dwd.dwd_job_detail
CREATE TABLE IF NOT EXISTS `srv_job_detail` (
  `job_id` VARCHAR(191) NOT NULL,
  `source` VARCHAR(255) NULL,
  `source_job_id` VARCHAR(255) NULL,
  `job_url` TEXT NULL,
  `job_title` VARCHAR(255) NULL,
  `title_raw` VARCHAR(255) NULL,
  `job_category` VARCHAR(191) NULL,
  `category_cn` VARCHAR(255) NULL,
  `company_name` VARCHAR(255) NULL,
  `company_size` VARCHAR(255) NULL,
  `size_bucket` VARCHAR(255) NULL,
  `industry_raw` VARCHAR(255) NULL,
  `industry_l1` VARCHAR(255) NULL,
  `city` VARCHAR(191) NULL,
  `district` VARCHAR(255) NULL,
  `province` VARCHAR(255) NULL,
  `region` VARCHAR(255) NULL,
  `city_tier` VARCHAR(191) NULL,
  `is_domestic` INT NULL,
  `is_overseas` INT NULL,
  `salary_text` TEXT NULL,
  `salary_min` BIGINT NULL,
  `salary_max` BIGINT NULL,
  `salary_avg` BIGINT NULL,
  `has_salary` INT NULL,
  `salary_bucket` VARCHAR(255) NULL,
  `experience_text` TEXT NULL,
  `experience_min` INT NULL,
  `experience_max` INT NULL,
  `exp_bucket` VARCHAR(255) NULL,
  `education_text` TEXT NULL,
  `education_level` VARCHAR(255) NULL,
  `edu_rank` INT NULL,
  `is_tech_related` INT NULL,
  `is_ai_related` INT NULL,
  `is_llm_related` INT NULL,
  `is_fresh_friendly` INT NULL,
  `in_scope` INT NULL,
  `posted_date` VARCHAR(255) NULL,
  `posted_month` VARCHAR(191) NULL,
  `window_id` VARCHAR(255) NULL,
  `crawl_date` VARCHAR(255) NULL,
  `responsibility_text` MEDIUMTEXT NULL,
  `requirement_text` MEDIUMTEXT NULL,
  `desc_cleaned` MEDIUMTEXT NULL,
  `seg_method` VARCHAR(255) NULL,
  `has_text` INT NULL,
  `content_hash` VARCHAR(255) NULL,
  `is_llm_sampled` INT NULL COMMENT '是否进入大模型抽取（HV_llm_sample_permille 按 content_hash 抽样，缺省 1000‰ 即全部）',
  `category_source` VARCHAR(255) NULL COMMENT 'job_category 的来源：llm（大模型）/ rule（jobclean 规则）',
  PRIMARY KEY (`job_id`),
  KEY `idx_job_category_city` (`job_category`, `city`),
  KEY `idx_city_tier` (`city_tier`),
  KEY `idx_posted_month` (`posted_month`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `srv_job_detail__stg` LIKE `srv_job_detail`;

-- 来源 jobinsight_dwd.dwd_job_skill
CREATE TABLE IF NOT EXISTS `srv_job_skill` (
  `job_id` VARCHAR(191) NOT NULL,
  `skill_id` VARCHAR(191) NOT NULL,
  `skill_name` VARCHAR(255) NULL,
  `skill_raw` TEXT NULL,
  `norm_key` VARCHAR(255) NULL,
  `skill_type` VARCHAR(255) NULL,
  `category_l1` VARCHAR(255) NULL,
  `emerging_group` VARCHAR(255) NULL,
  `level` VARCHAR(255) NULL COMMENT 'required / preferred',
  `evidence` TEXT NULL,
  `grounded` INT NULL,
  `extract_method` VARCHAR(255) NULL COMMENT 'llm / rule / both / manual',
  `model` VARCHAR(255) NULL,
  `prompt_version` VARCHAR(255) NULL,
  `extract_run_id` VARCHAR(255) NULL,
  `alias_rule_id` VARCHAR(255) NULL,
  `review_status` VARCHAR(255) NULL COMMENT 'unreviewed / confirmed / corrected / rejected / added',
  `is_effective` INT NULL COMMENT 'grounded=1 且未被驳回：进入所有指标',
  PRIMARY KEY (`job_id`, `skill_id`),
  KEY `idx_skill_id` (`skill_id`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `srv_job_skill__stg` LIKE `srv_job_skill`;

-- 来源 jobinsight_ads.ads_overview_kpi
CREATE TABLE IF NOT EXISTS `ads_overview_kpi` (
  `metric_key` VARCHAR(191) NOT NULL,
  `metric_value` DOUBLE NULL,
  `metric_text` VARCHAR(255) NULL,
  `sort_no` INT NULL,
  PRIMARY KEY (`metric_key`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_overview_kpi__stg` LIKE `ads_overview_kpi`;

-- 来源 jobinsight_ads.ads_category_dist
CREATE TABLE IF NOT EXISTS `ads_category_dist` (
  `job_category` VARCHAR(191) NOT NULL,
  `category_cn` VARCHAR(255) NULL,
  `sort_no` INT NULL,
  `job_cnt` BIGINT NULL,
  `share` DOUBLE NULL,
  `salary_n` BIGINT NULL,
  `salary_median` DOUBLE NULL,
  `fresh_ratio` DOUBLE NULL,
  `ai_ratio` DOUBLE NULL,
  `llm_ratio` DOUBLE NULL,
  `tier_mix` TEXT NULL COMMENT 'json {城市档: 岗位数}',
  `edu_mix` TEXT NULL COMMENT 'json {学历: 岗位数}',
  PRIMARY KEY (`job_category`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_category_dist__stg` LIKE `ads_category_dist`;

-- 来源 jobinsight_ads.ads_salary_box
CREATE TABLE IF NOT EXISTS `ads_salary_box` (
  `group_type` VARCHAR(191) NOT NULL COMMENT 'city/city_tier/edu/exp/category/size/industry/city_category',
  `group_value` VARCHAR(191) NOT NULL,
  `group_label` VARCHAR(255) NULL,
  `sort_no` INT NULL,
  `n` BIGINT NULL,
  `p05` DOUBLE NULL,
  `q1` DOUBLE NULL,
  `median` DOUBLE NULL,
  `q3` DOUBLE NULL,
  `p95` DOUBLE NULL,
  `mean` DOUBLE NULL,
  PRIMARY KEY (`group_type`, `group_value`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_salary_box__stg` LIKE `ads_salary_box`;

-- 来源 jobinsight_ads.ads_salary_cross
CREATE TABLE IF NOT EXISTS `ads_salary_cross` (
  `education_level` VARCHAR(191) NOT NULL,
  `edu_sort` INT NULL,
  `exp_bucket` VARCHAR(191) NOT NULL,
  `exp_label` VARCHAR(255) NULL,
  `exp_sort` INT NULL,
  `n` BIGINT NULL,
  `median` DOUBLE NULL,
  `small_sample` INT NULL,
  PRIMARY KEY (`education_level`, `exp_bucket`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_salary_cross__stg` LIKE `ads_salary_cross`;

-- 来源 jobinsight_ads.ads_salary_sample
CREATE TABLE IF NOT EXISTS `ads_salary_sample` (
  `group_type` VARCHAR(191) NOT NULL,
  `group_value` VARCHAR(191) NOT NULL,
  `job_id` VARCHAR(191) NOT NULL,
  `salary_avg` BIGINT NULL,
  PRIMARY KEY (`group_type`, `group_value`, `job_id`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_salary_sample__stg` LIKE `ads_salary_sample`;

-- 来源 jobinsight_ads.ads_skill_rank
CREATE TABLE IF NOT EXISTS `ads_skill_rank` (
  `scope_category` VARCHAR(191) NOT NULL COMMENT 'ALL 或类别代码',
  `skill_id` VARCHAR(191) NOT NULL,
  `skill_name` VARCHAR(255) NULL,
  `category_l1` VARCHAR(255) NULL,
  `emerging_group` VARCHAR(255) NULL,
  `job_cnt` BIGINT NULL,
  `n_scope` BIGINT NULL,
  `pen` DOUBLE NULL,
  `req_ratio` DOUBLE NULL,
  `salary_median_with` DOUBLE NULL,
  `prem` DOUBLE NULL,
  `rank_no` INT NULL,
  PRIMARY KEY (`scope_category`, `skill_id`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_skill_rank__stg` LIKE `ads_skill_rank`;

-- 来源 jobinsight_ads.ads_skill_cooccur
CREATE TABLE IF NOT EXISTS `ads_skill_cooccur` (
  `scope_category` VARCHAR(191) NOT NULL,
  `skill_a` VARCHAR(191) NOT NULL,
  `skill_b` VARCHAR(191) NOT NULL,
  `a_name` VARCHAR(255) NULL,
  `b_name` VARCHAR(255) NULL,
  `pair_cnt` BIGINT NULL,
  `support` DOUBLE NULL,
  `conf_ab` DOUBLE NULL,
  `conf_ba` DOUBLE NULL,
  `lift` DOUBLE NULL,
  PRIMARY KEY (`scope_category`, `skill_a`, `skill_b`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_skill_cooccur__stg` LIKE `ads_skill_cooccur`;

-- 来源 jobinsight_ads.ads_skill_community
CREATE TABLE IF NOT EXISTS `ads_skill_community` (
  `scope_category` VARCHAR(191) NOT NULL,
  `skill_id` VARCHAR(191) NOT NULL,
  `skill_name` VARCHAR(255) NULL,
  `community_id` INT NULL,
  `community_label` VARCHAR(255) NULL,
  `degree` INT NULL,
  `weighted_degree` DOUBLE NULL,
  `betweenness` DOUBLE NULL,
  `x` DOUBLE NULL,
  `y` DOUBLE NULL,
  PRIMARY KEY (`scope_category`, `skill_id`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_skill_community__stg` LIKE `ads_skill_community`;

-- 来源 jobinsight_ads.ads_city_opportunity
CREATE TABLE IF NOT EXISTS `ads_city_opportunity` (
  `city` VARCHAR(191) NOT NULL,
  `province` VARCHAR(255) NULL,
  `region` VARCHAR(255) NULL,
  `city_tier` VARCHAR(255) NULL,
  `lng` DOUBLE NULL,
  `lat` DOUBLE NULL,
  `job_cnt` BIGINT NULL,
  `tech_cnt` BIGINT NULL,
  `salary_n` BIGINT NULL,
  `salary_median` DOUBLE NULL,
  `fresh_ratio` DOUBLE NULL,
  `ai_ratio` DOUBLE NULL,
  `opportunity_index` DOUBLE NULL COMMENT '0.4·z(岗位数)+0.3·z(薪资中位数)+0.3·z(应届友好率)；岗位数 < min_city_n 为 NULL',
  `rank_no` INT NULL,
  `top_skills` TEXT NULL COMMENT 'json [{id,name,pen}] 前 5',
  PRIMARY KEY (`city`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_city_opportunity__stg` LIKE `ads_city_opportunity`;

-- 来源 jobinsight_ads.ads_industry_dist
CREATE TABLE IF NOT EXISTS `ads_industry_dist` (
  `industry_l1` VARCHAR(191) NOT NULL,
  `job_cnt` BIGINT NULL,
  `share` DOUBLE NULL,
  `salary_n` BIGINT NULL,
  `salary_median` DOUBLE NULL,
  `ai_ratio` DOUBLE NULL,
  `fresh_ratio` DOUBLE NULL,
  `top_skills` TEXT NULL COMMENT 'json [{id,name,pen}] 前 5',
  `category_mix` TEXT NULL COMMENT 'json {类别: 岗位数}',
  PRIMARY KEY (`industry_l1`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_industry_dist__stg` LIKE `ads_industry_dist`;

-- 来源 jobinsight_ads.ads_emerging_trend
CREATE TABLE IF NOT EXISTS `ads_emerging_trend` (
  `window_id` VARCHAR(191) NOT NULL,
  `window_label` VARCHAR(255) NULL,
  `sort_no` INT NULL,
  `emerging_group` VARCHAR(191) NOT NULL,
  `skill_id` VARCHAR(191) NOT NULL COMMENT '_ALL_ 表示技能组整体',
  `skill_name` VARCHAR(255) NULL,
  `n_jobs` BIGINT NULL,
  `hit_cnt` BIGINT NULL,
  `pen` DOUBLE NULL,
  `ci_low` DOUBLE NULL,
  `ci_high` DOUBLE NULL,
  PRIMARY KEY (`window_id`, `emerging_group`, `skill_id`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_emerging_trend__stg` LIKE `ads_emerging_trend`;

-- 来源 jobinsight_ads.ads_emerging_cross
CREATE TABLE IF NOT EXISTS `ads_emerging_cross` (
  `dim_type` VARCHAR(191) NOT NULL COMMENT 'category/city_tier/salary_bucket/edu',
  `dim_value` VARCHAR(191) NOT NULL,
  `dim_label` VARCHAR(255) NULL,
  `sort_no` INT NULL,
  `emerging_group` VARCHAR(191) NOT NULL,
  `n` BIGINT NULL,
  `hit_cnt` BIGINT NULL,
  `pen` DOUBLE NULL,
  `ci_low` DOUBLE NULL,
  `ci_high` DOUBLE NULL,
  `salary_median_hit` DOUBLE NULL,
  `salary_median_nohit` DOUBLE NULL,
  PRIMARY KEY (`dim_type`, `dim_value`, `emerging_group`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_emerging_cross__stg` LIKE `ads_emerging_cross`;

-- 来源 jobinsight_ads.ads_skill_market_profile
CREATE TABLE IF NOT EXISTS `ads_skill_market_profile` (
  `skill_id` VARCHAR(191) NOT NULL,
  `skill_name` VARCHAR(255) NULL,
  `category_l1` VARCHAR(255) NULL,
  `category_l1_cn` VARCHAR(255) NULL,
  `emerging_group` VARCHAR(255) NULL,
  `learn_cost` INT NULL,
  `job_cnt` BIGINT NULL,
  `pen_all` DOUBLE NULL,
  `req_ratio` DOUBLE NULL,
  `salary_median_with` DOUBLE NULL,
  `prem_all` DOUBLE NULL,
  `fresh_ratio` DOUBLE NULL,
  `top_categories` TEXT NULL COMMENT 'json [{code,name,cnt,pen}]',
  `top_cities` TEXT NULL COMMENT 'json [{city,cnt}]',
  `top_cooccur` TEXT NULL COMMENT 'json [{id,name,lift,pair}]',
  PRIMARY KEY (`skill_id`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_skill_market_profile__stg` LIKE `ads_skill_market_profile`;

-- 来源 jobinsight_ads.ads_category_skill_profile
CREATE TABLE IF NOT EXISTS `ads_category_skill_profile` (
  `job_category` VARCHAR(191) NOT NULL,
  `region_scope` VARCHAR(191) NOT NULL COMMENT 'ALL / 一线 / 新一线 / 其他',
  `skill_id` VARCHAR(191) NOT NULL,
  `skill_name` VARCHAR(255) NULL,
  `category_l1` VARCHAR(255) NULL,
  `n_group` BIGINT NULL,
  `pen` DOUBLE NULL,
  `req_ratio` DOUBLE NULL,
  `prem` DOUBLE NULL,
  `weight` DOUBLE NULL,
  `rank_no` INT NULL,
  PRIMARY KEY (`job_category`, `region_scope`, `skill_id`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_category_skill_profile__stg` LIKE `ads_category_skill_profile`;

-- 来源 jobinsight_ads.ads_job_skill_index
CREATE TABLE IF NOT EXISTS `ads_job_skill_index` (
  `job_id` VARCHAR(191) NOT NULL,
  `job_title` VARCHAR(255) NULL,
  `company_name` VARCHAR(255) NULL,
  `job_category` VARCHAR(191) NULL,
  `city` VARCHAR(255) NULL,
  `province` VARCHAR(255) NULL,
  `city_tier` VARCHAR(191) NULL,
  `edu_rank` INT NULL,
  `education_level` VARCHAR(255) NULL,
  `experience_min` INT NULL,
  `is_fresh_friendly` INT NULL,
  `salary_min` BIGINT NULL,
  `salary_max` BIGINT NULL,
  `salary_avg` BIGINT NULL,
  `posted_date` VARCHAR(255) NULL,
  `skill_ids` TEXT NULL COMMENT '逗号分隔，全部有效技能',
  `required_ids` TEXT NULL COMMENT '逗号分隔，必备技能',
  `skill_cnt` INT NULL,
  PRIMARY KEY (`job_id`),
  KEY `idx_job_category_city_tier` (`job_category`, `city_tier`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_job_skill_index__stg` LIKE `ads_job_skill_index`;

-- 来源 jobinsight_ads.ads_new_skill_candidate
CREATE TABLE IF NOT EXISTS `skill_candidate` (
  `norm_key` VARCHAR(191) NOT NULL,
  `raw_examples` TEXT NULL COMMENT 'json 数组，最多 5 种原始写法',
  `freq` BIGINT NULL COMMENT '涉及岗位数',
  `mention_cnt` BIGINT NULL,
  `sample_evidence` TEXT NULL,
  `sample_job_id` VARCHAR(255) NULL,
  `top_category` VARCHAR(255) NULL,
  `suggested_skill_id` VARCHAR(255) NULL,
  `suggest_type` VARCHAR(255) NULL COMMENT 'alias / new / block（T2 建议）',
  `suggest_reason` TEXT NULL,
  `suggest_payload` TEXT NULL COMMENT 'JSON：新技能的规范名、类型、一级分类、新兴组、学习成本、置信度、模型',
  PRIMARY KEY (`norm_key`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `skill_candidate__stg` LIKE `skill_candidate`;

-- 来源 jobinsight_ads.ads_llm_eval
CREATE TABLE IF NOT EXISTS `ads_llm_eval` (
  `run_id` VARCHAR(191) NOT NULL,
  `system` VARCHAR(191) NOT NULL COMMENT 'R0 / 各供应商系统名 / H2 投票 / A1 零样本消融',
  `model` VARCHAR(255) NULL,
  `prompt_version` VARCHAR(255) NULL,
  `split` VARCHAR(191) NOT NULL,
  `n_jobs` BIGINT NULL,
  `precision_micro` DOUBLE NULL,
  `recall_micro` DOUBLE NULL,
  `f1` DOUBLE NULL,
  `f1_ci_low` DOUBLE NULL,
  `f1_ci_high` DOUBLE NULL,
  `macro_f1` DOUBLE NULL,
  `coverage` DOUBLE NULL,
  `halluc_rate` DOUBLE NULL,
  `json_valid` DOUBLE NULL,
  `level_acc` DOUBLE NULL,
  `self_consistency` DOUBLE NULL,
  `latency_p50` DOUBLE NULL,
  `latency_p95` DOUBLE NULL,
  `cost_per_1k` DOUBLE NULL,
  `composite_score` DOUBLE NULL,
  `category_acc` DOUBLE NULL,
  `created_at` VARCHAR(255) NULL,
  PRIMARY KEY (`run_id`, `system`, `split`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_llm_eval__stg` LIKE `ads_llm_eval`;

-- 来源 jobinsight_ads.ads_data_quality
CREATE TABLE IF NOT EXISTS `ads_data_quality` (
  `check_id` VARCHAR(191) NOT NULL,
  `layer` VARCHAR(255) NULL,
  `table_name` VARCHAR(255) NULL,
  `metric` VARCHAR(255) NULL,
  `value` DOUBLE NULL,
  `threshold` DOUBLE NULL,
  `op` VARCHAR(255) NULL COMMENT '>= / <= / = / between',
  `severity` VARCHAR(255) NULL COMMENT 'block 不通过即 Flow 失败 / warn 只告警',
  `passed` INT NULL,
  `note` TEXT NULL,
  PRIMARY KEY (`check_id`)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS `ads_data_quality__stg` LIKE `ads_data_quality`;
