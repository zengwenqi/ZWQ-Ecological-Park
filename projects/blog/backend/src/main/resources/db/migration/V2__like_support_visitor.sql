-- 点赞支持匿名访客：登录用户写 user_id，未登录写 visitor_id
ALTER TABLE moment_like
    MODIFY COLUMN user_id BIGINT NULL COMMENT '登录用户 id，匿名点赞时为空',
    ADD COLUMN visitor_id VARCHAR(64) NULL COMMENT '匿名访客标识（localStorage 中的 UUID）' AFTER user_id,
    ADD UNIQUE KEY uk_like_target_visitor (target_type, target_id, visitor_id);
