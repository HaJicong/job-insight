-- 节点 ads_student：学生服务数据（S2 技能体检 / S3 学习路线 / S4 岗位匹配）。
-- 目标技能集 T_G：岗位群内按 weight 取前 40；群样本过小时后端回退到「类别 × ALL」（n_group 一并导出供判断）。
INSERT OVERWRITE TABLE jobinsight_ads.ads_category_skill_profile PARTITION (dt = '${hivevar:dt}')
SELECT job_category, region_scope, skill_id, skill_name, category_l1, n_group, pen, req_ratio, prem, weight, rn FROM (
  SELECT g.job_category, IF(g.group_type = 'category', 'ALL', g.city_tier) AS region_scope, g.skill_id, s.skill_name, s.category_l1,
         g.n_group, g.pen, g.req_ratio, g.prem, g.weight,
         CAST(row_number() OVER (PARTITION BY g.group_type, g.group_key ORDER BY g.weight DESC, g.job_cnt DESC, g.skill_id) AS INT) AS rn
  FROM (SELECT * FROM jobinsight_dws.dws_group_skill_stat WHERE dt = '${hivevar:dt}'
          AND group_type IN ('category', 'category_tier') AND n_group >= ${hivevar:min_profile_n}) g
  JOIN (SELECT * FROM jobinsight_dim.dim_skill WHERE dt = '${hivevar:dt}') s ON s.skill_id = g.skill_id
) x WHERE rn <= 40;

-- 岗位技能索引：后端启动时全量载入内存（Caffeine），按 G 分片计算 match / elig / unlock
INSERT OVERWRITE TABLE jobinsight_ads.ads_job_skill_index PARTITION (dt = '${hivevar:dt}')
SELECT d.job_id, d.job_title, d.company_name, d.job_category, d.city, d.province, d.city_tier, d.edu_rank, d.education_level,
       d.experience_min, d.is_fresh_friendly, d.salary_min, d.salary_max, IF(d.has_salary = 1, d.salary_avg, CAST(NULL AS BIGINT)),
       d.posted_date, concat_ws(',', p.skill_ids), concat_ws(',', p.required_ids), p.skill_cnt
FROM (SELECT * FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}' AND is_overseas = 0) d
JOIN (SELECT * FROM jobinsight_dws.dws_job_skill_profile WHERE dt = '${hivevar:dt}' AND skill_cnt > 0) p ON p.job_id = d.job_id;
