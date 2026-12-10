-- 节点 llm_input：大模型抽取输入（去重后、有正文、境内、在抽样范围内的岗位）→ stg_llm_input。
-- 放在 dwd_job_detail 之前，使大模型给出的岗位类别能进入岗位宽表；文本取 jobclean 切段结果（已脱敏）。
-- 同一文本多个岗位由 Python 按输入哈希只调用一次。
INSERT OVERWRITE TABLE jobinsight_stg.stg_llm_input
SELECT b.job_id, b.content_hash, coalesce(ji_blank(e.job_title), b.title_raw), coalesce(e.job_category, 'other'),
       e.responsibility_text, e.requirement_text, e.desc_cleaned
FROM (SELECT * FROM jobinsight_dwd.dwd_job_base WHERE dt = '${hivevar:dt}') b
JOIN jobinsight_stg.stg_enrich_out e ON e.job_id = b.job_id
WHERE coalesce(e.has_text, 0) = 1 AND b.is_overseas = 0 AND ji_llm_sampled(b.content_hash) = 1;
