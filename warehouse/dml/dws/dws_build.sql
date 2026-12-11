-- 节点 dws_build：岗位技能画像 + 可加性汇总 + 岗位群技能需求统计（§2.4 口径）。
-- 分析口径：is_overseas = 0（境外与港澳台除外，城市未知的岗位保留）。

-- 1) 岗位技能画像：一行一岗位；技能数组排好序，方便后面自连接取 a < b；下游一律先按 skill_cnt > 0 过滤
INSERT OVERWRITE TABLE jobinsight_dws.dws_job_skill_profile PARTITION (dt = '${hivevar:dt}')
SELECT d.job_id, d.job_category, d.city, d.city_tier, d.industry_l1, d.education_level, d.exp_bucket, d.salary_bucket,
       d.posted_month, d.window_id, IF(d.has_salary = 1, d.salary_avg, CAST(NULL AS BIGINT)), d.has_salary, d.is_fresh_friendly,
       s.skill_ids, s.required_ids, coalesce(s.skill_cnt, 0),  -- 无技能岗位数组为 NULL（Hive 的 array() 字面量类型推断不可靠）
       coalesce(s.has_ai_tool, 0), coalesce(s.has_llm_app, 0), coalesce(s.has_ai_core, 0), coalesce(s.has_bigdata_base, 0)
FROM (SELECT * FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}' AND is_overseas = 0) d
LEFT JOIN (
  SELECT job_id, sort_array(collect_set(skill_id)) AS skill_ids,
         sort_array(collect_set(IF(level = 'required', skill_id, NULL))) AS required_ids,
         count(DISTINCT skill_id) AS skill_cnt,
         max(IF(emerging_group = 'ai_tool', 1, 0)) AS has_ai_tool, max(IF(emerging_group = 'llm_app', 1, 0)) AS has_llm_app,
         max(IF(emerging_group = 'ai_core', 1, 0)) AS has_ai_core, max(IF(emerging_group = 'bigdata_base', 1, 0)) AS has_bigdata_base
  FROM jobinsight_dwd.dwd_job_skill WHERE dt = '${hivevar:dt}' AND is_effective = 1
  GROUP BY job_id) s ON s.job_id = d.job_id;

-- 2) 岗位汇总：城市 × 类别 × 学历 × 经验档 × 发布月
INSERT OVERWRITE TABLE jobinsight_dws.dws_job_agg PARTITION (dt = '${hivevar:dt}')
SELECT coalesce(d.city, '未知'), d.job_category, d.education_level, d.exp_bucket, coalesce(d.posted_month, '未知'),
       count(1), sum(d.has_salary), sum(IF(d.has_salary = 1, d.salary_avg, 0)), sum(d.is_fresh_friendly),
       sum(d.is_ai_related), sum(d.is_llm_related), sum(p.has_ai_tool), sum(IF(p.skill_cnt > 0, 1, 0))
FROM (SELECT * FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}' AND is_overseas = 0) d
JOIN (SELECT * FROM jobinsight_dws.dws_job_skill_profile WHERE dt = '${hivevar:dt}') p ON p.job_id = d.job_id
GROUP BY coalesce(d.city, '未知'), d.job_category, d.education_level, d.exp_bucket, coalesce(d.posted_month, '未知');

-- 3) 技能汇总：技能 × 类别 × 城市档 × 时间窗
INSERT OVERWRITE TABLE jobinsight_dws.dws_skill_agg PARTITION (dt = '${hivevar:dt}')
SELECT s.skill_id, p.job_category, p.city_tier, coalesce(p.window_id, 'WX'),
       count(1), sum(IF(array_contains(p.required_ids, s.skill_id), 1, 0)),
       sum(p.has_salary), sum(IF(p.has_salary = 1, p.salary_avg, 0)), sum(p.is_fresh_friendly)
FROM (SELECT * FROM jobinsight_dws.dws_job_skill_profile WHERE dt = '${hivevar:dt}' AND skill_cnt > 0) p
LATERAL VIEW explode(p.skill_ids) s AS skill_id
GROUP BY s.skill_id, p.job_category, p.city_tier, coalesce(p.window_id, 'WX');

-- 4) 技能对：同一岗位内两两组合（数组已排序，i < j 即 skill_a < skill_b）
INSERT OVERWRITE TABLE jobinsight_dws.dws_skill_pair PARTITION (dt = '${hivevar:dt}')
SELECT p.job_category, a.sa, b.sb, count(1)
FROM (SELECT * FROM jobinsight_dws.dws_job_skill_profile WHERE dt = '${hivevar:dt}' AND skill_cnt >= 2) p
LATERAL VIEW posexplode(p.skill_ids) a AS i, sa
LATERAL VIEW posexplode(p.skill_ids) b AS j, sb
WHERE a.i < b.j
GROUP BY p.job_category, a.sa, b.sb;

