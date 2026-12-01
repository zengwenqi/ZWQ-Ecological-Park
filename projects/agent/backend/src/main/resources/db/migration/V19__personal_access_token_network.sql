-- 个人访问令牌网络约束（批次 L-3）：IP 白名单与每分钟请求上限
ALTER TABLE personal_access_token
    ADD COLUMN allowed_cidrs VARCHAR(500) NULL COMMENT 'IP 白名单，逗号分隔，支持单 IP 与 CIDR' AFTER scopes,
    ADD COLUMN rate_limit_per_min INT NOT NULL DEFAULT 60 COMMENT '每分钟请求上限，0 表示不限' AFTER allowed_cidrs;
