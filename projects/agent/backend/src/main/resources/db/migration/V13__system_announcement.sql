-- 系统公告（批次 J-3）：管理员发布后全员可见并写入站内通知
CREATE TABLE IF NOT EXISTS system_announcement (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    title VARCHAR(120) NOT NULL COMMENT '公告标题',
    content VARCHAR(1000) NOT NULL COMMENT '公告正文',
    level VARCHAR(16) NOT NULL DEFAULT 'info' COMMENT 'info|success|warning|error',
    publisher_id VARCHAR(32) NOT NULL COMMENT '发布者用户 ID',
    publisher_name VARCHAR(64) NULL COMMENT '发布者昵称快照',
    expires_at DATETIME(3) NULL COMMENT '过期时间（UTC），NULL 表示长期有效',
    created_at DATETIME(3) NOT NULL COMMENT '发布时间（UTC）',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (id),
    KEY idx_announcement_created (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '系统公告';