-- 5) 岗位群 × 技能：pen / req / prem / weight（ALL、类别、类别 × 城市档三种岗位群）
CREATE TEMPORARY TABLE tmp_job_group STORED AS ORC AS
SELECT p.job_id, g.group_type, g.group_key, g.g_category, g.g_tier, p.salary_avg, p.skill_ids, p.required_ids
FROM (SELECT * FROM jobinsight_dws.dws_job_skill_profile WHERE dt = '${hivevar:dt}' AND skill_cnt > 0) p
LATERAL VIEW stack(3,
  'ALL', 'ALL', 'ALL', 'ALL',
  'category', p.job_category, p.job_category, 'ALL',
  'category_tier', concat(p.job_category, '|', p.city_tier), p.job_category, p.city_tier) g AS group_type, group_key, g_category, g_tier;

CREATE TEMPORARY TABLE tmp_group_size STORED AS ORC AS
SELECT group_type, group_key, max(g_category) AS job_category, max(g_tier) AS city_tier,
       count(1) AS n_group, count(salary_avg) AS n_group_sal
FROM tmp_job_group GROUP BY group_type, group_key;

CREATE TEMPORARY TABLE tmp_group_skill STORED AS ORC AS
SELECT g.group_type, g.group_key, s.skill_id, count(1) AS job_cnt,
       sum(IF(array_contains(g.required_ids, s.skill_id), 1, 0)) AS required_cnt,
       count(g.salary_avg) AS salary_n_with,
       percentile(g.salary_avg, 0.5) AS median_with
FROM tmp_job_group g LATERAL VIEW explode(g.skill_ids) s AS skill_id
GROUP BY g.group_type, g.group_key, s.skill_id;

-- 不含该技能的岗位薪资中位数：只对两侧样本都够的（群, 技能）计算，避免无谓的笛卡尔展开
CREATE TEMPORARY TABLE tmp_group_without STORED AS ORC AS
SELECT c.group_type, c.group_key, c.skill_id, count(j.salary_avg) AS salary_n_without, percentile(j.salary_avg, 0.5) AS median_without
FROM (
  SELECT gs.group_type, gs.group_key, gs.skill_id FROM tmp_group_skill gs
  JOIN tmp_group_size z ON z.group_type = gs.group_type AND z.group_key = gs.group_key
  WHERE gs.salary_n_with >= ${hivevar:min_prem_n} AND z.n_group_sal - gs.salary_n_with >= ${hivevar:min_prem_n}
) c
JOIN tmp_job_group j ON j.group_type = c.group_type AND j.group_key = c.group_key
WHERE j.salary_avg IS NOT NULL AND NOT array_contains(j.skill_ids, c.skill_id)
GROUP BY c.group_type, c.group_key, c.skill_id;

INSERT OVERWRITE TABLE jobinsight_dws.dws_group_skill_stat PARTITION (dt = '${hivevar:dt}')
SELECT t.group_type, t.group_key, t.job_category, t.city_tier, t.skill_id, t.n_group, t.job_cnt, t.required_cnt,
       t.pen, t.req_ratio, t.salary_n_with, t.salary_n_without, t.median_with, t.median_without, t.prem,
       round(t.pen * (0.5 + 0.5 * t.req_ratio) * (1 + least(greatest(coalesce(t.prem, 0D), 0D), 0.5D)), 6)
FROM (
  SELECT gs.group_type, gs.group_key, z.job_category, z.city_tier, gs.skill_id, z.n_group, gs.job_cnt, gs.required_cnt,
         round(gs.job_cnt / z.n_group, 6) AS pen, round(gs.required_cnt / gs.job_cnt, 6) AS req_ratio,
         gs.salary_n_with, coalesce(w.salary_n_without, z.n_group_sal - gs.salary_n_with) AS salary_n_without,
         IF(gs.salary_n_with > 0, gs.median_with, CAST(NULL AS DOUBLE)) AS median_with, w.median_without,
         IF(w.median_without > 0, round(gs.median_with / w.median_without - 1, 6), CAST(NULL AS DOUBLE)) AS prem
  FROM tmp_group_skill gs
  JOIN tmp_group_size z ON z.group_type = gs.group_type AND z.group_key = gs.group_key
  LEFT JOIN tmp_group_without w ON w.group_type = gs.group_type AND w.group_key = gs.group_key AND w.skill_id = gs.skill_id
) t;
