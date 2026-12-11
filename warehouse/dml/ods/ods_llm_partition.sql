-- llm_extract 写完 ods_llm_extract_raw/dt=…/model=… 后登记新分区（目录由 Python 写出，不经 INSERT）
MSCK REPAIR TABLE jobinsight_ods.ods_llm_extract_raw;
SELECT 'ods_llm_extract_raw_rows', model, count(1) FROM jobinsight_ods.ods_llm_extract_raw WHERE dt = '${hivevar:dt}' GROUP BY model;
