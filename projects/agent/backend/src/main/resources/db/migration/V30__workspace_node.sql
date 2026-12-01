-- 用户文件工作空间：每个用户独立的一份文件树，支持文件夹、上传文件与会话自动产出
CREATE TABLE IF NOT EXISTS `workspace_node` (
    `id`              VARCHAR(26)   NOT NULL COMMENT '节点标识',
    `user_id`         VARCHAR(26)   NOT NULL COMMENT '所属用户',
    `parent_id`       VARCHAR(26)   NULL COMMENT '父节点，空表示根目录',
    `name`            VARCHAR(255)  NOT NULL COMMENT '节点名称',
    `path`            VARCHAR(800)  NOT NULL COMMENT '完整路径，形如 /a/b.txt',
    `node_type`       VARCHAR(16)   NOT NULL COMMENT 'folder / file',
    `mime_type`       VARCHAR(128)  NULL COMMENT '文件 MIME 类型',
    `size_bytes`      BIGINT        NOT NULL DEFAULT 0 COMMENT '文件字节数',
    `object_key`      VARCHAR(512)  NULL COMMENT '对象存储键，文件夹为空',
    `source`          VARCHAR(32)   NOT NULL DEFAULT 'manual' COMMENT 'manual/upload/assistant',
    `conversation_id` VARCHAR(26)   NULL COMMENT '自动产出关联的会话',
    `content_hash`    VARCHAR(64)   NULL COMMENT '内容 SHA-256，用于自动产出去重',
    `created_at`      DATETIME(3)   NOT NULL COMMENT '创建时间（UTC）',
    `updated_at`      DATETIME(3)   NOT NULL COMMENT '更新时间（UTC）',
    PRIMARY KEY (`id`),
    KEY `idx_workspace_node_parent` (`user_id`, `parent_id`),
    KEY `idx_workspace_node_path` (`user_id`, `path`(255)),
    KEY `idx_workspace_node_conversation` (`user_id`, `conversation_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '用户文件工作空间节点';
