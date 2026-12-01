-- 评论接入匿名访客：身份中心上线前的过渡形态
-- user_id 允许为空，新增 visitor_id 与展示用昵称/站点/来源信息

ALTER TABLE moment_comment
    MODIFY COLUMN user_id BIGINT NULL,
    ADD COLUMN visitor_id VARCHAR(64) NULL AFTER parent_id,
    ADD COLUMN nickname VARCHAR(32) NOT NULL DEFAULT '匿名访客' AFTER visitor_id,
    ADD COLUMN website VARCHAR(120) NULL AFTER nickname,
    ADD COLUMN ip VARCHAR(64) NULL AFTER website,
    ADD COLUMN ua VARCHAR(255) NULL AFTER ip,
    ADD KEY idx_comment_visitor (visitor_id, created_at);
