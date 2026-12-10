-- 节点 pull_review 的后半段：交换文件 → ODS 当批分区。云端表是全量快照，dim_load 按 norm_key / skill_id 取最新一条。
INSERT OVERWRITE TABLE jobinsight_ods.ods_review_record PARTITION (dt = '${hivevar:dt}')
SELECT review_id, round_id, job_id, skill_id, verdict, corrected_skill_id, level, evidence, reviewer, reviewed_at
FROM jobinsight_stg.stg_pull_review_record;

INSERT OVERWRITE TABLE jobinsight_ods.ods_gov_alias PARTITION (dt = '${hivevar:dt}')
SELECT change_id, norm_key, skill_id, action, reason, approved_by, approved_at
FROM jobinsight_stg.stg_pull_gov_alias;

INSERT OVERWRITE TABLE jobinsight_ods.ods_gov_skill PARTITION (dt = '${hivevar:dt}')
SELECT skill_id, skill_name, skill_type, category_l1, category_l2, emerging_group, learn_cost, approved_by, approved_at
FROM jobinsight_stg.stg_pull_gov_skill;
