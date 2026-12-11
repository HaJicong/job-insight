-- ODS：原样保存，只追加批次信息。DataX hdfswriter 写 ORC 后 ADD PARTITION。
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ods.ods_job_raw (
  source               STRING COMMENT '来源站点 zhilian/tencent',
  source_job_id        STRING,
  job_url              STRING,
  title                STRING,
  company_name         STRING,
  city                 STRING,
  district             STRING,
  location_text        STRING,
  company_url          STRING,
  company_size         STRING,
  industry_name        STRING,
  salary_text          STRING,
  experience_text      STRING,
  education_text       STRING,
  responsibility_text  STRING,
  requirement_text     STRING,
  description_text     STRING,
  posted_at_raw        STRING,
  posted_at_date       STRING,
  tags                 STRING,
  skill_tags           STRING,
  welfare_tags         STRING,
  is_active            STRING,
  crawled_at           STRING,
  content_hash         STRING,
  ingest_batch         STRING COMMENT '入仓批次（sqlite 文件名 + 导入时间）'
) COMMENT '招聘岗位原始数据（RAW 25 字段）'
PARTITIONED BY (dt STRING)
STORED AS ORC
LOCATION '${hivevar:wh}/ods/ods_job_raw'
TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

-- 大模型原始输出：不可变事实，llm_extract 按 dt/model 写 JSON Lines，随后 MSCK REPAIR 登记分区（ods_llm_partition.sql）
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ods.ods_llm_extract_raw (
  input_key       STRING COMMENT 'sha256(model + prompt_version + 规范化输入)，即缓存键',
  content_hash    STRING,
  job_id          STRING COMMENT '代表岗位（同文本多岗位只抽一次）',
  prompt_version  STRING,
  model_id        STRING COMMENT '供应商模型 ID（分区 model 是 conf/llm_providers.yaml 里的系统名）',
  run_id          STRING,
  raw_output      STRING,
  parse_status    STRING COMMENT 'ok / repaired / invalid / error',
  tokens_in       BIGINT,
  tokens_out      BIGINT,
  latency_ms      BIGINT,
  cached          INT,
  created_at      STRING
) COMMENT '大模型抽取原始输出'
PARTITIONED BY (dt STRING, model STRING)
ROW FORMAT SERDE '${hivevar:json_serde}'
STORED AS TEXTFILE
LOCATION '${hivevar:wh}/ods/ods_llm_extract_raw';

-- 以下三张由 review_feedback Flow 的 pull_review 节点（pymysql 或 S7 导出文件）拉回，经 stg_pull_* 载入；云端列契约见 sql/mariadb/review_pull_contract.sql
CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ods.ods_review_record (
  review_id           BIGINT,
  round_id            STRING,
  job_id              STRING,
  skill_id            STRING,
  verdict             STRING COMMENT 'confirmed / rejected / corrected / added',
  corrected_skill_id  STRING,
  level               STRING,
  evidence            STRING,
  reviewer            STRING COMMENT '管理员账号 ID',
  reviewed_at         STRING
) COMMENT '人工校验记录' PARTITIONED BY (dt STRING) STORED AS ORC
LOCATION '${hivevar:wh}/ods/ods_review_record' TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ods.ods_gov_alias (
  change_id    BIGINT,
  norm_key     STRING,
  skill_id     STRING COMMENT 'action=block 时为空',
  action       STRING COMMENT 'alias / block',
  reason       STRING,
  approved_by  STRING,
  approved_at  STRING
) COMMENT '已审批的别名与黑名单' PARTITIONED BY (dt STRING) STORED AS ORC
LOCATION '${hivevar:wh}/ods/ods_gov_alias' TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');

CREATE EXTERNAL TABLE IF NOT EXISTS jobinsight_ods.ods_gov_skill (
  skill_id        STRING,
  skill_name      STRING,
  skill_type      STRING,
  category_l1     STRING,
  category_l2     STRING,
  emerging_group  STRING,
  learn_cost      INT,
  approved_by     STRING,
  approved_at     STRING
) COMMENT '已审批的新技能' PARTITIONED BY (dt STRING) STORED AS ORC
LOCATION '${hivevar:wh}/ods/ods_gov_skill' TBLPROPERTIES ('orc.compress'='${hivevar:orc_codec}');
