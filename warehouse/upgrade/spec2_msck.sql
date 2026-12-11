-- 由 bin/upgrade_spec2.sh 调用：重建后的分区表找回数据目录里已有的分区。
MSCK REPAIR TABLE jobinsight_ods.ods_llm_extract_raw;
MSCK REPAIR TABLE jobinsight_dwd.dwd_job_detail;
MSCK REPAIR TABLE jobinsight_ads.ads_new_skill_candidate;
MSCK REPAIR TABLE jobinsight_ads.ads_llm_eval;
