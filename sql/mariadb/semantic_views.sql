-- Text2SQL 语义层：云端 ji_ads 库上的 4 个只读视图（S5 自然语言问数只允许查询这 4 个视图）。
-- 前提：已执行 ji_ads_mirror.sql 并完成至少一次回流。视图按表名引用底表，回流的 RENAME 原子切换后无须重建。
-- 口径与驾驶舱一致：只含境内岗位（is_overseas = 0）；技能只取有效记录（is_effective = 1：证据可定位且未被人工驳回）。
-- 列的中文含义写在 prompts/text2sql.v1.md（MariaDB 视图列不能带 COMMENT），两处改动须同步。
-- 执行账号需对 ji_ads 有 CREATE VIEW 权限（部署时用管理账号执行；回流账号 ji_loader 不需要）。
USE ji_ads;

-- 岗位级：一行一个岗位
CREATE OR REPLACE SQL SECURITY DEFINER VIEW v_q_job AS
SELECT d.job_id,
       d.job_title,
       d.job_category,
       d.category_cn,
       d.company_name,
       d.size_bucket,
       zb.bucket_label                                AS size_label,
       d.industry_l1,
       d.city,
       d.province,
       d.region,
       d.city_tier,
       d.education_level,
       d.edu_rank,
       d.exp_bucket,
       eb.bucket_label                                AS exp_label,
       IF(d.has_salary = 1, d.salary_min, NULL)       AS salary_min,
       IF(d.has_salary = 1, d.salary_max, NULL)       AS salary_max,
       IF(d.has_salary = 1, d.salary_avg, NULL)       AS salary_avg,
       d.salary_bucket,
       sb.bucket_label                                AS salary_label,
       d.posted_month,
       d.is_fresh_friendly,
       d.is_tech_related,
       d.is_ai_related,
       d.is_llm_related,
       d.source
FROM srv_job_detail d
LEFT JOIN dim_bucket eb ON eb.bucket_type = 'exp'    AND eb.bucket_code = d.exp_bucket
LEFT JOIN dim_bucket sb ON sb.bucket_type = 'salary' AND sb.bucket_code = d.salary_bucket
LEFT JOIN dim_bucket zb ON zb.bucket_type = 'size'   AND zb.bucket_code = d.size_bucket
WHERE d.is_overseas = 0;

-- 岗位—技能：一行一个（岗位, 技能）；冗余了岗位的类别、城市与薪资，常见问题不必再联接 v_q_job
CREATE OR REPLACE SQL SECURITY DEFINER VIEW v_q_job_skill AS
SELECT s.job_id,
       s.skill_id,
       k.skill_name,
       k.skill_type,
       k.category_l1,
       k.category_l1_cn,
       k.emerging_group,
       s.level,
       d.job_category,
       d.category_cn,
       d.city,
       d.city_tier,
       IF(d.has_salary = 1, d.salary_avg, NULL)       AS salary_avg,
       d.is_fresh_friendly
FROM srv_job_skill s
JOIN dim_skill k      ON k.skill_id = s.skill_id
JOIN srv_job_detail d ON d.job_id = s.job_id AND d.is_overseas = 0
WHERE s.is_effective = 1;

-- 城市统计：一行一个城市（来自 ads_city_opportunity）
CREATE OR REPLACE SQL SECURITY DEFINER VIEW v_q_city_stats AS
SELECT city, province, region, city_tier, job_cnt, tech_cnt, salary_n, salary_median, fresh_ratio, ai_ratio,
       opportunity_index, rank_no
FROM ads_city_opportunity;

-- 技能统计：一行一个（统计范围, 技能），范围为全部岗位（ALL）或某个岗位类别（来自 ads_skill_rank）
CREATE OR REPLACE SQL SECURITY DEFINER VIEW v_q_skill_stats AS
SELECT r.scope_category,
       IF(r.scope_category = 'ALL', '全部', c.category_cn) AS scope_cn,
       r.skill_id,
       r.skill_name,
       r.category_l1,
       k.category_l1_cn,
       r.emerging_group,
       r.job_cnt,
       r.n_scope,
       r.pen,
       r.req_ratio,
       r.salary_median_with,
       r.prem,
       r.rank_no
FROM ads_skill_rank r
LEFT JOIN dim_skill k    ON k.skill_id = r.skill_id
LEFT JOIN dim_category c ON c.category_code = r.scope_category;

-- ---------- 只读账号 ji_reader（模板，不在本文件直接执行）----------
-- 由 Spec-3 部署脚本取出 JI_READER_TEMPLATE 块，用密钥文件中的口令与后端所在主机替换 __PASSWORD__ / __HOST__ 后执行；
-- 口令不进仓库。只授予 4 个视图的 SELECT：查不了底表、系统库，也不能写；视图以定义者权限读取底表。
-- 单条语句限时由后端执行时加 SET STATEMENT max_statement_time=3 FOR …，最多 5 个并发连接。
/*JI_READER_TEMPLATE
CREATE USER IF NOT EXISTS 'ji_reader'@'__HOST__' IDENTIFIED BY '__PASSWORD__' WITH MAX_USER_CONNECTIONS 5;
GRANT SELECT ON ji_ads.v_q_job        TO 'ji_reader'@'__HOST__';
GRANT SELECT ON ji_ads.v_q_job_skill  TO 'ji_reader'@'__HOST__';
GRANT SELECT ON ji_ads.v_q_city_stats TO 'ji_reader'@'__HOST__';
GRANT SELECT ON ji_ads.v_q_skill_stats TO 'ji_reader'@'__HOST__';
JI_READER_TEMPLATE*/
