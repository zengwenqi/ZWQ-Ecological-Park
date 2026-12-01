-- 统一身份（SSO）绑定。
-- 身份认证交给身份中心，本地 user 仍保留 id 主键与角色/配额等业务属性；
-- sso_sub 只作为「外部身份 → 本地账号」的映射，避免业务外键跟随身份中心变化。
ALTER TABLE `user`
    ADD COLUMN `sso_sub` VARCHAR(128) DEFAULT NULL COMMENT '统一身份 sub' AFTER `password_hash`,
    ADD COLUMN `sso_issuer` VARCHAR(255) DEFAULT NULL COMMENT '统一身份签发方' AFTER `sso_sub`,
    MODIFY COLUMN `password_hash` VARCHAR(100) DEFAULT NULL COMMENT 'BCrypt 摘要；SSO 账号可为空',
    ADD UNIQUE KEY `uk_user_sso` (`sso_issuer`, `sso_sub`);
