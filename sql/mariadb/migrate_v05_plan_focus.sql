-- v0.5 增量迁移：为 learning_plan 表新增定向冲刺技能列 focus_skills_json。
-- 适用对象：已初始化过旧版 ji_app 库的存量 MariaDB 数据卷（新环境执行 sql/mariadb/ji_app.sql 已包含本列）。
-- 执行方式：由数据库 root 账号一次性执行（幂等，ADD COLUMN IF NOT EXISTS 可安全重复执行，需 MariaDB ≥ 10.0）：
--   mysql -u root -p < sql/mariadb/migrate_v05_plan_focus.sql

USE ji_app;

ALTER TABLE learning_plan
  ADD COLUMN IF NOT EXISTS focus_skills_json VARCHAR(1000) NULL COMMENT '定向冲刺技能 ID JSON 数组' AFTER curve_json;
