-- 由 bin/upgrade_spec2.sh 调用：只在虚拟机已按 Spec-1 建过表时执行一次。
-- 删掉列有变化的外部表（只删元数据，数据目录保留），随后 init_warehouse 按新 DDL 重建，spec2_msck.sql 找回已有分区。
DROP TABLE IF EXISTS jobinsight_ods.ods_llm_extract_raw;
DROP TABLE IF EXISTS jobinsight_dwd.dwd_job_detail;
DROP TABLE IF EXISTS jobinsight_ads.ads_new_skill_candidate;
DROP TABLE IF EXISTS jobinsight_ads.ads_llm_eval;
DROP TABLE IF EXISTS jobinsight_stg.stg_skill_suggest;
DROP TABLE IF EXISTS jobinsight_stg.stg_llm_eval;
DROP TABLE IF EXISTS jobinsight_stg.exp_srv_job_detail;
DROP TABLE IF EXISTS jobinsight_stg.exp_skill_candidate;
DROP TABLE IF EXISTS jobinsight_stg.exp_ads_llm_eval;
