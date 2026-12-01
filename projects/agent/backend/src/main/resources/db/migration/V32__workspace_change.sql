-- 智能体文件变更审阅：写/删立即执行，前端看板按文件展示净变更，可保留或按基线快照还原
CREATE TABLE IF NOT EXISTS `workspace_change` (
    `id`              VARCHAR(26)   NOT NULL COMMENT '变更标识',
    `user_id`         VARCHAR(26)   NOT NULL COMMENT '所属用户',
    `conversation_id` VARCHAR(26)   NOT NULL COMMENT '来源会话',
    `folder_id`       VARCHAR(26)   NOT NULL COMMENT '会话绑定的工作空间根目录',
    `node_id`         VARCHAR(26)   NULL COMMENT '最近一次操作后的节点标识',
    `target_path`     VARCHAR(800)  NOT NULL COMMENT '相对根目录的目标路径',
    `op`              VARCHAR(16)   NOT NULL COMMENT 'create / modify / delete',
    `base_content`    MEDIUMTEXT    NULL COMMENT '首次变更前内容，新建文件为空',
    `current_content` MEDIUMTEXT    NULL COMMENT '当前内容，删除后为空',
    `base_hash`       CHAR(64)      NULL COMMENT '基线内容 SHA-256',
    `current_hash`    CHAR(64)      NULL COMMENT '当前内容 SHA-256',
    `additions`       INT           NOT NULL DEFAULT 0 COMMENT '新增行数',
    `deletions`       INT           NOT NULL DEFAULT 0 COMMENT '删除行数',
    `revertible`      TINYINT(1)    NOT NULL DEFAULT 1 COMMENT '是否可自动还原',
    `status`          VARCHAR(16)   NOT NULL DEFAULT 'pending' COMMENT 'pending / approved / reverted',
    `active_key`      CHAR(64)      NULL COMMENT 'pending 时会话与路径的哈希，决策后置空',
    `created_at`      DATETIME(3)   NOT NULL COMMENT '创建时间（UTC）',
    `decided_at`      DATETIME(3)   NULL COMMENT '审阅时间（UTC）',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_workspace_change_active` (`active_key`),
    KEY `idx_workspace_change_conversation` (`conversation_id`, `status`),
    KEY `idx_workspace_change_node` (`node_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '工作空间文件变更审阅';

-- 旧的先审批后执行链路统一作废，前端不再渲染历史审批卡片
UPDATE `workspace_approval`
SET `status` = 'expired', `decided_at` = UTC_TIMESTAMP(3)
WHERE `status` = 'pending';
