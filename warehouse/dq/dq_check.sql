-- 节点 dq_check：质量断言写入 ads_data_quality；bin/dq_assert.sh 读取 severity='block' 且未通过的行，存在即让 Flow 失败。
-- 阈值全部来自 conf 的 HV_*（见 conf/jobinsight.env.example），这里不写死。分多条 INSERT，避免单条 SQL 算子过多。
CREATE TEMPORARY MACRO ji_dq_pass(v DOUBLE, t DOUBLE, op STRING)
  CASE WHEN v IS NULL THEN 0 WHEN op = '>=' THEN IF(v >= t, 1, 0) WHEN op = '<=' THEN IF(v <= t, 1, 0)
       WHEN op = '=' THEN IF(abs(v - t) < 1e-9, 1, 0) ELSE 0 END;

CREATE TEMPORARY TABLE tmp_dq STORED AS ORC AS
SELECT 'x' AS check_id, 'x' AS layer, 'x' AS table_name, 'x' AS metric, 0D AS value, 0D AS threshold, 'x' AS op, 'x' AS severity, 'x' AS note
FROM (SELECT 1 AS one) t WHERE 1 = 0;

-- 1) 入仓与去重
INSERT INTO TABLE tmp_dq
SELECT 'ods_rows', 'ODS', 'ods_job_raw', '当批行数', CAST(o.n AS DOUBLE), CAST(${hivevar:expect_ods_rows} AS DOUBLE), '=', 'block', '与源 SQLite 行数一致'
FROM (SELECT count(1) AS n FROM jobinsight_ods.ods_job_raw WHERE dt = '${hivevar:dt}') o
UNION ALL
SELECT 'dwd_dedup_ratio', 'DWD', 'dwd_job_detail', '去重后/入仓', round(d.n / o.n, 6), 0.9D, '>=', 'warn', '低于 0.9 说明重复抓取异常多'
FROM (SELECT count(1) AS n FROM jobinsight_ods.ods_job_raw WHERE dt = '${hivevar:dt}') o
CROSS JOIN (SELECT count(1) AS n FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}') d
UNION ALL
SELECT 'dwd_vs_prev', 'DWD', 'dwd_job_detail', '与上一批行数相对差', IF(p.n IS NULL, 0D, round(abs(c.n - p.n) / p.n, 6)), 0.01D, '<=', 'warn',
       IF(p.n IS NULL, '无上一批，记 0', concat('上一批 ', CAST(p.n AS STRING), ' 行'))
FROM (SELECT count(1) AS n FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}') c
CROSS JOIN (SELECT max(n) AS n FROM (SELECT dt, count(1) AS n FROM jobinsight_dwd.dwd_job_detail
                                    WHERE dt < '${hivevar:dt}' GROUP BY dt ORDER BY dt DESC LIMIT 1) x) p;

-- 2) DWD 字段质量（分析口径）
INSERT INTO TABLE tmp_dq
SELECT k.check_id, 'DWD', 'dwd_job_detail', k.metric, k.v, k.t, k.op, k.sev, k.note
FROM (
  SELECT sum(IF(g.category_code IS NOT NULL, 1, 0)) / count(1) AS cat_ok,
         avg(d.has_salary) AS sal_cov,
         sum(IF(d.province IS NOT NULL, 1, 0)) / sum(IF(d.city IS NOT NULL, 1, 0)) AS city_ok,
         sum(IF(d.industry_l1 = '未分类' AND d.industry_raw IS NOT NULL, 1, 0)) / sum(IF(d.industry_raw IS NOT NULL, 1, 0)) AS ind_unk,
         sum(IF(bs.bucket_code IS NULL OR be.bucket_code IS NULL OR bz.bucket_code IS NULL, 1, 0)) AS bad_bucket
  FROM (SELECT * FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}' AND is_overseas = 0) d
  LEFT JOIN (SELECT category_code FROM jobinsight_dim.dim_category WHERE dt = '${hivevar:dt}') g ON g.category_code = d.job_category
  LEFT JOIN (SELECT bucket_code FROM jobinsight_dim.dim_bucket WHERE dt = '${hivevar:dt}' AND bucket_type = 'salary') bs ON bs.bucket_code = d.salary_bucket
  LEFT JOIN (SELECT bucket_code FROM jobinsight_dim.dim_bucket WHERE dt = '${hivevar:dt}' AND bucket_type = 'exp') be ON be.bucket_code = d.exp_bucket
  LEFT JOIN (SELECT bucket_code FROM jobinsight_dim.dim_bucket WHERE dt = '${hivevar:dt}' AND bucket_type = 'size') bz ON bz.bucket_code = d.size_bucket
) a
LATERAL VIEW stack(5,
  'category_valid', '类别合法率', round(a.cat_ok, 6), 1D, '=', 'block', '11 个冻结枚举',
  'salary_coverage', '薪资覆盖率', round(a.sal_cov, 6), CAST(${hivevar:min_salary_cov} AS DOUBLE), '>=', 'block', '有效月薪（剔除异常值）占比',
  'city_resolved', '城市解析率', round(a.city_ok, 6), 0.95D, '>=', 'warn', '有城市的岗位中解析出省份的占比',
  'industry_unmapped', '行业未分类率', round(a.ind_unk, 6), 0.05D, '<=', 'warn', '有行业原值但未命中规则；补 dims/industry_rules.csv',
  'bucket_codes', '分档编码不在 dim_bucket 的行数', CAST(a.bad_bucket AS DOUBLE), 0D, '=', 'block', 'SQL 分档阈值须与 dim_bucket.csv 同步'
) k AS check_id, metric, v, t, op, sev, note;

