-- bin/dq_diff.sh <salary|exp|edu|city>：列出 Hive 解析与旧 Python 不一致的前 20 条（只输出原文字段与两侧解析值，便于贴回对话）
SELECT b.job_id, b.salary_text, b.salary_min, b.salary_max, e.py_salary_min, e.py_salary_max
FROM (SELECT * FROM jobinsight_dwd.dwd_job_base WHERE dt = '${hivevar:dt}') b JOIN jobinsight_stg.stg_enrich_out e ON e.job_id = b.job_id
WHERE '${hivevar:kind}' = 'salary' AND NOT ((b.salary_min <=> e.py_salary_min) AND (b.salary_max <=> e.py_salary_max)) LIMIT 20;

SELECT b.job_id, b.experience_text, b.experience_min, b.experience_max, e.py_exp_min, e.py_exp_max
FROM (SELECT * FROM jobinsight_dwd.dwd_job_base WHERE dt = '${hivevar:dt}') b JOIN jobinsight_stg.stg_enrich_out e ON e.job_id = b.job_id
WHERE '${hivevar:kind}' = 'exp' AND NOT ((b.experience_min <=> e.py_exp_min) AND (b.experience_max <=> e.py_exp_max)) LIMIT 20;

SELECT b.job_id, b.education_text, b.education_level, e.py_edu
FROM (SELECT * FROM jobinsight_dwd.dwd_job_base WHERE dt = '${hivevar:dt}') b JOIN jobinsight_stg.stg_enrich_out e ON e.job_id = b.job_id
WHERE '${hivevar:kind}' = 'edu' AND IF(b.education_level IN ('中专及以下', '未注明'), '', b.education_level) <> coalesce(e.py_edu, '') LIMIT 20;

SELECT b.job_id, b.city_raw, b.city, b.province, e.py_city, e.py_province
FROM (SELECT * FROM jobinsight_dwd.dwd_job_base WHERE dt = '${hivevar:dt}') b JOIN jobinsight_stg.stg_enrich_out e ON e.job_id = b.job_id
WHERE '${hivevar:kind}' = 'city' AND coalesce(b.city, '') <> coalesce(e.py_city, '') LIMIT 20;
