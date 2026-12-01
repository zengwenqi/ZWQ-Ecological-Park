-- Prompt 模板定义：显式登记 prompt_key 与展示名称，支持在后台新建模板键。
-- 版本仍存放在 prompt_version，键通过 definition 与版本关联。
CREATE TABLE `prompt_definition` (
    `prompt_key`  VARCHAR(64)  NOT NULL COMMENT '模板键，如 rag.answer',
    `name`        VARCHAR(100) NOT NULL DEFAULT '' COMMENT '展示名称',
    `description` VARCHAR(255) NOT NULL DEFAULT '' COMMENT '用途说明',
    `created_by`  CHAR(26)     NOT NULL DEFAULT '' COMMENT '创建人 user_id',
    `created_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    PRIMARY KEY (`prompt_key`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='Prompt 模板定义';

-- 存量模板补齐定义，便于后续改名与展示
INSERT INTO `prompt_definition` (`prompt_key`, `name`, `description`)
SELECT DISTINCT pv.`prompt_key`,
                CASE pv.`prompt_key`
                    WHEN 'chat.system' THEN '对话主系统提示'
                    WHEN 'rag.answer' THEN '知识库问答'
                    ELSE pv.`prompt_key`
                    END,
                ''
FROM `prompt_version` pv
WHERE NOT EXISTS (
    SELECT 1 FROM `prompt_definition` pd WHERE pd.`prompt_key` = pv.`prompt_key`
);
