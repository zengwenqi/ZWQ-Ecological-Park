-- 工具中心、审计与长期记忆，DDL 见 05 §4.4/§4.5
-- 使用 IF NOT EXISTS 以便迁移失败后重试时兼容已创建的表
CREATE TABLE IF NOT EXISTS `mcp_server` (
  `id`            CHAR(26)     NOT NULL COMMENT '服务标识',
  `name`          VARCHAR(64)  NOT NULL COMMENT '展示名',
  `slug`          VARCHAR(32)  NOT NULL COMMENT '工具名前缀，小写',
  `transport`     VARCHAR(8)   NOT NULL COMMENT 'stdio/http',
  `command`       VARCHAR(255) DEFAULT NULL COMMENT 'stdio 启动命令',
  `args_json`     JSON         DEFAULT NULL COMMENT 'stdio 参数数组',
  `env_json`      JSON         DEFAULT NULL COMMENT '环境变量（加密存储）',
  `url`           VARCHAR(512) DEFAULT NULL COMMENT 'HTTP 地址',
  `headers_json`  JSON         DEFAULT NULL COMMENT 'HTTP 头（加密存储）',
  `enabled`       TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '启用',
  `health_status` VARCHAR(12)  NOT NULL DEFAULT 'unknown' COMMENT 'healthy/unhealthy/unknown',
  `last_check_at` DATETIME(3)  DEFAULT NULL COMMENT '最近探活',
  `timeout_ms`    INT          NOT NULL DEFAULT 10000 COMMENT '调用超时',
  `tools_json`    JSON         DEFAULT NULL COMMENT '工具清单缓存',
  `created_by`    CHAR(26)     NOT NULL COMMENT '创建者',
  `created_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `deleted`       TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '软删',
  PRIMARY KEY (`id`),
  KEY `idx_mcp_slug` (`slug`, `deleted`),
  KEY `idx_mcp_enabled` (`enabled`, `deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='MCP 服务';

CREATE TABLE IF NOT EXISTS `tool_permission` (
  `id`           CHAR(26)    NOT NULL COMMENT '授权标识',
  `subject_type` VARCHAR(8)  NOT NULL COMMENT 'role/user',
  `subject_id`   CHAR(26)    NOT NULL COMMENT '角色或用户标识',
  `server_id`    CHAR(26)    NOT NULL COMMENT 'MCP 服务',
  `tool_name`    VARCHAR(64) NOT NULL DEFAULT '*' COMMENT '工具名，* 表示全部',
  `allowed`      TINYINT(1)  NOT NULL DEFAULT 1 COMMENT '允许/拒绝',
  `created_by`   CHAR(26)    NOT NULL COMMENT '操作人',
  `created_at`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_perm_subject_tool` (`subject_type`, `subject_id`, `server_id`, `tool_name`),
  KEY `idx_perm_server` (`server_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工具授权';

CREATE TABLE IF NOT EXISTS `tool_call_log` (
  `id`              CHAR(26)      NOT NULL COMMENT '日志标识',
  `trace_id`        VARCHAR(32)   NOT NULL COMMENT '链路标识',
  `user_id`         CHAR(26)      NOT NULL COMMENT '调用人',
  `conversation_id` CHAR(26)      DEFAULT NULL COMMENT '会话',
  `message_id`      CHAR(26)      DEFAULT NULL COMMENT '助手消息',
  `server_id`       CHAR(26)      NOT NULL COMMENT 'MCP 服务',
  `tool_name`       VARCHAR(96)   NOT NULL COMMENT 'serverSlug.toolName',
  `call_id`         VARCHAR(64)   NOT NULL COMMENT '本次调用标识',
  `args_digest`     VARCHAR(1024) NOT NULL DEFAULT '' COMMENT '入参摘要，脱敏',
  `result_digest`   VARCHAR(1024) NOT NULL DEFAULT '' COMMENT '结果摘要，脱敏',
  `status`          VARCHAR(12)   NOT NULL COMMENT 'success/failed/timeout/cancelled',
  `duration_ms`     INT           NOT NULL DEFAULT 0 COMMENT '耗时',
  `error_code`      VARCHAR(16)   DEFAULT NULL COMMENT '错误码',
  `created_at`      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_tool_log_user_time` (`user_id`, `created_at`),
  KEY `idx_tool_log_tool_time` (`tool_name`, `created_at`),
  KEY `idx_tool_log_trace` (`trace_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工具调用日志';

CREATE TABLE IF NOT EXISTS `audit_log` (
  `id`            CHAR(26)     NOT NULL COMMENT '审计标识',
  `trace_id`      VARCHAR(32)  DEFAULT NULL COMMENT '链路标识',
  `user_id`       CHAR(26)     DEFAULT NULL COMMENT '操作人，系统操作为空',
  `action`        VARCHAR(64)  NOT NULL COMMENT '动作编码',
  `resource_type` VARCHAR(32)  NOT NULL DEFAULT '' COMMENT '资源类型',
  `resource_id`   VARCHAR(64)  NOT NULL DEFAULT '' COMMENT '资源标识',
  `detail_json`   JSON         DEFAULT NULL COMMENT '变更摘要，已脱敏',
  `ip`            VARCHAR(45)  NOT NULL DEFAULT '' COMMENT '来源 IP',
  `result`        VARCHAR(12)  NOT NULL DEFAULT 'success' COMMENT 'success/failed',
  `created_at`    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_audit_user_time` (`user_id`, `created_at`),
  KEY `idx_audit_action_time` (`action`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='审计日志';

CREATE TABLE IF NOT EXISTS `memory_item` (
  `id`                     CHAR(26)     NOT NULL COMMENT '记忆标识',
  `user_id`                CHAR(26)     NOT NULL COMMENT '归属用户',
  `type`                   VARCHAR(12)  NOT NULL COMMENT 'preference/fact/constraint',
  `mem_key`                VARCHAR(64)  NOT NULL COMMENT '归一化键，如 回答风格',
  `value`                  VARCHAR(256) NOT NULL COMMENT '记忆内容',
  `confidence`             DECIMAL(4,3) NOT NULL DEFAULT 0.8 COMMENT '抽取置信度',
  `source_conversation_id` CHAR(26)     DEFAULT NULL COMMENT '来源会话',
  `source_message_id`      CHAR(26)     DEFAULT NULL COMMENT '来源消息',
  `embedding_id`           CHAR(36)     DEFAULT NULL COMMENT 'Qdrant Point ID',
  `status`                 VARCHAR(12)  NOT NULL DEFAULT 'active' COMMENT 'active/archived/deleted',
  `last_hit_at`            DATETIME(3)  DEFAULT NULL COMMENT '最近注入时间',
  `expires_at`             DATETIME(3)  DEFAULT NULL COMMENT '过期时间',
  `created_at`             DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`             DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_memory_user_status` (`user_id`, `status`, `last_hit_at`),
  KEY `idx_memory_user_key` (`user_id`, `mem_key`),
  KEY `idx_memory_expires` (`status`, `expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='长期记忆';