-- 3) SQL 与旧 Python 口径一致率（迁移到 Hive 后口径不变的证据）
INSERT INTO TABLE tmp_dq
SELECT k.check_id, 'DWD', 'dwd_job_base', k.metric, k.v, k.t, '>=', k.sev, k.note
FROM (
  SELECT avg(IF((b.salary_min <=> e.py_salary_min) AND (b.salary_max <=> e.py_salary_max), 1, 0)) AS sal,
         avg(IF((b.experience_min <=> e.py_exp_min) AND (b.experience_max <=> e.py_exp_max), 1, 0)) AS exp,
         avg(IF(IF(b.education_level IN ('中专及以下', '未注明'), '', b.education_level) = coalesce(e.py_edu, ''), 1, 0)) AS edu,
         avg(IF(coalesce(b.city, '') = coalesce(e.py_city, ''), 1, 0)) AS city
  FROM (SELECT * FROM jobinsight_dwd.dwd_job_base WHERE dt = '${hivevar:dt}') b
  JOIN jobinsight_stg.stg_enrich_out e ON e.job_id = b.job_id
) a
LATERAL VIEW stack(4,
  'consistency_salary', '薪资解析与旧 Python 一致率', round(a.sal, 6), 0.98D, 'block', '不一致样例：bin/dq_diff.sh salary',
  'consistency_exp', '经验解析与旧 Python 一致率', round(a.exp, 6), 0.98D, 'block', '不一致样例：bin/dq_diff.sh exp',
  'consistency_edu', '学历解析与旧 Python 一致率', round(a.edu, 6), 0.98D, 'block', '中专及以下/未注明 对应旧值空串',
  'consistency_city', '城市与旧 Python 一致率', round(a.city, 6), 0.95D, 'warn', '已知差异：补齐的地级市旧代码保留原写法'
) k AS check_id, metric, v, t, sev, note;

-- 4) 技能抽取质量
INSERT INTO TABLE tmp_dq
SELECT k.check_id, 'DWD', 'dwd_job_skill', k.metric, k.v, k.t, '>=', k.sev, k.note
FROM (
  SELECT s.grounded, c.cov
  FROM (SELECT avg(grounded) AS grounded FROM jobinsight_dwd.dwd_job_skill WHERE dt = '${hivevar:dt}') s
  CROSS JOIN (SELECT sum(IF(p.skill_cnt > 0, 1, 0)) / count(1) AS cov
              FROM (SELECT job_id FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}' AND is_overseas = 0 AND has_text = 1) d
              JOIN (SELECT job_id, skill_cnt FROM jobinsight_dws.dws_job_skill_profile WHERE dt = '${hivevar:dt}') p ON p.job_id = d.job_id) c
) a
LATERAL VIEW stack(2,
  'grounded_ratio', '证据可在原文定位的技能占比', round(a.grounded, 6), 0.95D, 'block', 'grounded=0 的技能不进指标',
  'skill_coverage', '有文本岗位的技能覆盖率', round(a.cov, 6), CAST(${hivevar:min_skill_cov} AS DOUBLE), '${hivevar:skill_cov_severity}',
  '旧规则基线约 0.445；接入大模型后目标 0.90'
) k AS check_id, metric, v, t, sev, note;

