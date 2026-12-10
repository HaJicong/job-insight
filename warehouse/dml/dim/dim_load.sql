-- 节点 dim_load：种子 CSV（stg.seed_*，由 bin/dim_load.sh 上传）+ 云端已审批治理记录（ods_gov_*）→ DIM 当批分区。
-- 治理记录优先级：同一 norm_key 以最近一次审批为准（alias 覆盖种子映射；block 同时移除该键的别名）。

INSERT OVERWRITE TABLE jobinsight_dim.dim_category PARTITION (dt = '${hivevar:dt}')
SELECT category_code, category_cn, CAST(is_tech AS INT), CAST(sort_no AS INT) FROM jobinsight_stg.seed_dim_category;

INSERT OVERWRITE TABLE jobinsight_dim.dim_education PARTITION (dt = '${hivevar:dt}')
SELECT education_level, CAST(edu_rank AS INT), CAST(sort_no AS INT), note FROM jobinsight_stg.seed_dim_education;

INSERT OVERWRITE TABLE jobinsight_dim.dim_bucket PARTITION (dt = '${hivevar:dt}')
SELECT bucket_type, bucket_code, bucket_label, CAST(ji_blank(lo) AS BIGINT), CAST(ji_blank(hi) AS BIGINT), CAST(sort_no AS INT)
FROM jobinsight_stg.seed_dim_bucket;

INSERT OVERWRITE TABLE jobinsight_dim.dim_city PARTITION (dt = '${hivevar:dt}')
SELECT city, province, region, city_tier, CAST(ji_blank(lng) AS DOUBLE), CAST(ji_blank(lat) AS DOUBLE), source
FROM jobinsight_stg.seed_dim_city;

INSERT OVERWRITE TABLE jobinsight_dim.dim_city_alias PARTITION (dt = '${hivevar:dt}')
SELECT alias_name, ji_blank(city), ji_blank(province), country, CAST(is_china AS INT), kind, source
FROM jobinsight_stg.seed_dim_city_alias;

-- 行业：本批出现过的原始行业名 × 关键词规则，取优先级最高（数字小）、关键词最长的一条
INSERT OVERWRITE TABLE jobinsight_dim.dim_industry PARTITION (dt = '${hivevar:dt}')
SELECT r.industry_raw, coalesce(m.industry_l1, '未分类'), m.keyword
FROM (SELECT DISTINCT ji_blank(industry_name) AS industry_raw
      FROM jobinsight_ods.ods_job_raw WHERE dt = '${hivevar:dt}' AND ji_blank(industry_name) IS NOT NULL) r
LEFT JOIN (
  SELECT industry_raw, industry_l1, keyword FROM (
    SELECT r2.industry_raw, k.industry_l1, k.keyword,
           row_number() OVER (PARTITION BY r2.industry_raw
                              ORDER BY CAST(k.priority AS INT), length(k.keyword) DESC, k.keyword) AS rn
    FROM (SELECT DISTINCT ji_blank(industry_name) AS industry_raw
          FROM jobinsight_ods.ods_job_raw WHERE dt = '${hivevar:dt}' AND ji_blank(industry_name) IS NOT NULL) r2
    CROSS JOIN jobinsight_stg.seed_industry_rules k
    WHERE instr(r2.industry_raw, k.keyword) > 0) x
  WHERE rn = 1) m ON m.industry_raw = r.industry_raw;

-- 治理动作：每个 norm_key 只取最近一次审批
CREATE TEMPORARY TABLE tmp_gov_alias STORED AS ORC AS
SELECT norm_key, skill_id, action, reason, approved_by, approved_at, change_id FROM (
  SELECT g.*, row_number() OVER (PARTITION BY norm_key ORDER BY approved_at DESC, change_id DESC) AS rn
  FROM jobinsight_ods.ods_gov_alias g WHERE dt <= '${hivevar:dt}') x
WHERE rn = 1;

INSERT OVERWRITE TABLE jobinsight_dim.dim_skill_alias PARTITION (dt = '${hivevar:dt}')
SELECT s.rule_id, ji_blank(s.norm_key), ji_blank(s.pattern), s.skill_id, s.rule_type, CAST(s.priority AS INT), s.approved_by, s.approved_at
FROM jobinsight_stg.seed_skill_alias_seed s
LEFT JOIN tmp_gov_alias g ON g.norm_key = s.norm_key
WHERE g.norm_key IS NULL OR s.rule_type = 'regex'
UNION ALL
SELECT concat('GV', CAST(change_id AS STRING)), norm_key, CAST(NULL AS STRING), skill_id, 'manual', 5, approved_by, approved_at
FROM tmp_gov_alias WHERE action = 'alias';

INSERT OVERWRITE TABLE jobinsight_dim.dim_skill_blocklist PARTITION (dt = '${hivevar:dt}')
SELECT s.norm_key, s.reason, s.source FROM jobinsight_stg.seed_skill_blocklist_seed s
LEFT JOIN tmp_gov_alias g ON g.norm_key = s.norm_key
WHERE g.norm_key IS NULL
UNION ALL
SELECT norm_key, reason, 'review' FROM tmp_gov_alias WHERE action = 'block';

