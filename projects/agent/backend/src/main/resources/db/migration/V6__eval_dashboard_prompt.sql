-- 评测、看板与 Prompt 版本，DDL 见 05 §4.6/§4.8
-- 使用 IF NOT EXISTS 以便迁移失败后重试时兼容已创建的表
CREATE TABLE IF NOT EXISTS `eval_dataset` (
  `id`          CHAR(26)     NOT NULL COMMENT '数据集标识',
  `name`        VARCHAR(100) NOT NULL COMMENT '名称',
  `description` VARCHAR(500) NOT NULL DEFAULT '' COMMENT '说明',
  `owner_id`    CHAR(26)     NOT NULL COMMENT '创建者',
  `visibility`  VARCHAR(8)   NOT NULL DEFAULT 'public' COMMENT 'public/private',
  `case_count`  INT          NOT NULL DEFAULT 0 COMMENT '用例数',
  `created_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `deleted`     TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '软删',
  PRIMARY KEY (`id`),
  KEY `idx_dataset_owner` (`owner_id`, `deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='评测数据集';

CREATE TABLE IF NOT EXISTS `eval_case` (
  `id`                      CHAR(26)      NOT NULL COMMENT '用例标识',
  `dataset_id`              CHAR(26)      NOT NULL COMMENT '数据集',
  `case_key`                VARCHAR(64)   NOT NULL COMMENT '业务键，数据集内唯一',
  `question`                VARCHAR(1000) NOT NULL COMMENT '问题',
  `kb_ids_json`             JSON          NOT NULL COMMENT '知识库范围',
  `ground_truth`            TEXT          NOT NULL COMMENT '标准答案',
  `relevant_chunk_ids_json` JSON          DEFAULT NULL COMMENT '相关切片',
  `tags_json`               JSON          DEFAULT NULL COMMENT '标签',
  `difficulty`              VARCHAR(8)    NOT NULL DEFAULT 'medium' COMMENT 'easy/medium/hard',
  `created_at`              DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`              DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_case_dataset_key` (`dataset_id`, `case_key`),
  KEY `idx_case_dataset` (`dataset_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='评测用例';

CREATE TABLE IF NOT EXISTS `eval_run` (
  `id`             CHAR(26)     NOT NULL COMMENT '运行标识',
  `dataset_id`     CHAR(26)     NOT NULL COMMENT '数据集',
  `name`           VARCHAR(100) NOT NULL DEFAULT '' COMMENT '运行名称',
  `status`         VARCHAR(12)  NOT NULL DEFAULT 'pending' COMMENT 'pending/running/completed/failed/cancelled',
  `config_json`    JSON         NOT NULL COMMENT '配置快照',
  `metrics_json`   JSON         DEFAULT NULL COMMENT '聚合指标',
  `total`          INT          NOT NULL DEFAULT 0 COMMENT '总用例',
  `succeeded`      INT          NOT NULL DEFAULT 0 COMMENT '成功数',
  `failed`         INT          NOT NULL DEFAULT 0 COMMENT '失败数',
  `progress`       TINYINT      NOT NULL DEFAULT 0 COMMENT '0-100',
  `error_message`  VARCHAR(500) DEFAULT NULL COMMENT '运行级错误',
  `created_by`     CHAR(26)     NOT NULL COMMENT '发起人',
  `started_at`     DATETIME(3)  DEFAULT NULL COMMENT '开始时间',
  `finished_at`    DATETIME(3)  DEFAULT NULL COMMENT '结束时间',
  `created_at`     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_run_dataset_time` (`dataset_id`, `created_at`),
  KEY `idx_run_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='评测运行';

CREATE TABLE IF NOT EXISTS `eval_result` (
  `id`                CHAR(26)      NOT NULL COMMENT '结果标识',
  `run_id`            CHAR(26)      NOT NULL COMMENT '运行',
  `case_id`           CHAR(26)      NOT NULL COMMENT '用例',
  `status`            VARCHAR(12)   NOT NULL DEFAULT 'pending' COMMENT 'pending/success/failed/judge_failed/skipped',
  `retrieved_json`    JSON          DEFAULT NULL COMMENT '召回结果与排名',
  `answer`            MEDIUMTEXT    DEFAULT NULL COMMENT '生成答案',
  `citations_json`    JSON          DEFAULT NULL COMMENT '引用',
  `recall`            DECIMAL(5,4)  DEFAULT NULL COMMENT 'Recall@K',
  `mrr`               DECIMAL(5,4)  DEFAULT NULL COMMENT 'MRR',
  `faithfulness`      DECIMAL(5,4)  DEFAULT NULL COMMENT '忠实度',
  `relevancy`         DECIMAL(5,4)  DEFAULT NULL COMMENT '答案相关性',
  `context_precision` DECIMAL(5,4)  DEFAULT NULL COMMENT '上下文精度',
  `latency_ms`        INT           NOT NULL DEFAULT 0 COMMENT '总耗时',
  `first_token_ms`    INT           NOT NULL DEFAULT 0 COMMENT '首 token',
  `tokens_in`         INT           NOT NULL DEFAULT 0 COMMENT '输入 token',
  `tokens_out`        INT           NOT NULL DEFAULT 0 COMMENT '输出 token',
  `judge_failed`      TINYINT(1)    NOT NULL DEFAULT 0 COMMENT 'judge 是否失败',
  `error_code`        VARCHAR(16)   DEFAULT NULL COMMENT '错误码',
  `created_at`        DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_result_run_case` (`run_id`, `case_id`),
  KEY `idx_result_run_status` (`run_id`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='评测结果';

CREATE TABLE IF NOT EXISTS `prompt_version` (
  `id`             CHAR(26)     NOT NULL COMMENT '版本标识',
  `prompt_key`     VARCHAR(64)  NOT NULL COMMENT '模板键，如 rag.answer',
  `version`        INT          NOT NULL COMMENT '版本号，从 1 递增',
  `content`        MEDIUMTEXT   NOT NULL COMMENT '模板内容',
  `variables_json` JSON         DEFAULT NULL COMMENT '变量声明',
  `status`         VARCHAR(8)   NOT NULL DEFAULT 'draft' COMMENT 'draft/active/archived',
  `hash`           CHAR(16)     NOT NULL COMMENT '内容哈希前 16 位',
  `change_note`    VARCHAR(255) NOT NULL DEFAULT '' COMMENT '变更说明',
  `created_by`     CHAR(26)     NOT NULL COMMENT '创建人',
  `created_at`     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_prompt_key_version` (`prompt_key`, `version`),
  KEY `idx_prompt_key_status` (`prompt_key`, `status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='Prompt 版本';
