-- 节点 ads_market：驾驶舱 KPI + 维度①类别 ②薪资 ④城市 ⑤行业。分析口径 is_overseas = 0；分位数一律 percentile 精确计算。

-- 有序 JSON 数组的拼法：每个元素前缀 3 位序号，sort_array 排序后再去掉前缀（collect_list 本身不保证顺序）
-- concat('[', regexp_replace(concat_ws(',', sort_array(collect_list(concat(lpad(rn, 3, '0'), '#', item)))), '(^|,)[0-9]{3}#', '$1'), ']')

CREATE TEMPORARY TABLE tmp_base STORED AS ORC AS
SELECT d.*, coalesce(p.skill_cnt, 0) AS skill_cnt
FROM (SELECT * FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}' AND is_overseas = 0) d
LEFT JOIN (SELECT job_id, skill_cnt FROM jobinsight_dws.dws_job_skill_profile WHERE dt = '${hivevar:dt}') p ON p.job_id = d.job_id;

-- 技能 × 岗位（有效技能），供城市/行业的 Top 技能
CREATE TEMPORARY TABLE tmp_job_skill STORED AS ORC AS
SELECT s.job_id, s.skill_id, s.skill_name, b.city, b.industry_l1
FROM (SELECT job_id, skill_id, skill_name FROM jobinsight_dwd.dwd_job_skill WHERE dt = '${hivevar:dt}' AND is_effective = 1) s
JOIN tmp_base b ON b.job_id = s.job_id;

-- ① 驾驶舱 KPI
INSERT OVERWRITE TABLE jobinsight_ads.ads_overview_kpi PARTITION (dt = '${hivevar:dt}')
SELECT kv.metric_key, kv.metric_value, kv.metric_text, kv.sort_no
FROM (
SELECT o.ods_rows, w.all_jobs, d.*, s.*
FROM (SELECT count(1) AS ods_rows FROM jobinsight_ods.ods_job_raw WHERE dt = '${hivevar:dt}') o
CROSS JOIN (SELECT count(1) AS all_jobs FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}') w
CROSS JOIN (
  SELECT count(1) AS jobs, count(DISTINCT IF(province IS NOT NULL, city, NULL)) AS cities,
         count(DISTINCT company_name) AS companies, avg(has_salary) AS sal_cov,
         percentile(IF(has_salary = 1, salary_avg, NULL), 0.5) AS sal_med,
         avg(is_fresh_friendly) AS fresh, avg(is_ai_related) AS ai, avg(is_llm_related) AS llm,
         sum(has_text) AS text_jobs, sum(IF(has_text = 1 AND skill_cnt > 0, 1, 0)) AS text_skill_jobs,
         avg(IF(skill_cnt > 0, skill_cnt, NULL)) AS avg_sk, min(posted_date) AS pmin, max(posted_date) AS pmax
  FROM tmp_base) d
CROSS JOIN (
  SELECT count(DISTINCT IF(is_effective = 1, skill_id, NULL)) AS skills, avg(grounded) AS grounded,
         count(DISTINCT IF(is_effective = 1 AND extract_method IN ('llm', 'both'), job_id, NULL)) AS llm_jobs
  FROM jobinsight_dwd.dwd_job_skill WHERE dt = '${hivevar:dt}') s
) a
LATERAL VIEW stack(16,
  'raw_rows',        CAST(a.ods_rows AS DOUBLE),               CAST(NULL AS STRING), 1,
  'job_cnt',         CAST(a.jobs AS DOUBLE),                   CAST(NULL AS STRING), 2,
  'dup_removed',     CAST(a.ods_rows - a.all_jobs AS DOUBLE),  '重复抓取去掉的行数', 3,
  'overseas_cnt',    CAST(a.all_jobs - a.jobs AS DOUBLE),      '境外岗位，不进分析口径', 16,
  'city_cnt',        CAST(a.cities AS DOUBLE),                 CAST(NULL AS STRING), 4,
  'company_cnt',     CAST(a.companies AS DOUBLE),              CAST(NULL AS STRING), 5,
  'skill_cnt',       CAST(a.skills AS DOUBLE),                 CAST(NULL AS STRING), 6,
  'skill_coverage',  round(a.text_skill_jobs / a.text_jobs, 6), '有文本岗位中抽出 >= 1 个有效技能的占比', 7,
  'salary_coverage', round(a.sal_cov, 6),                      CAST(NULL AS STRING), 8,
  'salary_median',   a.sal_med,                                '元/月', 9,
  'fresh_ratio',     round(a.fresh, 6),                        CAST(NULL AS STRING), 10,
  'ai_ratio',        round(a.ai, 6),                           CAST(NULL AS STRING), 11,
  'llm_ratio',       round(a.llm, 6),                          CAST(NULL AS STRING), 12,
  'avg_skills',      round(a.avg_sk, 3),                       '有技能岗位的平均技能数', 13,
  'grounded_ratio',  round(a.grounded, 6),                     CAST(NULL AS STRING), 14,
  'posted_range',    CAST(NULL AS DOUBLE),                     concat(a.pmin, ' ~ ', a.pmax), 15
) kv AS metric_key, metric_value, metric_text, sort_no;

