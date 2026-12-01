-- 站内通知中心（批次 I-1）
CREATE TABLE IF NOT EXISTS notification (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    user_id VARCHAR(32) NOT NULL COMMENT '接收用户 ID',
    type VARCHAR(32) NOT NULL COMMENT 'quota|security|eval|workflow|system',
    level VARCHAR(16) NOT NULL DEFAULT 'info' COMMENT 'info|success|warning|error',
    title VARCHAR(120) NOT NULL COMMENT '通知标题',
    content VARCHAR(500) NOT NULL COMMENT '通知正文',
    link VARCHAR(200) NULL COMMENT '前端跳转路径',
    read_flag TINYINT NOT NULL DEFAULT 0 COMMENT '0 未读，1 已读',
    read_at DATETIME(3) NULL COMMENT '读取时间（UTC）',
    created_at DATETIME(3) NOT NULL COMMENT '创建时间（UTC）',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (id),
    KEY idx_notification_user (user_id, read_flag, created_at),
    KEY idx_notification_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '站内通知';
