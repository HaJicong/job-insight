-- 节点 dwd_job_skill：技能提及（stg_skill_mention：规则 R0 + 大模型解析）→ 别名归一 → 黑名单过滤 → 人工校验回写。
-- 规则变更（别名/黑名单/审批）只需重跑本节点及下游，零 API 成本。rule_mode：all（无大模型时）/ trusted（H1 混合）/ off。

-- 1) 本批出现过的 norm_key → skill_id（exact/manual 优先，其次 regex；黑名单剔除）
CREATE TEMPORARY TABLE tmp_keymap STORED AS ORC AS
SELECT k.norm_key,
       CASE WHEN bl.norm_key IS NOT NULL THEN 'blocked'
            WHEN coalesce(ex.skill_id, rx.skill_id) IS NOT NULL THEN 'matched' ELSE 'unmatched' END AS map_status,
       IF(bl.norm_key IS NULL, coalesce(ex.skill_id, rx.skill_id), CAST(NULL AS STRING)) AS skill_id,
       IF(bl.norm_key IS NULL, coalesce(ex.rule_id, rx.rule_id), CAST(NULL AS STRING)) AS rule_id
FROM (SELECT DISTINCT norm_key FROM jobinsight_stg.stg_skill_mention WHERE ji_blank(norm_key) IS NOT NULL) k
LEFT JOIN (SELECT norm_key FROM jobinsight_dim.dim_skill_blocklist WHERE dt = '${hivevar:dt}') bl ON bl.norm_key = k.norm_key
LEFT JOIN (
  SELECT norm_key, skill_id, rule_id FROM (
    SELECT a.*, row_number() OVER (PARTITION BY norm_key ORDER BY priority, rule_id) AS rn
    FROM jobinsight_dim.dim_skill_alias a WHERE dt = '${hivevar:dt}' AND rule_type <> 'regex') x WHERE rn = 1
) ex ON ex.norm_key = k.norm_key
LEFT JOIN (
  SELECT norm_key, skill_id, rule_id FROM (
    SELECT kk.norm_key, a.skill_id, a.rule_id, row_number() OVER (PARTITION BY kk.norm_key ORDER BY a.priority, a.rule_id) AS rn
    FROM (SELECT DISTINCT norm_key FROM jobinsight_stg.stg_skill_mention) kk
    CROSS JOIN (SELECT * FROM jobinsight_dim.dim_skill_alias WHERE dt = '${hivevar:dt}' AND rule_type = 'regex') a
    WHERE kk.norm_key RLIKE a.pattern) y WHERE rn = 1
) rx ON rx.norm_key = k.norm_key;

-- 2) 归一 + 同一岗位同一技能合并（证据优先级：grounded > required > 大模型 > 证据更长）
CREATE TEMPORARY TABLE tmp_job_skill_best STORED AS ORC AS
SELECT job_id, skill_id, skill_raw, norm_key,
       IF(any_req = 1, 'required', 'preferred') AS level, evidence, any_grounded AS grounded,
       IF(n_methods > 1, 'both', extract_method) AS extract_method, model, prompt_version, extract_run_id, alias_rule_id
FROM (
  SELECT f.*,
         row_number() OVER (PARTITION BY f.job_id, f.skill_id
                            ORDER BY f.grounded DESC, IF(f.level = 'required', 0, 1), IF(f.extract_method = 'llm', 0, 1),
                                     length(f.evidence) DESC, f.skill_raw) AS rn,
         max(IF(f.level = 'required', 1, 0)) OVER (PARTITION BY f.job_id, f.skill_id) AS any_req,
         max(f.grounded) OVER (PARTITION BY f.job_id, f.skill_id) AS any_grounded,
         size(collect_set(f.extract_method) OVER (PARTITION BY f.job_id, f.skill_id)) AS n_methods
  FROM (
    SELECT m.job_id, km.skill_id, m.skill_raw, m.norm_key, m.level, m.evidence, coalesce(m.grounded, 0) AS grounded,
           m.extract_method, m.model, m.prompt_version, m.extract_run_id, km.rule_id AS alias_rule_id
    FROM jobinsight_stg.stg_skill_mention m
    JOIN tmp_keymap km ON km.norm_key = m.norm_key AND km.map_status = 'matched'
    JOIN (SELECT * FROM jobinsight_dim.dim_skill WHERE dt = '${hivevar:dt}' AND status = 'active') s ON s.skill_id = km.skill_id
    WHERE m.extract_method <> 'rule' OR '${hivevar:rule_mode}' = 'all'
       OR ('${hivevar:rule_mode}' = 'trusted' AND s.rule_trusted = 1)
  ) f
) r WHERE rn = 1;