-- ① 类别分布（附城市档与学历构成，前端画堆叠条与桑基）
INSERT OVERWRITE TABLE jobinsight_ads.ads_category_dist PARTITION (dt = '${hivevar:dt}')
SELECT b.job_category, max(g.category_cn), max(g.sort_no), count(1), round(count(1) / max(t.n), 6),
       sum(b.has_salary), percentile(IF(b.has_salary = 1, b.salary_avg, NULL), 0.5),
       round(avg(b.is_fresh_friendly), 6), round(avg(b.is_ai_related), 6), round(avg(b.is_llm_related), 6),
       max(tm.mix), max(em.mix)
FROM tmp_base b
CROSS JOIN (SELECT count(1) AS n FROM tmp_base) t
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_category WHERE dt = '${hivevar:dt}') g ON g.category_code = b.job_category
LEFT JOIN (
  SELECT job_category, concat('{', concat_ws(',', collect_list(concat(ji_jstr(city_tier), ':', CAST(n AS STRING)))), '}') AS mix
  FROM (SELECT job_category, city_tier, count(1) AS n FROM tmp_base GROUP BY job_category, city_tier) x GROUP BY job_category
) tm ON tm.job_category = b.job_category
LEFT JOIN (
  SELECT job_category, concat('{', concat_ws(',', collect_list(concat(ji_jstr(education_level), ':', CAST(n AS STRING)))), '}') AS mix
  FROM (SELECT job_category, education_level, count(1) AS n FROM tmp_base GROUP BY job_category, education_level) x GROUP BY job_category
) em ON em.job_category = b.job_category
GROUP BY b.job_category;

-- ② 薪资：长表（一行一岗位一分组），箱线图、散点共用
CREATE TEMPORARY TABLE tmp_sal STORED AS ORC AS
SELECT b.job_id, b.salary_avg, g.group_type, g.group_value
FROM (SELECT * FROM tmp_base WHERE has_salary = 1) b
LATERAL VIEW stack(8,
  'city', b.city, 'city_tier', b.city_tier, 'edu', b.education_level, 'exp', b.exp_bucket,
  'category', b.job_category, 'size', b.size_bucket, 'industry', b.industry_l1,
  'city_category', IF(b.city IS NULL, CAST(NULL AS STRING), concat(b.city, '|', b.job_category))) g AS group_type, group_value
WHERE g.group_value IS NOT NULL;

CREATE TEMPORARY TABLE tmp_label STORED AS ORC AS
SELECT 'edu' AS group_type, education_level AS group_value, education_level AS label, sort_no FROM jobinsight_dim.dim_education WHERE dt = '${hivevar:dt}'
UNION ALL SELECT bucket_type, bucket_code, bucket_label, sort_no FROM jobinsight_dim.dim_bucket WHERE dt = '${hivevar:dt}' AND bucket_type IN ('exp', 'size')
UNION ALL SELECT 'category', category_code, category_cn, sort_no FROM jobinsight_dim.dim_category WHERE dt = '${hivevar:dt}'
UNION ALL SELECT 'city_tier', t.v AS gv, t.v AS lbl, t.s FROM (SELECT 1 AS one) x LATERAL VIEW stack(4, '一线', 1, '新一线', 2, '其他', 3, '未知', 4) t AS v, s;

