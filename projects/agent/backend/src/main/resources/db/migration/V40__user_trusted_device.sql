-- 登录设备信任风控：登记用户常用设备，新设备登录触发邮箱验证码挑战，通过后信任 30 天滚动续期
-- 硬删除设计（无 deleted 列）：撤销信任后同设备再登录会重新进入挑战流程
CREATE TABLE `user_trusted_device` (
  `id`            CHAR(26)     NOT NULL COMMENT '设备登记标识',
  `user_id`       CHAR(26)     NOT NULL COMMENT '用户标识',
  `device_id`     VARCHAR(64)  NOT NULL COMMENT '浏览器端稳定设备标识',
  `device_name`   VARCHAR(128) NOT NULL DEFAULT '' COMMENT '设备名称（UA 归纳，如 Chrome · Windows）',
  `last_ip`       VARCHAR(45)  NOT NULL DEFAULT '' COMMENT '最近登录 IP（IPv6 兼容）',
  `last_region`   VARCHAR(128) NOT NULL DEFAULT '' COMMENT '最近登录归属地（ip2region 城市级）',
  `trusted_at`    DATETIME(3)  NOT NULL COMMENT '首次信任时间',
  `last_login_at` DATETIME(3)  NOT NULL COMMENT '最近登录时间',
  `expires_at`    DATETIME(3)  NOT NULL COMMENT '信任到期时间（每次登录滚动续 30 天）',
  `created_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_device` (`user_id`, `device_id`),
  KEY `idx_user_device_last_login` (`user_id`, `last_login_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '用户信任设备';
