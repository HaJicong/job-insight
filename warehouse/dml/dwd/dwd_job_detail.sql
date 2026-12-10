-- 节点 dwd_job_detail：载入时间窗维度，再把 Hive 标准化结果、Python 文本增强结果、大模型类别与各维度联接成岗位宽表。
-- 岗位类别：有大模型结果（stg_llm_category，LLM_ENABLED=0 时为空）用大模型的，否则用 jobclean 规则类别。
INSERT OVERWRITE TABLE jobinsight_dim.dim_window PARTITION (dt = '${hivevar:dt}')
SELECT month, window_id, window_label, start_month, end_month, n_jobs, sort_no FROM jobinsight_stg.stg_window;

INSERT OVERWRITE TABLE jobinsight_dwd.dwd_job_detail PARTITION (dt = '${hivevar:dt}')
SELECT
  b.job_id, b.source, b.source_job_id, b.job_url,
  coalesce(ji_blank(e.job_title), b.title_raw), b.title_raw,
  coalesce(lc.job_category, e.job_category, 'other'), coalesce(g.category_cn, '其他'),
  b.company_name, b.company_size, b.size_bucket, b.industry_raw,
  -- 行业：规则映射；腾讯招聘缺行业字段，按来源站点归入互联网/IT（来源隐含，不是推测）
  CASE WHEN i.industry_l1 IS NOT NULL THEN i.industry_l1
       WHEN b.industry_raw IS NULL AND b.source = 'tencent' THEN '互联网/IT'
       ELSE '未分类' END,
  b.city, b.district, b.province, coalesce(c.region, '未知'), coalesce(c.city_tier, '未知'), b.is_domestic, b.is_overseas,
  b.salary_text, b.salary_min, b.salary_max, b.salary_avg,
  IF(b.salary_avg BETWEEN ${hivevar:min_salary} AND ${hivevar:max_salary}, 1, 0),
  -- 分档阈值与 dims/dim_bucket.csv 保持一致（dq_check 校验编码都存在于 dim_bucket）
  CASE WHEN b.salary_avg IS NULL OR NOT (b.salary_avg BETWEEN ${hivevar:min_salary} AND ${hivevar:max_salary}) THEN 'sx'
       WHEN b.salary_avg < 6000 THEN 's0' WHEN b.salary_avg < 10000 THEN 's1' WHEN b.salary_avg < 15000 THEN 's2'
       WHEN b.salary_avg < 20000 THEN 's3' WHEN b.salary_avg < 30000 THEN 's4' WHEN b.salary_avg < 50000 THEN 's5'
       ELSE 's6' END,
  b.experience_text, b.experience_min, b.experience_max,
  CASE WHEN b.experience_min IS NULL AND b.experience_max IS NULL THEN 'e0'
       WHEN coalesce(b.experience_min, 0) < 1 THEN 'e1'
       WHEN b.experience_min < 3 THEN 'e2' WHEN b.experience_min < 5 THEN 'e3'
       WHEN b.experience_min < 10 THEN 'e4' ELSE 'e5' END,
  b.education_text, b.education_level, coalesce(ed.edu_rank, 0),
  -- 大模型改了类别时，是否技术岗跟随新类别（dim_category.is_tech）；未改时保留 jobclean 的判断
  IF(lc.job_category IS NOT NULL AND lc.job_category <> coalesce(e.job_category, 'other'), coalesce(g.is_tech, 0), coalesce(e.is_tech_related, 0)),
  coalesce(e.is_ai_related, 0), coalesce(e.is_llm_related, 0),
  coalesce(e.is_fresh_friendly, 0), coalesce(e.in_scope, 0),
  b.posted_date, b.posted_month, w.window_id, b.crawl_date,
  e.responsibility_text, e.requirement_text, e.desc_cleaned, e.seg_method, coalesce(e.has_text, 0),
  b.content_hash, ji_llm_sampled(b.content_hash),
  IF(lc.job_category IS NOT NULL, 'llm', 'rule')
FROM (SELECT * FROM jobinsight_dwd.dwd_job_base WHERE dt = '${hivevar:dt}') b
LEFT JOIN jobinsight_stg.stg_enrich_out e ON e.job_id = b.job_id
LEFT JOIN (SELECT job_id, max(job_category) AS job_category FROM jobinsight_stg.stg_llm_category GROUP BY job_id) lc ON lc.job_id = b.job_id
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_category WHERE dt = '${hivevar:dt}') g ON g.category_code = coalesce(lc.job_category, e.job_category, 'other')
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_industry WHERE dt = '${hivevar:dt}') i ON i.industry_raw = b.industry_raw
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_city WHERE dt = '${hivevar:dt}') c ON c.city = b.city
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_education WHERE dt = '${hivevar:dt}') ed ON ed.education_level = b.education_level
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_window WHERE dt = '${hivevar:dt}') w ON w.month = b.posted_month;
