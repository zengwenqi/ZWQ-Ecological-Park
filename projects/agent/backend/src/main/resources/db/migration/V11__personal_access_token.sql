-- 个人访问令牌（批次 J-1）
-- 明文只在创建时返回一次，库内仅保存 SHA-256 摘要与展示用前缀
CREATE TABLE IF NOT EXISTS personal_access_token (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    user_id VARCHAR(32) NOT NULL COMMENT '所属用户 ID',
    name VARCHAR(64) NOT NULL COMMENT '令牌名称',
    token_prefix VARCHAR(16) NOT NULL COMMENT '明文前缀，用于列表展示',
    token_hash VARCHAR(64) NOT NULL COMMENT 'SHA-256 摘要（十六进制）',
    expires_at DATETIME(3) NULL COMMENT '过期时间（UTC），NULL 表示永不过期',
    last_used_at DATETIME(3) NULL COMMENT '最近使用时间（UTC）',
    created_at DATETIME(3) NOT NULL COMMENT '创建时间（UTC）',
    deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (id),
    UNIQUE KEY uk_pat_hash (token_hash),
    KEY idx_pat_user (user_id, deleted, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '个人访问令牌';