-- 技能：种子 + 已审批新技能（同 ID 以审批为准）；自身标准名被改映射到别的技能时标记 merged
INSERT OVERWRITE TABLE jobinsight_dim.dim_skill PARTITION (dt = '${hivevar:dt}')
SELECT u.skill_id, u.skill_name, u.skill_type, u.category_l1, coalesce(cn.category_l1_cn, u.category_l1), u.category_l2,
       u.emerging_group, u.learn_cost, u.domain,
       CASE WHEN mg.skill_id IS NOT NULL THEN 'merged' ELSE u.status END, u.source, u.rule_trusted, u.taxonomy_version
FROM (
  SELECT coalesce(g.skill_id, s.skill_id) AS skill_id, coalesce(g.skill_name, s.skill_name) AS skill_name,
         coalesce(g.skill_type, s.skill_type) AS skill_type, coalesce(g.category_l1, s.category_l1) AS category_l1,
         coalesce(g.category_l2, ji_blank(s.category_l2)) AS category_l2,
         coalesce(g.emerging_group, s.emerging_group, 'none') AS emerging_group,
         coalesce(g.learn_cost, CAST(s.learn_cost AS INT)) AS learn_cost, coalesce(s.domain, 'it') AS domain,
         coalesce(s.status, 'active') AS status, IF(g.skill_id IS NOT NULL AND s.skill_id IS NULL, 'review', s.source) AS source,
         coalesce(CAST(s.rule_trusted AS INT), 0) AS rule_trusted, coalesce(s.taxonomy_version, 'v1') AS taxonomy_version
  FROM jobinsight_stg.seed_skill_seed s
  FULL OUTER JOIN (
    SELECT * FROM (SELECT o.*, row_number() OVER (PARTITION BY skill_id ORDER BY approved_at DESC, dt DESC) AS rn
                   FROM jobinsight_ods.ods_gov_skill o WHERE dt <= '${hivevar:dt}') x WHERE rn = 1) g
    ON g.skill_id = s.skill_id) u
LEFT JOIN (SELECT l1 AS category_l1, l1_cn AS category_l1_cn FROM jobinsight_stg.seed_skill_l1) cn ON cn.category_l1 = u.category_l1
LEFT JOIN (
  SELECT DISTINCT e.skill_id FROM jobinsight_stg.seed_skill_alias_seed e
  JOIN tmp_gov_alias g ON g.norm_key = e.norm_key
  WHERE e.rule_type = 'exact' AND g.action = 'alias' AND g.skill_id <> e.skill_id) mg ON mg.skill_id = u.skill_id;

INSERT OVERWRITE TABLE jobinsight_dim.dim_skill_relation PARTITION (dt = '${hivevar:dt}')
SELECT skill_a, skill_b, relation, CAST(confidence AS DOUBLE), source, CAST(reviewed AS INT)
FROM jobinsight_stg.seed_skill_relation_seed;

-- 交换：当批技能词典 → Python（大模型投票、候选建议与评测用同一套归一规则，见 jiwh/llm/skilldict.py）
-- 外层 SELECT + DISTRIBUTE BY 让最终写出走一次 reduce：直接 INSERT … UNION ALL 会写成 HIVE_UNION_SUBDIR_* 子目录，
-- Python 侧（jiwh.whio.read_jsonl）只读表目录下的文件，读不到词典就会退回种子 CSV。
INSERT OVERWRITE TABLE jobinsight_stg.stg_skill_dict
SELECT * FROM (
SELECT 'skill', CAST(NULL AS STRING), CAST(NULL AS STRING), CAST(NULL AS STRING), skill_id, skill_name, skill_type,
       category_l1, emerging_group, status, CAST(NULL AS INT), CAST(NULL AS STRING)
FROM jobinsight_dim.dim_skill WHERE dt = '${hivevar:dt}'
UNION ALL
SELECT 'alias', rule_id, norm_key, pattern, skill_id, CAST(NULL AS STRING), CAST(NULL AS STRING), CAST(NULL AS STRING),
       CAST(NULL AS STRING), CAST(NULL AS STRING), priority, rule_type
FROM jobinsight_dim.dim_skill_alias WHERE dt = '${hivevar:dt}'
UNION ALL
SELECT 'block', CAST(NULL AS STRING), norm_key, CAST(NULL AS STRING), CAST(NULL AS STRING), CAST(NULL AS STRING),
       CAST(NULL AS STRING), CAST(NULL AS STRING), CAST(NULL AS STRING), CAST(NULL AS STRING), CAST(NULL AS INT), reason
FROM jobinsight_dim.dim_skill_blocklist WHERE dt = '${hivevar:dt}'
) u DISTRIBUTE BY 1;
