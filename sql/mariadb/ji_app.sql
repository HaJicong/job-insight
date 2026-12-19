-- 云端业务库 ji_app（Spec-3 后端读写）。执行顺序：本文件 → 在 ji_app 库执行 review_pull_contract.sql → 本文件末尾的 ALTER 段
-- 也可直接重复执行本文件（全部 IF NOT EXISTS，可重入）。三张回流契约表由 review_pull_contract.sql 建，这里只加列与索引，不改契约列。
-- 隐私：jd_parse_record 只存文本哈希与抽取结果；llm_call_log 不存提示词与原文；简历文本（/api/career/extract-skills）不落库。
-- 授权（部署脚本执行，口令不进仓库）：
--   GRANT SELECT, INSERT, UPDATE, DELETE ON ji_app.* TO 'ji_app'@'<后端主机>';
--   GRANT SELECT ON ji_ads.* TO 'ji_app'@'<后端主机>';
CREATE DATABASE IF NOT EXISTS ji_app DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE ji_app;

CREATE TABLE IF NOT EXISTS sys_user (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  username       VARCHAR(32)  NOT NULL,
  password_hash  VARCHAR(100) NOT NULL COMMENT 'BCrypt',
  display_name   VARCHAR(64)  NOT NULL,
  role           VARCHAR(16)  NOT NULL DEFAULT 'student' COMMENT 'student / admin',
  login_enabled  TINYINT      NOT NULL DEFAULT 1 COMMENT '0 = 不能用口令登录（共享演示账号 demo 只能经 /api/auth/demo 进入）',
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  last_login_at  DATETIME     NULL,
  UNIQUE KEY uk_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户';

CREATE TABLE IF NOT EXISTS student_skill_profile (
  user_id     BIGINT      NOT NULL,
  skill_id    VARCHAR(32) NOT NULL,
  level       VARCHAR(16) NOT NULL COMMENT 'proficient / familiar',
  source      VARCHAR(16) NOT NULL DEFAULT 'manual' COMMENT 'manual / plan（路线勾选完成）/ demo',
  updated_at  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (user_id, skill_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生技能档案（只存确认后的技能标签）';

CREATE TABLE IF NOT EXISTS student_target (
  user_id          BIGINT      NOT NULL PRIMARY KEY,
  category         VARCHAR(64) NOT NULL COMMENT 'dim_category.category_code',
  region_scope     VARCHAR(16) NOT NULL DEFAULT 'ALL' COMMENT 'ALL / 一线 / 新一线 / 其他',
  education_level  VARCHAR(16) NOT NULL DEFAULT '本科',
  updated_at       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学生求职目标';

CREATE TABLE IF NOT EXISTS learning_plan (
  id               BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id          BIGINT      NOT NULL,
  category         VARCHAR(64) NOT NULL,
  region_scope     VARCHAR(16) NOT NULL,
  education_level  VARCHAR(16) NOT NULL,
  theta            DOUBLE      NOT NULL,
  weeks            INT         NOT NULL,
  hours_per_week   INT         NOT NULL,
  baseline         INT         NOT NULL COMMENT '生成时的可投岗位数',
  total            INT         NOT NULL COMMENT '群内岗位数',
  stages_json       TEXT          NOT NULL COMMENT '[{index, weekFrom, weekTo, hours, eligibleAfter, reason}]（技能条目在 learning_plan_item）',
  curve_json        TEXT          NOT NULL COMMENT '[{week, eligible}]',
  focus_skills_json VARCHAR(1000) NULL COMMENT '定向冲刺技能 ID JSON 数组',
  created_at        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_user (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习路线（每人只保留当前一条）';

CREATE TABLE IF NOT EXISTS learning_plan_item (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  plan_id      BIGINT       NOT NULL,
  stage_index  INT          NOT NULL,
  seq          INT          NOT NULL,
  skill_id     VARCHAR(32)  NOT NULL,
  skill_name   VARCHAR(191) NOT NULL,
  category_l1  VARCHAR(64)  NULL,
  learn_cost   INT          NOT NULL,
  hours        INT          NOT NULL,
  prereqs_json VARCHAR(1000) NULL COMMENT '前置技能名 JSON 数组',
  done         TINYINT      NOT NULL DEFAULT 0,
  done_at      DATETIME     NULL,
  KEY idx_plan (plan_id, stage_index, seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='学习路线条目';

CREATE TABLE IF NOT EXISTS jd_parse_record (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id         BIGINT      NOT NULL,
  text_hash       CHAR(64)    NOT NULL COMMENT 'sha256(promptVersion + model + 规范化文本)；不存原文',
  method          VARCHAR(8)  NOT NULL COMMENT 'llm / rule',
  model           VARCHAR(64) NULL,
  prompt_version  VARCHAR(64) NULL,
  category        VARCHAR(64) NULL,
  result_json     MEDIUMTEXT  NULL COMMENT '抽取结果（技能、证据片段与区间）；命中缓存的记录为空',
  cached          TINYINT     NOT NULL DEFAULT 0 COMMENT '1 = 命中缓存（不计配额）',
  elapsed_ms      INT         NULL,
  created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_user_time (user_id, created_at),
  KEY idx_hash (text_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='S1 JD 解析记录（兼缓存与配额计数）';

CREATE TABLE IF NOT EXISTS llm_call_log (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  scene           VARCHAR(32) NOT NULL COMMENT 'jd_parse / extract_skills / diagnose_summary / text2sql / answer_summary',
  model           VARCHAR(64) NULL,
  prompt_version  VARCHAR(64) NULL,
  user_id         BIGINT      NULL,
  ok              TINYINT     NOT NULL,
  error_code      VARCHAR(32) NULL COMMENT 'rate_limited / timeout / http_xxx / bad_json / error',
  latency_ms      INT         NULL,
  tokens_in       INT         NULL,
  tokens_out      INT         NULL,
  created_at      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_time (created_at),
  KEY idx_scene (scene, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='大模型调用日志（不存提示词与原文）';

CREATE TABLE IF NOT EXISTS agent_chat_session (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id     BIGINT       NOT NULL,
  title       VARCHAR(100) NOT NULL,
  created_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_user (user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='S5 问数会话';

CREATE TABLE IF NOT EXISTS agent_chat_message (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  session_id     BIGINT       NOT NULL,
  role           VARCHAR(16)  NOT NULL COMMENT 'user / assistant',
  content        TEXT         NOT NULL,
  sql_text       TEXT         NULL,
  chart_spec     VARCHAR(500) NULL COMMENT 'JSON {type, x, y}',
  columns_json   TEXT         NULL,
  rows_json      MEDIUMTEXT   NULL COMMENT '≤ 500 行',
  route_level    VARCHAR(8)   NULL COMMENT 'llm / intent / reject',
  reject_reason  VARCHAR(255) NULL,
  elapsed_ms     INT          NULL,
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_session (session_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='S5 问数消息';

CREATE TABLE IF NOT EXISTS llm_review_round (
  round_id        VARCHAR(64)  NOT NULL PRIMARY KEY,
  name            VARCHAR(100) NOT NULL,
  sample_size     INT          NOT NULL,
  sample_job_ids  MEDIUMTEXT   NOT NULL COMMENT '按 sha1(round_id:job_id) 排序抽中的 job_id JSON 数组',
  precision_est   DOUBLE       NULL COMMENT 'confirmed ÷ (confirmed + rejected + corrected)',
  recall_est      DOUBLE       NULL COMMENT '正确抽出 ÷ (正确抽出 + 补漏)',
  ci_low          DOUBLE       NULL COMMENT '精度 Wilson 95% 下限',
  ci_high         DOUBLE       NULL,
  actions         VARCHAR(500) NULL COMMENT '本轮之后采取的修正动作（别名、黑名单、提示词升版）',
  created_by      VARCHAR(64)  NOT NULL,
  created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='S7 抽样校验轮次';

-- ---------- 三张回流契约表（review_pull_contract.sql 建表）的扩展：只加列与索引 ----------
-- 若契约表尚未建立，先建一份与契约一致的表（可重入）；之后的 ADD COLUMN IF NOT EXISTS 需要 MariaDB ≥ 10.0。
CREATE TABLE IF NOT EXISTS llm_review_record (
  id                  BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '→ ods_review_record.review_id',
  round_id            VARCHAR(64)  NOT NULL COMMENT '抽样轮次',
  job_id              VARCHAR(191) NOT NULL COMMENT '数仓 job_id（source:source_job_id …）',
  skill_id            VARCHAR(32)  NULL COMMENT '被校验的技能；verdict=added 时为新增技能',
  verdict             VARCHAR(16)  NOT NULL COMMENT 'confirmed / rejected / corrected / added',
  corrected_skill_id  VARCHAR(32)  NULL COMMENT 'verdict=corrected 时的正确技能',
  level               VARCHAR(16)  NULL COMMENT 'required / preferred',
  evidence            TEXT         NULL COMMENT '原文证据片段（岗位文本，不含个人信息）',
  reviewer            VARCHAR(64)  NOT NULL COMMENT '管理员账号 ID',
  reviewed_at         DATETIME     NOT NULL,
  KEY idx_round (round_id), KEY idx_job (job_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='大模型抽取结果的人工校验记录';

CREATE TABLE IF NOT EXISTS skill_alias_pending (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY COMMENT '→ ods_gov_alias.change_id（越大越新）',
  norm_key     VARCHAR(191) NOT NULL COMMENT '与 jiwh.normkey.norm_key 同一规则计算',
  skill_id     VARCHAR(32)  NULL COMMENT 'action=block 时为空',
  action       VARCHAR(16)  NOT NULL COMMENT 'alias / block',
  reason       VARCHAR(500) NULL,
  status       VARCHAR(16)  NOT NULL DEFAULT 'pending' COMMENT 'pending / approved / rejected',
  approved_by  VARCHAR(64)  NULL,
  approved_at  DATETIME     NULL,
  KEY idx_status (status), KEY idx_norm_key (norm_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='别名与黑名单变更申请';

CREATE TABLE IF NOT EXISTS skill_candidate_online (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  skill_id        VARCHAR(32)  NULL COMMENT '审批通过时分配（SK 编号），未通过为空',
  skill_name      VARCHAR(191) NOT NULL,
  skill_type      VARCHAR(32)  NULL,
  category_l1     VARCHAR(64)  NULL,
  category_l2     VARCHAR(64)  NULL,
  emerging_group  VARCHAR(32)  NULL COMMENT 'none / ai_tool / llm_app / ai_core / bigdata_base',
  learn_cost      INT          NULL,
  status          VARCHAR(16)  NOT NULL DEFAULT 'pending' COMMENT 'pending / approved / rejected',
  approved_by     VARCHAR(64)  NULL,
  approved_at     DATETIME     NULL,
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='新技能候选（S7 审批）';

-- 校验记录：补录（added）的技能不在字典里时记原写法；同轮同岗位重交时先删后插
ALTER TABLE llm_review_record
  ADD COLUMN IF NOT EXISTS skill_name VARCHAR(191) NULL COMMENT 'verdict=added 且字典里没有时的原写法',
  ADD INDEX IF NOT EXISTS idx_round_job (round_id, job_id);

-- 别名申请：记录申请时间
ALTER TABLE skill_alias_pending
  ADD COLUMN IF NOT EXISTS created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP;

-- 新技能候选：
--   source=online 为 S1 线上解析遇到的字典外技能（同 norm_key 去重、累计 mention_cnt）；
--   source=batch  为批处理候选（ji_ads.skill_candidate）的审批决定记录（key = norm_key）。
--   status 在契约的 pending / approved / rejected 之外另用 merged（并入已有技能）与 blocked（拉黑）：
--   pull_review 只取 approved 行作新技能，merged / blocked 不会被当成新技能拉回。
ALTER TABLE skill_candidate_online
  ADD COLUMN IF NOT EXISTS norm_key VARCHAR(191) NULL,
  ADD COLUMN IF NOT EXISTS source VARCHAR(16) NOT NULL DEFAULT 'online' COMMENT 'online / batch',
  ADD COLUMN IF NOT EXISTS mention_cnt INT NOT NULL DEFAULT 1,
  ADD COLUMN IF NOT EXISTS sample_evidence VARCHAR(255) NULL COMMENT 'JD 原文中的证据片段（不含个人信息）',
  ADD COLUMN IF NOT EXISTS merged_skill_id VARCHAR(32) NULL COMMENT 'status=merged 时并入的技能',
  ADD COLUMN IF NOT EXISTS created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  ADD COLUMN IF NOT EXISTS updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  ADD INDEX IF NOT EXISTS idx_source_key (source, norm_key);

-- 学习路线：记录定向冲刺技能 ID 数组（v0.5 存量库可重入增量列）
ALTER TABLE learning_plan
  ADD COLUMN IF NOT EXISTS focus_skills_json VARCHAR(1000) NULL COMMENT '定向冲刺技能 ID JSON 数组' AFTER curve_json;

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
