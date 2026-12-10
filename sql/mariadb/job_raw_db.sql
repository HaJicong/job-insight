-- master 本机 MariaDB 业务源库：SQLite 2 万混合库一次性导入到这里，再由 DataX mysqlreader → hdfswriter(ORC) 写入 ODS。
-- 只存岗位信息（RAW 25 字段），不含任何求职者个人信息。由 jiwh.tools.sqlite_to_mariadb 执行本文件建表。
-- 兼容 MariaDB 5.5 起的版本：imported_at 用 TIMESTAMP（5.5 的 DATETIME 不支持 CURRENT_TIMESTAMP 默认值），索引列不超过 191 字符。
CREATE DATABASE IF NOT EXISTS job_raw_db DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE job_raw_db;

CREATE TABLE IF NOT EXISTS job_raw (
  id                   BIGINT AUTO_INCREMENT PRIMARY KEY,
  source               VARCHAR(32)  NULL COMMENT '来源站点 zhilian / tencent',
  source_job_id        VARCHAR(191) NULL,
  job_url              TEXT         NULL,
  title                TEXT         NULL,
  company_name         TEXT         NULL,
  city                 TEXT         NULL,
  district             TEXT         NULL,
  location_text        TEXT         NULL,
  company_url          TEXT         NULL,
  company_size         TEXT         NULL,
  industry_name        TEXT         NULL,
  salary_text          TEXT         NULL,
  experience_text      TEXT         NULL,
  education_text       TEXT         NULL,
  responsibility_text  MEDIUMTEXT   NULL,
  requirement_text     MEDIUMTEXT   NULL,
  description_text     MEDIUMTEXT   NULL,
  posted_at_raw        TEXT         NULL,
  posted_at_date       VARCHAR(32)  NULL,
  tags                 TEXT         NULL,
  skill_tags           TEXT         NULL,
  welfare_tags         TEXT         NULL,
  is_active            VARCHAR(16)  NULL,
  crawled_at           VARCHAR(64)  NULL,
  content_hash         VARCHAR(128) NULL,
  ingest_batch         VARCHAR(80)  NOT NULL COMMENT '<sqlite 文件名>@<导入时间>',
  imported_at          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_source_job (source, source_job_id),
  KEY idx_content_hash (content_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='招聘岗位原始数据（RAW 25 字段，原样保存）';
