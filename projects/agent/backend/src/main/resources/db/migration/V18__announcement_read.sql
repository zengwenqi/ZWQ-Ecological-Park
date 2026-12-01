-- 公告已读回执（批次 L-2）：同一用户对同一公告只保留一条已读记录
CREATE TABLE IF NOT EXISTS announcement_read (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    announcement_id VARCHAR(32) NOT NULL COMMENT '公告 ID',
    user_id VARCHAR(32) NOT NULL COMMENT '用户 ID',
    read_at DATETIME(3) NOT NULL COMMENT '阅读时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_announcement_read (announcement_id, user_id),
    KEY idx_announcement_read_user (user_id, read_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '公告已读回执';
