-- 忘记密码一次性重置令牌（批次 H-3）
CREATE TABLE IF NOT EXISTS password_reset_token (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    user_id VARCHAR(32) NOT NULL COMMENT '用户 ID',
    token_hash VARCHAR(64) NOT NULL COMMENT '重置令牌 SHA-256 十六进制',
    expires_at DATETIME(3) NOT NULL COMMENT '过期时间（UTC）',
    used_at DATETIME(3) NULL COMMENT '使用时间（UTC）',
    created_at DATETIME(3) NOT NULL COMMENT '创建时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_reset_token_hash (token_hash),
    KEY idx_reset_user (user_id),
    KEY idx_reset_expires (expires_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '密码重置令牌';
