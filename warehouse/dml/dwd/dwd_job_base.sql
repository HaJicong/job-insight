-- 节点 dwd_job_base：去重 + 标准化（薪资/经验/学历/城市/规模/日期）。
-- 解析规则逐条镜像旧 jobclean（salary.py / experience.py / education.py / city.py），
-- text_enrich 节点会把 Python 解析值一起输出，dq_check 自动计算两边一致率（目标 ≥ 98%）。

-- 1) 去重：同一岗位（来源 + 源站 ID；缺 ID 用内容哈希）只保留最近一次抓取
CREATE TEMPORARY TABLE tmp_job_dedup STORED AS ORC AS
SELECT * FROM (
  SELECT k.*,
         row_number() OVER (PARTITION BY job_id ORDER BY crawled_at DESC, posted_at_date DESC) AS rn,
         count(1) OVER (PARTITION BY job_id) AS dup_cnt
  FROM (
    SELECT r.*,
      CASE WHEN ji_blank(r.source) IS NOT NULL AND ji_blank(r.source_job_id) IS NOT NULL
             THEN concat(lower(ji_blank(r.source)), ':', ji_blank(r.source_job_id))
           WHEN ji_blank(r.content_hash) IS NOT NULL
             THEN concat(coalesce(lower(ji_blank(r.source)), 'unknown'), ':h:', substr(r.content_hash, 1, 16))
           ELSE concat(coalesce(lower(ji_blank(r.source)), 'unknown'), ':m:',
                       substr(md5(concat_ws('|', r.title, r.company_name, r.city, r.description_text)), 1, 16))
      END AS job_id
    FROM jobinsight_ods.ods_job_raw r
    WHERE r.dt = '${hivevar:dt}') k
) t WHERE rn = 1;

-- 2) 解析
INSERT OVERWRITE TABLE jobinsight_dwd.dwd_job_base PARTITION (dt = '${hivevar:dt}')
SELECT
  q.job_id, lower(ji_blank(q.source)), ji_blank(q.source_job_id), ji_blank(q.job_url), ji_blank(q.title),
  ji_blank(q.company_name), ji_blank(q.company_size),
  CASE WHEN q.size_lo IS NULL THEN 'zx'
       WHEN instr(q.company_size, '以下') > 0 OR q.size_lo < 20 THEN 'z1'
       WHEN q.size_lo < 100 THEN 'z2' WHEN q.size_lo < 500 THEN 'z3'
       WHEN q.size_lo < 1000 THEN 'z4' WHEN q.size_lo < 10000 THEN 'z5' ELSE 'z6' END,
  ji_blank(q.industry_name),
  ji_blank(q.city),
  CASE WHEN q.city_head IS NULL THEN CAST(NULL AS STRING)
       WHEN a1.alias_name IS NOT NULL THEN a1.city
       WHEN a2.alias_name IS NOT NULL THEN a2.city
       ELSE q.city_head END,
  coalesce(ji_blank(q.district), IF(a1.kind = 'noncity', CAST(NULL AS STRING), q.city_district)),
  coalesce(a1.province, a2.province),
  CASE WHEN q.city_head IS NULL THEN '未知' ELSE coalesce(a1.country, a2.country, '未知') END,
  coalesce(a1.is_china, a2.is_china, 0),
  IF(coalesce(a1.country, a2.country, '未知') IN ('中国', '未知'), 0, 1),
  ji_blank(q.salary_text),
  q.salary_min, q.salary_max,
  -- 均值与旧代码一致：两端都有取均值（Python round 为银行家舍入，这里逐位复现），否则取有值的一端
  CASE WHEN q.salary_min IS NOT NULL AND q.salary_max IS NOT NULL
         THEN CAST(floor((q.salary_min + q.salary_max) / 2) AS BIGINT)
              + IF(pmod(q.salary_min + q.salary_max, 2) = 1 AND pmod(CAST(floor((q.salary_min + q.salary_max) / 2) AS BIGINT), 2) = 1, 1, 0)
       ELSE coalesce(q.salary_min, q.salary_max) END,
  ji_blank(q.experience_text), q.exp_min, q.exp_max,
  ji_blank(q.education_text),
  CASE WHEN q.edu_old <> '' THEN q.edu_old
       WHEN q.edu_t IS NOT NULL AND q.edu_t RLIKE '高中|中专|中技|初中|职高|技校' THEN '中专及以下'
       ELSE '未注明' END,
  q.posted_date, substr(q.posted_date, 1, 7), substr(ji_blank(q.crawled_at), 1, 10), ji_blank(q.content_hash), q.dup_cnt
