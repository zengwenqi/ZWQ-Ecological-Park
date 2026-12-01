-- 统一身份服务初始结构：账号与接入方两张表，其余状态都在 Redis

CREATE TABLE IF NOT EXISTS `sso_user` (
  `id`            VARCHAR(40)  NOT NULL,
  `username`      VARCHAR(64)  NOT NULL COMMENT '登录名，统一小写',
  `email`         VARCHAR(160) NOT NULL,
  `password_hash` VARCHAR(100) NOT NULL COMMENT 'BCrypt',
  `nickname`      VARCHAR(64)      NULL,
  `avatar_url`    VARCHAR(512)     NULL,
  `role`          VARCHAR(16)  NOT NULL DEFAULT 'user',
  `status`        TINYINT      NOT NULL DEFAULT 1 COMMENT '1 正常 0 禁用',
  `last_login_at` DATETIME         NULL,
  `created_at`    DATETIME     NOT NULL,
  `updated_at`    DATETIME     NOT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sso_user_username` (`username`),
  UNIQUE KEY `uk_sso_user_email` (`email`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='统一身份账号';

CREATE TABLE IF NOT EXISTS `oidc_client` (
  `client_id`                VARCHAR(64)  NOT NULL,
  `client_secret_hash`       VARCHAR(64)      NULL COMMENT 'SHA-256(secret)；公开客户端为空',
  `name`                     VARCHAR(64)  NOT NULL,
  `redirect_uris`            TEXT         NOT NULL COMMENT '换行分隔',
  `post_logout_redirect_uris` TEXT        NOT NULL COMMENT '换行分隔',
  `scopes`                   VARCHAR(200) NOT NULL DEFAULT 'openid profile email',
  `enabled`                  TINYINT      NOT NULL DEFAULT 1,
  `created_at`               DATETIME     NOT NULL,
  PRIMARY KEY (`client_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT ='OIDC 接入方';
