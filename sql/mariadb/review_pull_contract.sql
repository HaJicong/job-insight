-- 云端业务库（后端所用库，非 ji_ads）中三张表的「回流契约」：jiwh.tools.pull_review 只读下列列。
-- Spec-3 可加列、加索引，不得改这些列名与含义；status 取值至少包含 'approved'。
-- 拉取口径：llm_review_record 全量；另外两张表只取 status = 'approved' 的行。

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