-- 3) 人工校验回写：每个（岗位, 技能）取最近一次判定；corrected 改写技能，added 补录漏抽
INSERT OVERWRITE TABLE jobinsight_dwd.dwd_job_skill PARTITION (dt = '${hivevar:dt}')
SELECT u.job_id, u.skill_id, s.skill_name, u.skill_raw, u.norm_key, s.skill_type, s.category_l1, s.emerging_group,
       u.level, u.evidence, u.grounded, u.extract_method, u.model, u.prompt_version, u.extract_run_id, u.alias_rule_id,
       u.review_status, IF(u.grounded = 1 AND u.review_status <> 'rejected', 1, 0)
FROM (
  SELECT x.*, row_number() OVER (PARTITION BY x.job_id, x.skill_id ORDER BY x.src_rank) AS rn
  FROM (
    SELECT b.job_id,
           IF(rv.verdict = 'corrected' AND ji_blank(rv.corrected_skill_id) IS NOT NULL, rv.corrected_skill_id, b.skill_id) AS skill_id,
           b.skill_raw, b.norm_key, coalesce(IF(rv.verdict = 'corrected', ji_blank(rv.level), NULL), b.level) AS level,
           b.evidence, b.grounded, b.extract_method, b.model, b.prompt_version, b.extract_run_id, b.alias_rule_id,
           CASE rv.verdict WHEN 'confirmed' THEN 'confirmed' WHEN 'rejected' THEN 'rejected'
                           WHEN 'corrected' THEN 'corrected' ELSE 'unreviewed' END AS review_status,
           1 AS src_rank
    FROM tmp_job_skill_best b
    LEFT JOIN (
      SELECT * FROM (SELECT r.*, row_number() OVER (PARTITION BY job_id, skill_id ORDER BY reviewed_at DESC, review_id DESC) AS rn
                     FROM jobinsight_ods.ods_review_record r WHERE dt <= '${hivevar:dt}' AND verdict <> 'added') t WHERE rn = 1
    ) rv ON rv.job_id = b.job_id AND rv.skill_id = b.skill_id
    UNION ALL
    SELECT a.job_id, a.skill_id, CAST(NULL AS STRING), CAST(NULL AS STRING), coalesce(ji_blank(a.level), 'required'),
           a.evidence, 1, 'manual', 'human', CAST(NULL AS STRING), concat('RV', CAST(a.review_id AS STRING)), CAST(NULL AS STRING),
           'added', 2
    FROM (SELECT * FROM (SELECT r.*, row_number() OVER (PARTITION BY job_id, skill_id ORDER BY reviewed_at DESC, review_id DESC) AS rn
                         FROM jobinsight_ods.ods_review_record r WHERE dt <= '${hivevar:dt}' AND verdict = 'added') t WHERE rn = 1) a
  ) x
) u
JOIN (SELECT * FROM jobinsight_dim.dim_skill WHERE dt = '${hivevar:dt}') s ON s.skill_id = u.skill_id
WHERE u.rn = 1;

-- 4) 新技能候选：本批未命中别名且未拉黑的写法（只看大模型提及；规则 R0 只会命中词典内的词）；建议来自 skill_suggest
-- 候选为空是正常情况（LLM_ENABLED=0，或候选全部审批后回流 Flow 重算），而 Hive 3.1 的 INSERT OVERWRITE 结果为空时
-- 不清旧分区（mini-Hive 实测），会留下上一次的候选：先删本批分区目录，空结果时 Hive 会重建空目录。
dfs -rm -r -f ${hivevar:wh}/ads/ads_new_skill_candidate/dt=${hivevar:dt};
INSERT OVERWRITE TABLE jobinsight_ads.ads_new_skill_candidate PARTITION (dt = '${hivevar:dt}')
SELECT c.norm_key,
       concat('[', concat_ws(',', collect_set(ji_jstr(c.skill_raw))), ']'),
       count(DISTINCT c.job_id), count(1),
       max(IF(c.pick = 1, c.evidence, NULL)), max(IF(c.pick = 1, c.job_id, NULL)), max(IF(c.pick = 1, c.job_category, NULL)),
       max(sg.suggested_skill_id), max(sg.suggest_type), max(sg.suggest_reason), max(sg.suggest_payload)
FROM (
  SELECT m.norm_key, m.skill_raw, m.job_id, m.evidence, d.job_category,
         row_number() OVER (PARTITION BY m.norm_key ORDER BY m.grounded DESC, length(m.evidence) DESC, m.job_id) AS pick
  FROM jobinsight_stg.stg_skill_mention m
  JOIN tmp_keymap km ON km.norm_key = m.norm_key AND km.map_status = 'unmatched'
  LEFT JOIN (SELECT job_id, job_category FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}') d ON d.job_id = m.job_id
  WHERE m.extract_method <> 'rule'
) c
LEFT JOIN jobinsight_stg.stg_skill_suggest sg ON sg.norm_key = c.norm_key
GROUP BY c.norm_key;
