-- 节点 ingest_ods 的后半段：DataX 已把 ORC 写到 ${wh}/ods/ods_job_raw/dt=<dt>/，这里登记分区并回报行数
ALTER TABLE jobinsight_ods.ods_job_raw ADD IF NOT EXISTS PARTITION (dt = '${hivevar:dt}');
SELECT 'ods_job_raw_rows', count(1) FROM jobinsight_ods.ods_job_raw WHERE dt = '${hivevar:dt}';
