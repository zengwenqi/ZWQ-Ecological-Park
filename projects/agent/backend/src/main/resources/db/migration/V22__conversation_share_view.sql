-- 会话分享访问明细（批次 N-1）：匿名访问每次落一条，用于独立访客与访问趋势统计
CREATE TABLE IF NOT EXISTS conversation_share_view (
    id VARCHAR(32) NOT NULL COMMENT 'ULID',
    share_id VARCHAR(32) NOT NULL COMMENT '分享 ID',
    token VARCHAR(64) NOT NULL COMMENT '分享令牌',
    visitor VARCHAR(64) NOT NULL COMMENT '访客指纹（IP + UA 摘要）',
    ip VARCHAR(64) NULL COMMENT '访客 IP',
    user_agent VARCHAR(300) NULL COMMENT 'User-Agent',
    referer VARCHAR(300) NULL COMMENT '来源页',
    viewed_at DATETIME(3) NOT NULL COMMENT '访问时间（UTC）',
    PRIMARY KEY (id),
    KEY idx_share_view_share (share_id, viewed_at),
    KEY idx_share_view_token (token, viewed_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '会话分享访问明细';
