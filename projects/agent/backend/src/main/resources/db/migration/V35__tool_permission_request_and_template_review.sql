-- 工具权限申请审批 + MCP 模板第三方提交审核
-- 申请去重设计：active_key 在 pending 时为 user_id:server_id:tool_name，决策后置 NULL，
-- 唯一键保证同一用户对同一工具同时只有一条待处理申请（并发双击安全）。
CREATE TABLE IF NOT EXISTS `tool_permission_request` (
    `id`            VARCHAR(26)  NOT NULL COMMENT '申请标识',
    `user_id`       VARCHAR(26)  NOT NULL COMMENT '申请人',
    `server_id`     VARCHAR(26)  NOT NULL COMMENT '目标 MCP 服务',
    `tool_name`     VARCHAR(96)  NOT NULL COMMENT '工具全名 serverSlug.toolName',
    `reason`        VARCHAR(500) NOT NULL COMMENT '申请理由',
    `status`        VARCHAR(16)  NOT NULL DEFAULT 'pending' COMMENT 'pending/approved/rejected',
    `active_key`    VARCHAR(200) NULL COMMENT 'pending 时为 user:server:tool 拼接，决策后置空',
    `decided_by`    VARCHAR(26)  NULL COMMENT '审批人',
    `decided_at`    DATETIME(3)   NULL COMMENT '审批时间（UTC）',
    `reject_reason` VARCHAR(500) NULL COMMENT '驳回理由',
    `created_at`    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间（UTC）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_request_active` (`active_key`),
    KEY `idx_request_user` (`user_id`, `status`),
    KEY `idx_request_status` (`status`, `created_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '工具权限申请';

-- 模板审核状态：与 enabled（上下架）分离，审核通过不等于自动上架；
-- 存量与内置模板默认 approved，行为与改造前完全一致。
ALTER TABLE `mcp_template`
    ADD COLUMN `review_status`   VARCHAR(16)  NOT NULL DEFAULT 'approved' COMMENT '审核状态 pending/approved/rejected' AFTER `enabled`,
    ADD COLUMN `review_comment`  VARCHAR(500) NULL COMMENT '审核意见/驳回理由',
    ADD COLUMN `reviewed_by`     VARCHAR(26)  NULL COMMENT '审核人',
    ADD COLUMN `reviewed_at`     DATETIME(3)  NULL COMMENT '审核时间（UTC）',
    ADD KEY `idx_mcp_template_review` (`review_status`, `deleted`);

-- slug 唯一性加固：V27 仅普通索引，提交入口放开后依赖应用层查重不足以防并发；
-- 内置三条 slug 互不重复，存量数据若已被应用层查重约束则无脏数据。
ALTER TABLE `mcp_template`
    ADD UNIQUE KEY `uk_mcp_template_slug` (`slug`, `deleted`);