INSERT OVERWRITE TABLE jobinsight_ads.ads_salary_box PARTITION (dt = '${hivevar:dt}')
SELECT a.group_type, a.group_value,
       CASE WHEN a.group_type = 'city_category' THEN concat(split(a.group_value, '\\|')[0], '·', coalesce(c.category_cn, split(a.group_value, '\\|')[1]))
            ELSE coalesce(lb.label, a.group_value) END,
       row_number() OVER (PARTITION BY a.group_type ORDER BY coalesce(lb.sort_no, 999), a.n DESC, a.group_value),
       a.n, round(a.p[0], 1), round(a.p[1], 1), round(a.p[2], 1), round(a.p[3], 1), round(a.p[4], 1), round(a.mean, 1)
FROM (
  SELECT group_type, group_value, count(1) AS n, percentile(salary_avg, array(0.05, 0.25, 0.5, 0.75, 0.95)) AS p, avg(salary_avg) AS mean
  FROM tmp_sal GROUP BY group_type, group_value HAVING count(1) >= ${hivevar:min_group_n}
) a
LEFT JOIN tmp_label lb ON lb.group_type = a.group_type AND lb.group_value = a.group_value
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_category WHERE dt = '${hivevar:dt}') c
  ON a.group_type = 'city_category' AND c.category_code = split(a.group_value, '\\|')[1];

INSERT OVERWRITE TABLE jobinsight_ads.ads_salary_sample PARTITION (dt = '${hivevar:dt}')
SELECT group_type, group_value, job_id, salary_avg FROM (
  SELECT s.*, row_number() OVER (PARTITION BY s.group_type, s.group_value ORDER BY pmod(hash(s.job_id), 1000003), s.job_id) AS rn
  FROM tmp_sal s
  LEFT SEMI JOIN (SELECT group_type, group_value FROM jobinsight_ads.ads_salary_box WHERE dt = '${hivevar:dt}') k
    ON k.group_type = s.group_type AND k.group_value = s.group_value
) x WHERE rn <= 200;

INSERT OVERWRITE TABLE jobinsight_ads.ads_salary_cross PARTITION (dt = '${hivevar:dt}')
SELECT a.education_level, e.sort_no, a.exp_bucket, x.bucket_label, x.sort_no, a.n,
       IF(a.n >= 10, a.median, CAST(NULL AS DOUBLE)), IF(a.n < ${hivevar:min_prem_n}, 1, 0)
FROM (SELECT education_level, exp_bucket, count(1) AS n, percentile(salary_avg, 0.5) AS median
      FROM tmp_base WHERE has_salary = 1 GROUP BY education_level, exp_bucket) a
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_education WHERE dt = '${hivevar:dt}') e ON e.education_level = a.education_level
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_bucket WHERE dt = '${hivevar:dt}' AND bucket_type = 'exp') x ON x.bucket_code = a.exp_bucket;

-- ④ 城市机会：机会指数只在岗位数 >= min_city_n 的城市之间做 z 标准化与排名
INSERT OVERWRITE TABLE jobinsight_ads.ads_city_opportunity PARTITION (dt = '${hivevar:dt}')
SELECT city, province, region, city_tier, lng, lat, job_cnt, tech_cnt, salary_n, salary_median, fresh_ratio, ai_ratio, oi,
       IF(oi IS NULL, CAST(NULL AS INT), CAST(rank() OVER (ORDER BY coalesce(oi, -999D) DESC) AS INT)), top_skills
