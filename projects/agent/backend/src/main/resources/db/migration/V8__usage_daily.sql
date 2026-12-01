-- 用量日汇总，DDL 见 05 §4.8
-- 使用 IF NOT EXISTS 以便迁移失败后重试时兼容已创建的表
CREATE TABLE IF NOT EXISTS `usage_daily` (
  `id`            CHAR(26)      NOT NULL COMMENT '汇总标识',
  `user_id`       CHAR(26)      NOT NULL COMMENT '用户',
  `stat_date`     DATE          NOT NULL COMMENT '统计日（东八区）',
  `route`         VARCHAR(8)    NOT NULL COMMENT 'fast/deep',
  `model`         VARCHAR(64)   NOT NULL COMMENT '模型名',
  `request_count` INT           NOT NULL DEFAULT 0 COMMENT '请求数',
  `success_count` INT           NOT NULL DEFAULT 0 COMMENT '成功数',
  `input_tokens`  BIGINT        NOT NULL DEFAULT 0 COMMENT '输入 token',
  `output_tokens` BIGINT        NOT NULL DEFAULT 0 COMMENT '输出 token',
  `cost_amount`   DECIMAL(12,6) NOT NULL DEFAULT 0 COMMENT '折算成本（元）',
  `created_at`    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`    DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_usage_user_date_route_model` (`user_id`, `stat_date`, `route`, `model`),
  KEY `idx_usage_date` (`stat_date`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='用量日汇总';