-- 5) 汇总对账与指标合法性
INSERT INTO TABLE tmp_dq
SELECT k.check_id, k.layer, k.tbl, k.metric, k.v, k.t, k.op, 'block', k.note
FROM (
  SELECT j.n_dws, d.n_dwd, r.bad_pen, c.share_sum, bx.bad_box, g.bad_prem
  FROM (SELECT sum(job_cnt) AS n_dws FROM jobinsight_dws.dws_job_agg WHERE dt = '${hivevar:dt}') j
  CROSS JOIN (SELECT count(1) AS n_dwd FROM jobinsight_dwd.dwd_job_detail WHERE dt = '${hivevar:dt}' AND is_overseas = 0) d
  CROSS JOIN (SELECT count(1) AS bad_pen FROM jobinsight_ads.ads_skill_rank WHERE dt = '${hivevar:dt}' AND (pen < 0 OR pen > 1 OR req_ratio < 0 OR req_ratio > 1)) r
  CROSS JOIN (SELECT sum(share) AS share_sum FROM jobinsight_ads.ads_category_dist WHERE dt = '${hivevar:dt}') c
  CROSS JOIN (SELECT count(1) AS bad_box FROM jobinsight_ads.ads_salary_box WHERE dt = '${hivevar:dt}'
              AND NOT (p05 <= q1 AND q1 <= median AND median <= q3 AND q3 <= p95)) bx
  CROSS JOIN (SELECT count(1) AS bad_prem FROM jobinsight_dws.dws_group_skill_stat WHERE dt = '${hivevar:dt}' AND prem IS NOT NULL
              AND (salary_n_with < ${hivevar:min_prem_n} OR salary_n_without < ${hivevar:min_prem_n})) g
) a
LATERAL VIEW stack(5,
  'dws_reconcile', 'DWS', 'dws_job_agg', 'DWS 岗位数 - DWD 岗位数', CAST(a.n_dws - a.n_dwd AS DOUBLE), 0D, '=', '汇总与明细对账',
  'pen_range', 'ADS', 'ads_skill_rank', '渗透率/必备占比越界行数', CAST(a.bad_pen AS DOUBLE), 0D, '=', '取值须在 [0,1]',
  'category_share_sum', 'ADS', 'ads_category_dist', '类别占比之和与 1 的差', round(abs(a.share_sum - 1), 6), 0.001D, '<=', '',
  'box_monotonic', 'ADS', 'ads_salary_box', '分位数不单调的分组数', CAST(a.bad_box AS DOUBLE), 0D, '=', 'P5<=Q1<=中位数<=Q3<=P95',
  'prem_min_sample', 'DWS', 'dws_group_skill_stat', '样本不足却给出溢价的行数', CAST(a.bad_prem AS DOUBLE), 0D, '=', '两侧薪资样本都须 >= min_prem_n'
) k AS check_id, layer, tbl, metric, v, t, op, note;

-- 6) 时间窗与 ADS 非空
INSERT INTO TABLE tmp_dq
SELECT 'window_min_n', 'DIM', 'dim_window', '最小窗口岗位数', CAST(min(n_jobs) AS DOUBLE), CAST(${hivevar:min_window_n} AS DOUBLE), '>=', 'warn',
       concat_ws(' | ', collect_set(concat(window_id, ':', window_label, ':', CAST(n_jobs AS STRING))))
FROM jobinsight_dim.dim_window WHERE dt = '${hivevar:dt}' AND window_id <> 'WX';

INSERT INTO TABLE tmp_dq
SELECT concat('rows_', t.tbl), 'ADS', t.tbl, '当批行数', CAST(t.n AS DOUBLE), 1D, '>=', t.sev, ''
FROM (
  SELECT 'ads_overview_kpi' AS tbl, count(1) AS n, 'block' AS sev FROM jobinsight_ads.ads_overview_kpi WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_category_dist', count(1), 'block' FROM jobinsight_ads.ads_category_dist WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_salary_box', count(1), 'block' FROM jobinsight_ads.ads_salary_box WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_salary_cross', count(1), 'block' FROM jobinsight_ads.ads_salary_cross WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_skill_rank', count(1), 'block' FROM jobinsight_ads.ads_skill_rank WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_skill_cooccur', count(1), 'block' FROM jobinsight_ads.ads_skill_cooccur WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_skill_community', count(1), 'warn' FROM jobinsight_ads.ads_skill_community WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_city_opportunity', count(1), 'block' FROM jobinsight_ads.ads_city_opportunity WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_industry_dist', count(1), 'block' FROM jobinsight_ads.ads_industry_dist WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_emerging_trend', count(1), 'block' FROM jobinsight_ads.ads_emerging_trend WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_emerging_cross', count(1), 'block' FROM jobinsight_ads.ads_emerging_cross WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_skill_market_profile', count(1), 'block' FROM jobinsight_ads.ads_skill_market_profile WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_category_skill_profile', count(1), 'block' FROM jobinsight_ads.ads_category_skill_profile WHERE dt = '${hivevar:dt}'
  UNION ALL SELECT 'ads_job_skill_index', count(1), 'block' FROM jobinsight_ads.ads_job_skill_index WHERE dt = '${hivevar:dt}'
) t;

INSERT OVERWRITE TABLE jobinsight_ads.ads_data_quality PARTITION (dt = '${hivevar:dt}')
SELECT check_id, layer, table_name, metric, value, threshold, op, severity, ji_dq_pass(value, threshold, op), note FROM tmp_dq;
