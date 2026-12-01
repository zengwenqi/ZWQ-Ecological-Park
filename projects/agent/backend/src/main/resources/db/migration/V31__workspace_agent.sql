-- 会话绑定工作空间目录 + 智能体文件写操作审批
ALTER TABLE `conversation`
    ADD COLUMN `workspace_node_id` VARCHAR(26) NULL COMMENT '绑定的工作空间目录，空表示不绑定' AFTER `default_model_id`;

CREATE TABLE IF NOT EXISTS `workspace_approval` (
    `id`              VARCHAR(26)   NOT NULL COMMENT '审批标识',
    `user_id`         VARCHAR(26)   NOT NULL COMMENT '发起用户',
    `conversation_id` VARCHAR(26)   NULL COMMENT '来源会话',
    `folder_id`       VARCHAR(26)   NOT NULL COMMENT '绑定的工作空间根目录',
    `op`              VARCHAR(16)   NOT NULL COMMENT 'write / delete',
    `target_path`     VARCHAR(800)  NOT NULL COMMENT '相对根目录的目标路径',
    `content`         MEDIUMTEXT    NULL COMMENT '写入内容（write）',
    `status`          VARCHAR(16)   NOT NULL DEFAULT 'pending' COMMENT 'pending/approved/rejected/expired/failed',
    `result`          VARCHAR(500)  NULL COMMENT '执行结果摘要',
    `error_message`   VARCHAR(500)  NULL COMMENT '失败原因',
    `created_at`      DATETIME(3)   NOT NULL COMMENT '创建时间（UTC）',
    `decided_at`      DATETIME(3)   NULL COMMENT '审批时间（UTC）',
    `expires_at`      DATETIME(3)   NOT NULL COMMENT '过期时间（UTC）',
    PRIMARY KEY (`id`),
    KEY `idx_workspace_approval_user` (`user_id`, `status`),
    KEY `idx_workspace_approval_conversation` (`conversation_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '工作空间写操作审批';
