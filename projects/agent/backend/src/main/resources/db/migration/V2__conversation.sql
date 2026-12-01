-- AgentHub V2：用户偏好扩展 + 会话/消息（对应 05 §4.1、§4.2）

ALTER TABLE `user`
  ADD COLUMN `theme`          VARCHAR(8) NOT NULL DEFAULT 'light' COMMENT '界面主题：light/dark' AFTER `default_mode`,
  ADD COLUMN `default_kb_ids` JSON       DEFAULT NULL COMMENT '默认知识库范围，最多 3 个' AFTER `theme`;

CREATE TABLE `conversation` (
  `id`               CHAR(26)     NOT NULL COMMENT '会话标识',
  `user_id`          CHAR(26)     NOT NULL COMMENT '归属用户',
  `title`            VARCHAR(200) NOT NULL DEFAULT '新对话' COMMENT '标题',
  `pinned`           TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '置顶',
  `summary`          MEDIUMTEXT   DEFAULT NULL COMMENT '滚动摘要',
  `summary_watermark` CHAR(26)    DEFAULT NULL COMMENT '已摘要的最后一条消息',
  `message_count`    INT          NOT NULL DEFAULT 0 COMMENT '消息数（含用户与助手）',
  `last_kb_ids`      JSON         DEFAULT NULL COMMENT '最近一次知识库范围',
  `default_mode`     VARCHAR(8)   NOT NULL DEFAULT 'auto' COMMENT 'auto/fast/deep',
  `last_message_at`  DATETIME(3)  DEFAULT NULL COMMENT '最近消息时间',
  `version`          INT          NOT NULL DEFAULT 0 COMMENT '乐观锁',
  `created_at`       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `deleted`          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '软删',
  `deleted_at`       DATETIME(3)  DEFAULT NULL COMMENT '删除时间',
  PRIMARY KEY (`id`),
  KEY `idx_conv_user_active` (`user_id`, `deleted`, `pinned`, `last_message_at`),
  KEY `idx_conv_user_updated` (`user_id`, `deleted`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会话';

CREATE TABLE `message` (
  `id`                 CHAR(26)     NOT NULL COMMENT '消息标识',
  `conversation_id`    CHAR(26)     NOT NULL COMMENT '会话标识',
  `user_id`            CHAR(26)     NOT NULL COMMENT '归属用户',
  `role`               VARCHAR(12)  NOT NULL COMMENT 'user/assistant',
  `content`            MEDIUMTEXT   NOT NULL COMMENT '当前展示内容（助手消息为当前版本冗余）',
  `status`             VARCHAR(16)  NOT NULL DEFAULT 'completed' COMMENT 'pending/streaming/completed/interrupted/failed',
  `current_version_id` CHAR(26)     DEFAULT NULL COMMENT '助手消息当前版本',
  `reply_to`           CHAR(26)     DEFAULT NULL COMMENT '助手消息对应的用户消息',
  `route`              VARCHAR(8)   DEFAULT NULL COMMENT 'fast/deep',
  `model`              VARCHAR(64)  DEFAULT NULL COMMENT '模型名',
  `error_code`         VARCHAR(16)  DEFAULT NULL COMMENT '失败错误码',
  `created_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `deleted`            TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '随会话删除',
  PRIMARY KEY (`id`),
  KEY `idx_message_conv_created` (`conversation_id`, `deleted`, `created_at`),
  KEY `idx_message_reply` (`reply_to`),
  KEY `idx_message_user_created` (`user_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息';

CREATE TABLE `message_version` (
  `id`             CHAR(26)     NOT NULL COMMENT '版本标识',
  `message_id`     CHAR(26)     NOT NULL COMMENT '消息标识',
  `version_no`     INT          NOT NULL COMMENT '版本号，从 1 递增',
  `content`        MEDIUMTEXT   NOT NULL COMMENT '回答内容',
  `route`          VARCHAR(8)   NOT NULL COMMENT 'fast/deep',
  `model`          VARCHAR(64)  NOT NULL COMMENT '模型名',
  `prompt_ref`     VARCHAR(120) NOT NULL DEFAULT '' COMMENT 'prompt_key@version#hash',
  `tokens_in`      INT          NOT NULL DEFAULT 0 COMMENT '输入 token',
  `tokens_out`     INT          NOT NULL DEFAULT 0 COMMENT '输出 token',
  `latency_ms`     INT          NOT NULL DEFAULT 0 COMMENT '总耗时',
  `first_token_ms` INT          NOT NULL DEFAULT 0 COMMENT '首 token 耗时',
  `finish_reason`  VARCHAR(16)  NOT NULL DEFAULT 'stop' COMMENT 'stop/tool_limit/step_limit/timeout/cancelled/error',
  `error_code`     VARCHAR(16)  DEFAULT NULL COMMENT '失败错误码',
  `feedback`       TINYINT      NOT NULL DEFAULT 0 COMMENT '1 赞 -1 踩 0 无',
  `feedback_reason` VARCHAR(500) DEFAULT NULL COMMENT '反馈原因',
  `created_at`     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_version_msg_no` (`message_id`, `version_no`),
  KEY `idx_version_created` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息版本';

CREATE TABLE `citation` (
  `id`                 CHAR(26)     NOT NULL COMMENT '引用标识',
  `message_id`         CHAR(26)     NOT NULL COMMENT '消息标识（冗余，便于查询）',
  `message_version_id` CHAR(26)     NOT NULL COMMENT '消息版本标识',
  `idx`                INT          NOT NULL COMMENT '回答中的引用编号',
  `chunk_id`           CHAR(26)     NOT NULL COMMENT '命中的子块',
  `parent_id`          CHAR(26)     NOT NULL COMMENT '父块',
  `doc_id`             CHAR(26)     NOT NULL COMMENT '文档',
  `kb_id`              CHAR(26)     NOT NULL COMMENT '知识库',
  `title`              VARCHAR(255) NOT NULL COMMENT '文档标题',
  `page`               INT          DEFAULT NULL COMMENT '起始页码',
  `score`              DECIMAL(5,4) NOT NULL DEFAULT 0 COMMENT '重排分数',
  `snippet`            VARCHAR(500) NOT NULL DEFAULT '' COMMENT '命中片段',
  `created_at`         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_citation_version_idx` (`message_version_id`, `idx`),
  KEY `idx_citation_message` (`message_id`),
  KEY `idx_citation_doc` (`doc_id`),
  KEY `idx_citation_chunk` (`chunk_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='消息引用';
