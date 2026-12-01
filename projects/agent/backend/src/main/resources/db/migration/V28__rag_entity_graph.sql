-- 轻量实体图谱（docs/04 §7.14）：实体与「切片-实体」边，由智能面在入库阶段写入
CREATE TABLE IF NOT EXISTS `rag_entity` (
  `id`         CHAR(26)     NOT NULL COMMENT '实体标识（kb+name 哈希）',
  `kb_id`      CHAR(26)     NOT NULL COMMENT '知识库标识',
  `name`       VARCHAR(128) NOT NULL COMMENT '规范化实体名',
  `created_at` DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at` DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_entity_kb_name` (`kb_id`, `name`),
  KEY `idx_entity_kb` (`kb_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='图谱实体';

CREATE TABLE IF NOT EXISTS `rag_chunk_entity` (
  `chunk_id`      CHAR(26)  NOT NULL COMMENT '切片标识',
  `entity_id`     CHAR(26)  NOT NULL COMMENT '实体标识',
  `kb_id`         CHAR(26)  NOT NULL COMMENT '知识库标识',
  `doc_id`        CHAR(26)  NOT NULL COMMENT '文档标识',
  `index_version` INT       NOT NULL COMMENT '索引版本',
  `weight`        FLOAT     NOT NULL DEFAULT 1 COMMENT '边权重，为后续加权预留',
  `created_at`    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`chunk_id`, `entity_id`),
  KEY `idx_ce_entity` (`entity_id`),
  KEY `idx_ce_kb_doc` (`kb_id`, `doc_id`, `index_version`),
  KEY `idx_ce_chunk` (`chunk_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='切片-实体边';
