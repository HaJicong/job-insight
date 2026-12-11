-- 节点 ads_emerging：维度⑥ AI 工具与大模型新兴技能。只用渗透率 + Wilson 95% 区间；时间维度用自适应窗口（WX 稀疏月份不参与）。
-- 分母：窗口/分组内「技能非空」的岗位数；分子：命中该技能组（或该技能）的岗位数。

INSERT OVERWRITE TABLE jobinsight_ads.ads_emerging_trend PARTITION (dt = '${hivevar:dt}')
SELECT t.window_id, w.window_label, w.sort_no, t.emerging_group, t.skill_id, t.skill_name, t.n_jobs, t.hit_cnt,
       round(t.hit_cnt / t.n_jobs, 6), round(ji_wilson_lo(t.hit_cnt, t.n_jobs), 6), round(ji_wilson_hi(t.hit_cnt, t.n_jobs), 6)
FROM (
  -- 技能组整体
  SELECT p.window_id, e.emerging_group, '_ALL_' AS skill_id, '整体' AS skill_name, count(1) AS n_jobs, sum(e.hit) AS hit_cnt
  FROM (SELECT * FROM jobinsight_dws.dws_job_skill_profile WHERE dt = '${hivevar:dt}' AND skill_cnt > 0
          AND window_id IS NOT NULL AND window_id <> 'WX') p
  LATERAL VIEW stack(4, 'ai_tool', p.has_ai_tool, 'llm_app', p.has_llm_app, 'ai_core', p.has_ai_core,
                        'bigdata_base', p.has_bigdata_base) e AS emerging_group, hit
  GROUP BY p.window_id, e.emerging_group
  UNION ALL
  -- 组内单个技能
  SELECT a.window_id, s.emerging_group, a.skill_id, s.skill_name, n.n_jobs, sum(a.job_cnt)
  FROM (SELECT * FROM jobinsight_dws.dws_skill_agg WHERE dt = '${hivevar:dt}' AND window_id <> 'WX') a
  JOIN (SELECT * FROM jobinsight_dim.dim_skill WHERE dt = '${hivevar:dt}' AND emerging_group <> 'none') s ON s.skill_id = a.skill_id
  JOIN (SELECT window_id, count(1) AS n_jobs FROM jobinsight_dws.dws_job_skill_profile
        WHERE dt = '${hivevar:dt}' AND skill_cnt > 0 AND window_id IS NOT NULL AND window_id <> 'WX' GROUP BY window_id) n
    ON n.window_id = a.window_id
  GROUP BY a.window_id, s.emerging_group, a.skill_id, s.skill_name, n.n_jobs
) t
JOIN (SELECT DISTINCT window_id, window_label, sort_no FROM jobinsight_dim.dim_window WHERE dt = '${hivevar:dt}') w ON w.window_id = t.window_id;

-- 横截面（不受时间偏差影响，主结论放这里）：类别 / 城市档 / 薪资档 / 学历 × 技能组
INSERT OVERWRITE TABLE jobinsight_ads.ads_emerging_cross PARTITION (dt = '${hivevar:dt}')
SELECT x.dim_type, x.dim_value, coalesce(lb.label, x.dim_value), coalesce(lb.sort_no, 99), x.emerging_group, x.n, x.hit_cnt,
       round(x.hit_cnt / x.n, 6), round(ji_wilson_lo(x.hit_cnt, x.n), 6), round(ji_wilson_hi(x.hit_cnt, x.n), 6),
       IF(x.dim_type = 'salary_bucket', CAST(NULL AS DOUBLE), x.med_hit), IF(x.dim_type = 'salary_bucket', CAST(NULL AS DOUBLE), x.med_nohit)
FROM (
  SELECT d.dim_type, d.dim_value, e.emerging_group, count(1) AS n, sum(e.hit) AS hit_cnt,
         percentile(IF(e.hit = 1, p.salary_avg, NULL), 0.5) AS med_hit, percentile(IF(e.hit = 0, p.salary_avg, NULL), 0.5) AS med_nohit
  FROM (SELECT * FROM jobinsight_dws.dws_job_skill_profile WHERE dt = '${hivevar:dt}' AND skill_cnt > 0) p
  LATERAL VIEW stack(4, 'category', p.job_category, 'city_tier', p.city_tier, 'salary_bucket', p.salary_bucket,
                        'edu', p.education_level) d AS dim_type, dim_value
  LATERAL VIEW stack(4, 'ai_tool', p.has_ai_tool, 'llm_app', p.has_llm_app, 'ai_core', p.has_ai_core,
                        'bigdata_base', p.has_bigdata_base) e AS emerging_group, hit
  GROUP BY d.dim_type, d.dim_value, e.emerging_group
) x
LEFT JOIN (
  SELECT 'category' AS dim_type, category_code AS dim_value, category_cn AS label, sort_no FROM jobinsight_dim.dim_category WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'salary_bucket', bucket_code, bucket_label, sort_no FROM jobinsight_dim.dim_bucket WHERE dt = '${hivevar:dt}' AND bucket_type = 'salary'
  UNION ALL SELECT 'edu', education_level AS ev, education_level AS el, sort_no FROM jobinsight_dim.dim_education WHERE dt = '${hivevar:dt}'
) lb ON lb.dim_type = x.dim_type AND lb.dim_value = x.dim_value;
