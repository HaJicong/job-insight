-- v0.4 增量迁移：新增学生意向岗位备选池与投递状态表 student_job_bookmark。
-- 适用对象：已初始化过旧版 ji_app 库的存量 MariaDB 数据卷（新环境执行 sql/mariadb/ji_app.sql 已包含本表）。
-- 执行方式：由数据库 root 账号一次性执行（幂等，IF NOT EXISTS 可安全重复执行）：
--   mysql -u root -p < sql/mariadb/migrate_v04_bookmarks.sql
-- 说明：由于后端账号 ji_app 已拥有 ON ji_app.* 的 SELECT/INSERT/UPDATE/DELETE 权限，建表后无需额外授权。

USE ji_app;

CREATE TABLE IF NOT EXISTS student_job_bookmark (
  user_id     BIGINT       NOT NULL,
  job_id      VARCHAR(191) NOT NULL,
  status      VARCHAR(16)  NOT NULL DEFAULT 'saved' COMMENT 'saved / applied / interview / offer',
  note        VARCHAR(255) NULL,
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id, job_id),
  KEY idx_user_updated (user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='学生意向岗位备选池与投递状态';
