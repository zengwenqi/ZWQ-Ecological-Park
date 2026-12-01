-- 身份中心前端所需：授权记录、接入方展示信息
-- 授权记录用于「确认授权」页与「我的应用」列表；不记录令牌，撤销只影响后续授权

CREATE TABLE IF NOT EXISTS `sso_grant` (
  `id`           BIGINT       NOT NULL AUTO_INCREMENT,
  `user_id`      VARCHAR(40)  NOT NULL,
  `client_id`    VARCHAR(64)  NOT NULL,
  `scopes`       VARCHAR(200) NOT NULL DEFAULT 'openid profile email',
  `created_at`   DATETIME     NOT NULL,
  `last_used_at` DATETIME     NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sso_grant_user_client` (`user_id`, `client_id`),
  KEY `idx_sso_grant_user` (`user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='用户对各接入方的授权记录';

ALTER TABLE `oidc_client`
  ADD COLUMN `homepage`    VARCHAR(255) NULL COMMENT '站点首页，用于授权页展示与跳转' AFTER `name`,
  ADD COLUMN `description` VARCHAR(255) NULL COMMENT '一句话介绍' AFTER `homepage`;
