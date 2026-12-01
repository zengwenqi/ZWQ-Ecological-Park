-- 动态与关注接入匿名访客，与评论、点赞、打卡、弹幕保持同一套 X-Visitor-Id 归属
-- 身份中心上线后写入 user_id / follower_id，两列并存不冲突

ALTER TABLE moment
    MODIFY COLUMN user_id BIGINT NULL COMMENT '登录用户 id，匿名发布时为空',
    ADD COLUMN visitor_id VARCHAR(64) NULL COMMENT '匿名访客标识（localStorage 中的 UUID）' AFTER user_id,
    ADD KEY idx_moment_visitor (visitor_id, created_at);

ALTER TABLE user_follow
    MODIFY COLUMN follower_id BIGINT NULL COMMENT '登录关注者 id，匿名关注时为空',
    ADD COLUMN follower_visitor VARCHAR(64) NULL COMMENT '匿名访客标识' AFTER follower_id,
    ADD UNIQUE KEY uk_follow_visitor_pair (follower_visitor, followee_id),
    ADD KEY idx_follow_follower_visitor (follower_visitor, created_at);