FROM (
  SELECT c.*, m.region, m.city_tier, m.lng, m.lat, ts.top_skills,
         IF(c.job_cnt >= ${hivevar:min_city_n},
            round(0.4 * IF(st.s1 > 0, (c.job_cnt - st.m1) / st.s1, 0D)
                + 0.3 * IF(st.s2 > 0, (coalesce(c.salary_median, st.m2) - st.m2) / st.s2, 0D)
                + 0.3 * IF(st.s3 > 0, (c.fresh_ratio - st.m3) / st.s3, 0D), 4),
            CAST(NULL AS DOUBLE)) AS oi
  FROM (
    SELECT city, max(province) AS province, count(1) AS job_cnt, sum(is_tech_related) AS tech_cnt, sum(has_salary) AS salary_n,
           percentile(IF(has_salary = 1, salary_avg, NULL), 0.5) AS salary_median,
           round(avg(is_fresh_friendly), 6) AS fresh_ratio, round(avg(is_ai_related), 6) AS ai_ratio
    FROM tmp_base WHERE province IS NOT NULL GROUP BY city) c
  CROSS JOIN (
    SELECT avg(job_cnt) AS m1, stddev_pop(job_cnt) AS s1, avg(salary_median) AS m2, stddev_pop(salary_median) AS s2,
           avg(fresh_ratio) AS m3, stddev_pop(fresh_ratio) AS s3
    FROM (SELECT city, count(1) AS job_cnt, percentile(IF(has_salary = 1, salary_avg, NULL), 0.5) AS salary_median,
                 avg(is_fresh_friendly) AS fresh_ratio
          FROM tmp_base WHERE province IS NOT NULL GROUP BY city) e
    WHERE job_cnt >= ${hivevar:min_city_n}) st
  LEFT JOIN (SELECT * FROM jobinsight_dim.dim_city WHERE dt = '${hivevar:dt}') m ON m.city = c.city
  LEFT JOIN (
    SELECT city, concat('[', regexp_replace(concat_ws(',', sort_array(collect_list(concat(lpad(CAST(rn AS STRING), 3, '0'), '#', item)))),
                                           '(^|,)[0-9]{3}#', '$1'), ']') AS top_skills
    FROM (
      SELECT city, rn, concat('{"id":', ji_jstr(skill_id), ',"name":', ji_jstr(skill_name), ',"pen":', CAST(round(cnt / n, 4) AS STRING), '}') AS item
      FROM (SELECT k.city, k.skill_id, k.skill_name, k.cnt, j.n,
                   row_number() OVER (PARTITION BY k.city ORDER BY k.cnt DESC, k.skill_id) AS rn
            FROM (SELECT city, skill_id, max(skill_name) AS skill_name, count(DISTINCT job_id) AS cnt FROM tmp_job_skill GROUP BY city, skill_id) k
            JOIN (SELECT city, count(1) AS n FROM tmp_base WHERE skill_cnt > 0 GROUP BY city) j ON j.city = k.city) r
      WHERE rn <= 5) y
    GROUP BY city) ts ON ts.city = c.city
) z;

-- ⑤ 行业分布
INSERT OVERWRITE TABLE jobinsight_ads.ads_industry_dist PARTITION (dt = '${hivevar:dt}')
SELECT b.industry_l1, count(1), round(count(1) / max(t.n), 6), sum(b.has_salary),
       percentile(IF(b.has_salary = 1, b.salary_avg, NULL), 0.5), round(avg(b.is_ai_related), 6), round(avg(b.is_fresh_friendly), 6),
       max(ts.top_skills), max(cm.mix)
FROM tmp_base b
CROSS JOIN (SELECT count(1) AS n FROM tmp_base) t
LEFT JOIN (
  SELECT industry_l1, concat('[', regexp_replace(concat_ws(',', sort_array(collect_list(concat(lpad(CAST(rn AS STRING), 3, '0'), '#', item)))),
                                                '(^|,)[0-9]{3}#', '$1'), ']') AS top_skills
  FROM (
    SELECT industry_l1, rn, concat('{"id":', ji_jstr(skill_id), ',"name":', ji_jstr(skill_name), ',"pen":', CAST(round(cnt / n, 4) AS STRING), '}') AS item
    FROM (SELECT k.industry_l1, k.skill_id, k.skill_name, k.cnt, j.n,
                 row_number() OVER (PARTITION BY k.industry_l1 ORDER BY k.cnt DESC, k.skill_id) AS rn
          FROM (SELECT industry_l1, skill_id, max(skill_name) AS skill_name, count(DISTINCT job_id) AS cnt FROM tmp_job_skill GROUP BY industry_l1, skill_id) k
          JOIN (SELECT industry_l1, count(1) AS n FROM tmp_base WHERE skill_cnt > 0 GROUP BY industry_l1) j ON j.industry_l1 = k.industry_l1) r
    WHERE rn <= 5) y
  GROUP BY industry_l1) ts ON ts.industry_l1 = b.industry_l1
LEFT JOIN (
  SELECT industry_l1, concat('{', concat_ws(',', collect_list(concat(ji_jstr(job_category), ':', CAST(n AS STRING)))), '}') AS mix
  FROM (SELECT industry_l1, job_category, count(1) AS n FROM tmp_base GROUP BY industry_l1, job_category) x GROUP BY industry_l1
) cm ON cm.industry_l1 = b.industry_l1
GROUP BY b.industry_l1;
