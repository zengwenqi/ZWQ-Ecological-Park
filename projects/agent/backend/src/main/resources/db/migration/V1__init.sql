-- AgentHub 控制面初始化：账号与角色（对应 05 §4.1）

CREATE TABLE `role` (
  `id`          CHAR(26)     NOT NULL COMMENT '角色标识',
  `code`        VARCHAR(32)  NOT NULL COMMENT '角色编码：user/admin',
  `name`        VARCHAR(64)  NOT NULL COMMENT '展示名',
  `description` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '说明',
  `created_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_code` (`code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='角色';

INSERT INTO `role` (`id`, `code`, `name`, `description`) VALUES
  ('01J00000000000000000000001', 'user',  '普通用户', '可使用对话、知识库、工作流等个人能力'),
  ('01J00000000000000000000002', 'admin', '管理员',   '可管理公共知识库、工具、评测集与用户');

CREATE TABLE `user` (
  `id`                CHAR(26)     NOT NULL COMMENT '用户标识',
  `username`          VARCHAR(64)  NOT NULL COMMENT '登录名，小写',
  `email`             VARCHAR(128) DEFAULT NULL COMMENT '邮箱，小写',
  `password_hash`     VARCHAR(100) NOT NULL COMMENT 'BCrypt 摘要',
  `nickname`          VARCHAR(64)  NOT NULL COMMENT '昵称',
  `avatar_url`        VARCHAR(512) DEFAULT NULL COMMENT '头像地址',
  `role_id`           CHAR(26)     NOT NULL COMMENT '角色标识',
  `status`            TINYINT      NOT NULL DEFAULT 1 COMMENT '1 正常 2 禁用',
  `daily_token_quota` INT          NOT NULL DEFAULT 200000 COMMENT '每日 token 配额',
  `memory_enabled`    TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '长期记忆开关',
  `default_mode`      VARCHAR(8)   NOT NULL DEFAULT 'auto' COMMENT 'auto/fast/deep',
  `last_login_at`     DATETIME(3)  DEFAULT NULL COMMENT '最近登录时间',
  `created_at`        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`        DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `deleted`           TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '软删',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_username` (`username`),
  UNIQUE KEY `uk_user_email` (`email`),
  KEY `idx_user_role` (`role_id`),
  KEY `idx_user_status` (`status`, `deleted`),
  CONSTRAINT `fk_user_role` FOREIGN KEY (`role_id`) REFERENCES `role` (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用户';
