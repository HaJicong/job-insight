-- DIM：快照型，按 dt 分区保留每批版本；dim_load.sql 从种子 CSV（stg.seed_*）与 ODS 审批记录生成。
-- ji.export.* 属性驱动 MariaDB 镜像与 DataX 导出（pipeline/src/jiwh/tools/gen_export.py 解析）。
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_category (
  category_code STRING, category_cn STRING, is_tech INT, sort_no INT
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_category'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='dim_category', 'ji.mysql.pk'='category_code');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_education (
  education_level STRING, edu_rank INT, sort_no INT, note STRING
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_education'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='dim_education', 'ji.mysql.pk'='education_level');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_bucket (
  bucket_type STRING COMMENT 'salary / exp / size', bucket_code STRING, bucket_label STRING,
  lo BIGINT COMMENT '含', hi BIGINT COMMENT '不含', sort_no INT
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_bucket'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='dim_bucket', 'ji.mysql.pk'='bucket_type,bucket_code');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_city (
  city STRING, province STRING, region STRING COMMENT '华东/华北/华南/华中/西南/西北/东北/港澳台',
  city_tier STRING COMMENT '一线/新一线/其他', lng DOUBLE, lat DOUBLE, source STRING
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_city'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='dim_city', 'ji.mysql.pk'='city');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_city_alias (
  alias_name STRING, city STRING, province STRING, country STRING, is_china INT,
  kind STRING COMMENT 'city / alias / overseas / noncity', source STRING
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_city_alias'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_industry (
  industry_raw STRING, industry_l1 STRING, matched_keyword STRING
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_industry'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

-- 自适应时间窗（替代 dim_date）：一行一个月份，由 build_window 节点按样本量合并相邻月份
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_window (
  month STRING COMMENT 'yyyy-MM', window_id STRING COMMENT 'W1… / WX 表示被排除的稀疏月份',
  window_label STRING, start_month STRING, end_month STRING, n_jobs BIGINT COMMENT '窗口岗位数', sort_no INT
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_window'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='dim_window', 'ji.mysql.pk'='month');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_skill (
  skill_id STRING, skill_name STRING,
  skill_type STRING COMMENT 'language/framework/tool/method/knowledge/soft',
  category_l1 STRING, category_l1_cn STRING, category_l2 STRING,
  emerging_group STRING COMMENT 'none/ai_tool/llm_app/ai_core/bigdata_base',
  learn_cost INT COMMENT '1-5', domain STRING, status STRING COMMENT 'active/merged/blocked',
  source STRING COMMENT 'seed/manual/llm', rule_trusted INT COMMENT 'H1 混合方案中规则命中可直接采信', taxonomy_version STRING
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_skill'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='dim_skill', 'ji.mysql.pk'='skill_id',
               'ji.mysql.index'='skill_name;category_l1');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_skill_alias (
  rule_id STRING, norm_key STRING COMMENT 'exact/manual 规则的键', pattern STRING COMMENT 'regex 规则（作用于 norm_key）',
  skill_id STRING, rule_type STRING COMMENT 'exact/manual/regex/llm_dedup', priority INT,
  approved_by STRING, approved_at STRING
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_skill_alias'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='dim_skill_alias', 'ji.mysql.pk'='rule_id',
               'ji.mysql.index'='norm_key;skill_id');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_skill_relation (
  skill_a STRING, skill_b STRING, relation STRING COMMENT 'prerequisite（a 先于 b）/ alternative',
  confidence DOUBLE, source STRING, reviewed INT
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_skill_relation'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='dim_skill_relation', 'ji.mysql.pk'='skill_a,skill_b,relation');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_dim.dim_skill_blocklist (
  norm_key STRING, reason STRING, source STRING
) PARTITIONED BY (dt STRING) STORED AS ORC LOCATION '${hivevar:wh}/dim/dim_skill_blocklist'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}', 'ji.export'='dim_skill_blocklist', 'ji.mysql.pk'='norm_key');