FROM (
  SELECT p.*,
    CASE WHEN p.n_num = 0 THEN CAST(NULL AS BIGINT)
         WHEN p.n_num = 1 AND instr(p.sal_s, '以下') > 0 THEN CAST(NULL AS BIGINT)
         ELSE ji_sal_val(p.num1, p.unit1, p.unit_fb) END AS salary_min,
    CASE WHEN p.n_num = 0 THEN CAST(NULL AS BIGINT)
         WHEN p.n_num = 1 THEN (CASE WHEN instr(p.sal_s, '以下') > 0 THEN ji_sal_val(p.num1, p.unit1, p.unit_fb)
                                     WHEN instr(p.sal_s, '以上') > 0 THEN CAST(NULL AS BIGINT)
                                     ELSE ji_sal_val(p.num1, p.unit1, p.unit_fb) END)
         ELSE ji_sal_val(p.numl, p.unitl, p.unit_fb) END AS salary_max,
    CASE WHEN p.exp_t IS NULL OR p.exp_t IN ('不限', '无要求', '经验不限') THEN CAST(NULL AS INT)
         WHEN p.exp_r_lo <> '' THEN ji_cnint(p.exp_r_lo)
         WHEN p.exp_b <> '' THEN 0
         WHEN p.exp_p <> '' THEN ji_cnint(p.exp_p) END AS exp_min,
    CASE WHEN p.exp_t IS NULL OR p.exp_t IN ('不限', '无要求', '经验不限') THEN CAST(NULL AS INT)
         WHEN p.exp_r_lo <> '' THEN ji_cnint(p.exp_r_hi)
         WHEN p.exp_b <> '' THEN ji_cnint(p.exp_b)
         WHEN p.exp_p <> '' THEN IF(instr(p.exp_t, '以上') > 0, CAST(NULL AS INT), ji_cnint(p.exp_p)) END AS exp_max,
    CASE WHEN p.edu_t IS NULL THEN ''
         WHEN instr(p.edu_t, '博士') > 0 THEN '博士'
         WHEN instr(p.edu_t, '硕士') > 0 OR instr(p.edu_t, '研究生') > 0 THEN '硕士'
         WHEN instr(p.edu_t, '本科') > 0 OR instr(p.edu_t, '学士') > 0 THEN '本科'
         WHEN instr(p.edu_t, '大专') > 0 OR instr(p.edu_t, '专科') > 0 OR instr(p.edu_t, '高职') > 0 THEN '大专'
         WHEN instr(p.edu_t, '不限') > 0 OR instr(p.edu_t, '无要求') > 0 THEN '不限'
         ELSE '' END AS edu_old,
    nullif(split(p.city_t, '[·\\-—\\s/,，、]+')[0], '') AS city_head,
    nullif(split(p.city_t, '[·\\-—\\s/,，、]+')[1], '') AS city_district,
    CAST(regexp_extract(coalesce(p.company_size, ''), '([0-9]+)', 1) AS INT) AS size_lo,
    CAST(coalesce(to_date(ji_blank(p.posted_at_date)), to_date(ji_blank(p.posted_at_raw))) AS STRING) AS posted_date
  FROM (
    SELECT s.*,
      IF(s.sal_s IS NULL, 0,
         length(regexp_replace(s.sal_s, '[0-9]+(?:\\.[0-9]+)?', '#')) - length(regexp_replace(s.sal_s, '[0-9]+(?:\\.[0-9]+)?', ''))) AS n_num,
      regexp_extract(s.sal_s, '([0-9]+(?:\\.[0-9]+)?)\\s*(万|千|[kK]|元)?', 1) AS num1,
      coalesce(regexp_extract(s.sal_s, '([0-9]+(?:\\.[0-9]+)?)\\s*(万|千|[kK]|元)?', 2), '') AS unit1,
      regexp_extract(s.sal_s, '^.*[^0-9.]([0-9]+(?:\\.[0-9]+)?)\\s*(万|千|[kK]|元)?[^0-9]*$', 1) AS numl,
      coalesce(regexp_extract(s.sal_s, '^.*[^0-9.]([0-9]+(?:\\.[0-9]+)?)\\s*(万|千|[kK]|元)?[^0-9]*$', 2), '') AS unitl,
      coalesce(regexp_extract(s.sal_s, '^.*[0-9]\\s*(万|千|[kK]|元)', 1), '') AS unit_fb,
      regexp_extract(s.exp_t, '^([一二两三四五六七八九十0-9]+)\\s*[-~到至]\\s*([一二两三四五六七八九十0-9]+)\\s*年', 1) AS exp_r_lo,
      regexp_extract(s.exp_t, '^([一二两三四五六七八九十0-9]+)\\s*[-~到至]\\s*([一二两三四五六七八九十0-9]+)\\s*年', 2) AS exp_r_hi,
      regexp_extract(s.exp_t, '^([一二两三四五六七八九十0-9]+)\\s*年以下', 1) AS exp_b,
      regexp_extract(s.exp_t, '^([一二两三四五六七八九十0-9]+)\\s*年(?:以上|及以上)?(?:工作经验|经验)?$', 1) AS exp_p
    FROM (
      SELECT d.*,
        -- 薪资预处理：NFKC → 去首尾空白 → 面议/无数字/日周时薪排除 → 去掉「·13薪」后缀
        CASE WHEN ji_blank(ji_nfkc(d.salary_text)) IS NULL
                  OR instr(ji_nfkc(d.salary_text), '面议') > 0
                  OR NOT (ji_nfkc(d.salary_text) RLIKE '[0-9]')
                  OR ji_nfkc(d.salary_text) RLIKE '/\\s*(天|日|周|时|小时|月|年|[hH])' THEN CAST(NULL AS STRING)
             ELSE ji_blank(regexp_replace(ji_blank(ji_nfkc(d.salary_text)), '[·•]?\\s*[0-9]+\\s*薪\\s*$', '')) END AS sal_s,
        ji_blank(d.experience_text) AS exp_t,
        ji_blank(d.education_text) AS edu_t,
        regexp_replace(coalesce(ji_blank(d.city), ''), '^[·\\-—\\s/,，、]+', '') AS city_t
      FROM tmp_job_dedup d) s
  ) p
) q
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_city_alias WHERE dt = '${hivevar:dt}') a1
  ON a1.alias_name = q.city_head
LEFT JOIN (SELECT * FROM jobinsight_dim.dim_city_alias WHERE dt = '${hivevar:dt}' AND kind = 'city') a2
  ON a2.alias_name = regexp_replace(q.city_head, '(市|地区|自治州|盟)$', '');

-- 3) 交换：待增强岗位（原始文本字段）→ Python text_enrich
INSERT OVERWRITE TABLE jobinsight_stg.stg_enrich_in
SELECT job_id, source, source_job_id, title, company_name, city, district, location_text, company_size, industry_name,
       salary_text, experience_text, education_text, responsibility_text, requirement_text, description_text,
       posted_at_raw, posted_at_date, tags, skill_tags, welfare_tags, crawled_at, content_hash
FROM tmp_job_dedup;

-- 4) 交换：按发布月份计数 → Python build_window（只计分析口径内岗位）
INSERT OVERWRITE TABLE jobinsight_stg.stg_month_count
SELECT posted_month, count(1) FROM jobinsight_dwd.dwd_job_base
WHERE dt = '${hivevar:dt}' AND is_overseas = 0 AND posted_month IS NOT NULL
GROUP BY posted_month;
