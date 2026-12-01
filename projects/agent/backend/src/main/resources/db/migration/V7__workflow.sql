-- 工作流定义、派生节点索引与运行记录，DDL 见 05 §4.7
-- 使用 IF NOT EXISTS 以便迁移失败后重试时兼容已创建的表
CREATE TABLE IF NOT EXISTS `workflow` (
  `id`          CHAR(26)     NOT NULL COMMENT '工作流标识',
  `owner_id`    CHAR(26)     NOT NULL COMMENT '创建者',
  `name`        VARCHAR(100) NOT NULL COMMENT '名称',
  `description` VARCHAR(500) NOT NULL DEFAULT '' COMMENT '说明',
  `dag_json`    JSON         NOT NULL COMMENT 'DAG 定义（事实来源）',
  `version`     INT          NOT NULL DEFAULT 0 COMMENT '乐观锁',
  `status`      VARCHAR(12)  NOT NULL DEFAULT 'draft' COMMENT 'draft/published',
  `created_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `deleted`     TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '软删',
  PRIMARY KEY (`id`),
  KEY `idx_workflow_owner` (`owner_id`, `deleted`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工作流';

CREATE TABLE IF NOT EXISTS `workflow_node` (
  `id`           CHAR(26)    NOT NULL COMMENT '节点行标识',
  `workflow_id`  CHAR(26)    NOT NULL COMMENT '工作流',
  `node_key`     VARCHAR(32) NOT NULL COMMENT '画布节点 ID',
  `type`         VARCHAR(12) NOT NULL COMMENT 'llm/tool/retriever/condition',
  `name`         VARCHAR(64) NOT NULL DEFAULT '' COMMENT '节点名',
  `config_json`  JSON        NOT NULL COMMENT '节点配置',
  `position_x`   INT         NOT NULL DEFAULT 0 COMMENT '画布 X',
  `position_y`   INT         NOT NULL DEFAULT 0 COMMENT '画布 Y',
  `seq`          INT         NOT NULL DEFAULT 0 COMMENT '顺序',
  `created_at`   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_node_workflow_key` (`workflow_id`, `node_key`),
  KEY `idx_node_workflow` (`workflow_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工作流节点（派生索引）';

CREATE TABLE IF NOT EXISTS `workflow_run` (
  `id`               CHAR(26)    NOT NULL COMMENT '运行标识',
  `workflow_id`      CHAR(26)    NOT NULL COMMENT '工作流',
  `workflow_version` INT         NOT NULL COMMENT '运行时 DAG 版本',
  `user_id`          CHAR(26)    NOT NULL COMMENT '发起人',
  `trace_id`         VARCHAR(32) NOT NULL COMMENT '链路标识',
  `status`           VARCHAR(12) NOT NULL DEFAULT 'pending' COMMENT 'pending/running/success/failed/cancelled',
  `inputs_json`      JSON        DEFAULT NULL COMMENT '输入变量',
  `outputs_json`     JSON        DEFAULT NULL COMMENT '最终输出',
  `error_code`       VARCHAR(16) DEFAULT NULL COMMENT '错误码',
  `error_message`    VARCHAR(500) DEFAULT NULL COMMENT '错误信息',
  `duration_ms`      INT         NOT NULL DEFAULT 0 COMMENT '总耗时',
  `started_at`       DATETIME(3) DEFAULT NULL COMMENT '开始时间',
  `finished_at`      DATETIME(3) DEFAULT NULL COMMENT '结束时间',
  `created_at`       DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  KEY `idx_wfrun_workflow_time` (`workflow_id`, `created_at`),
  KEY `idx_wfrun_user_time` (`user_id`, `created_at`),
  KEY `idx_wfrun_status` (`status`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工作流运行';

CREATE TABLE IF NOT EXISTS `workflow_node_run` (
  `id`            CHAR(26)      NOT NULL COMMENT '节点运行标识',
  `run_id`        CHAR(26)      NOT NULL COMMENT '运行',
  `node_key`      VARCHAR(32)   NOT NULL COMMENT '节点 ID',
  `attempt`       TINYINT       NOT NULL DEFAULT 1 COMMENT '尝试序号',
  `status`        VARCHAR(12)   NOT NULL COMMENT 'running/success/failed/skipped/cancelled',
  `input_digest`  VARCHAR(2048) NOT NULL DEFAULT '' COMMENT '输入摘要',
  `output_digest` VARCHAR(2048) NOT NULL DEFAULT '' COMMENT '输出摘要',
  `tokens_in`     INT           NOT NULL DEFAULT 0 COMMENT '输入 token',
  `tokens_out`    INT           NOT NULL DEFAULT 0 COMMENT '输出 token',
  `duration_ms`   INT           NOT NULL DEFAULT 0 COMMENT '耗时',
  `error_code`    VARCHAR(16)   DEFAULT NULL COMMENT '错误码',
  `error_message` VARCHAR(500)  DEFAULT NULL COMMENT '错误信息',
  `started_at`    DATETIME(3)   DEFAULT NULL COMMENT '开始时间',
  `finished_at`   DATETIME(3)   DEFAULT NULL COMMENT '结束时间',
  PRIMARY KEY (`id`),
  KEY `idx_noderun_run` (`run_id`, `node_key`, `attempt`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='工作流节点运行记录';
