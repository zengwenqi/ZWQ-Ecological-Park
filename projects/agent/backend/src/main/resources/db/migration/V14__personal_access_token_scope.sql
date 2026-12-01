-- 个人访问令牌权限范围与调用审计（批次 K-1）
-- scopes 为逗号分隔的权限集合：read 仅允许安全方法，write 允许写操作
ALTER TABLE personal_access_token
    ADD COLUMN scopes VARCHAR(64) NOT NULL DEFAULT 'read,write' COMMENT '权限范围，逗号分隔：read,write' AFTER token_hash;

CREATE TABLE IF NOT EXISTS access_token_usage (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    token_id VARCHAR(32) NOT NULL COMMENT '令牌 ID',
    user_id VARCHAR(32) NOT NULL COMMENT '用户 ID',
    method VARCHAR(8) NOT NULL COMMENT 'HTTP 方法',
    path VARCHAR(200) NOT NULL COMMENT '请求路径（不含 query）',
    status INT NOT NULL COMMENT 'HTTP 状态码',
    created_at DATETIME(3) NOT NULL COMMENT '调用时间（UTC）',
    PRIMARY KEY (id),
    KEY idx_pat_usage_token (token_id, created_at),
    KEY idx_pat_usage_user (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '个人访问令牌调用记录';
