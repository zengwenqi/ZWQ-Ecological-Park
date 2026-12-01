-- 统一身份接入：博客账号改为「本地自增主键 + SSO sub 映射」，
-- 不再把身份中心的用户 ID 当作自己的主键。

ALTER TABLE blog_user
    ADD COLUMN sso_sub VARCHAR(64) NULL COMMENT 'OIDC sub' AFTER id,
    ADD UNIQUE KEY uk_blog_user_sso_sub (sso_sub);

-- 历史开发账号并入统一身份管理员，保留原有文章归属
UPDATE blog_user
SET username = 'admin', nickname = '管理员'
WHERE username = 'dev-admin'
  AND NOT EXISTS (SELECT 1 FROM (SELECT id FROM blog_user WHERE username = 'admin') t);

ALTER TABLE blog_user
    MODIFY COLUMN id BIGINT NOT NULL AUTO_INCREMENT;
