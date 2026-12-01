-- 会话公开分享（批次 M-1）：匿名只读链接，token 全局唯一
CREATE TABLE IF NOT EXISTS conversation_share (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    conversation_id VARCHAR(32) NOT NULL COMMENT '会话 ID',
    owner_id VARCHAR(32) NOT NULL COMMENT '创建者用户 ID',
    token VARCHAR(64) NOT NULL COMMENT '公开访问令牌',
    title VARCHAR(200) NULL COMMENT '分享标题快照',
    expires_at DATETIME(3) NULL COMMENT '过期时间（UTC），NULL 表示永久',
    revoked TINYINT NOT NULL DEFAULT 0 COMMENT '1 表示已撤销',
    view_count INT NOT NULL DEFAULT 0 COMMENT '匿名访问次数',
    created_at DATETIME(3) NOT NULL COMMENT '创建时间（UTC）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_conversation_share_token (token),
    KEY idx_conversation_share_owner (owner_id, created_at),
    KEY idx_conversation_share_conversation (conversation_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会话公开分享';
