-- MCP 服务市场：模板目录、版本历史、评分，以及服务实例与模板的关联
CREATE TABLE IF NOT EXISTS `mcp_template` (
  `id`              CHAR(26)     NOT NULL COMMENT '模板标识',
  `name`            VARCHAR(64)  NOT NULL COMMENT '展示名',
  `slug`            VARCHAR(32)  NOT NULL COMMENT '默认工具名前缀',
  `summary`         VARCHAR(255) NOT NULL DEFAULT '' COMMENT '一句话简介',
  `description`     VARCHAR(2048) NOT NULL DEFAULT '' COMMENT '详细说明',
  `category`        VARCHAR(32)  NOT NULL DEFAULT 'general' COMMENT '分类',
  `transport`       VARCHAR(8)   NOT NULL COMMENT 'stdio/http',
  `command`         VARCHAR(255) DEFAULT NULL COMMENT 'stdio 默认启动命令',
  `args_json`       JSON         DEFAULT NULL COMMENT 'stdio 默认参数',
  `url`             VARCHAR(512) DEFAULT NULL COMMENT 'http 默认地址',
  `params_json`     JSON         DEFAULT NULL COMMENT '安装参数定义（env/header）',
  `timeout_ms`      INT          NOT NULL DEFAULT 10000 COMMENT '默认调用超时',
  `version`         VARCHAR(20)  NOT NULL DEFAULT '1.0.0' COMMENT '当前版本',
  `install_count`   INT          NOT NULL DEFAULT 0 COMMENT '安装次数',
  `rating_sum`      INT          NOT NULL DEFAULT 0 COMMENT '评分总分',
  `rating_count`    INT          NOT NULL DEFAULT 0 COMMENT '评分人数',
  `enabled`         TINYINT(1)   NOT NULL DEFAULT 1 COMMENT '是否上架',
  `created_by`      CHAR(26)     NOT NULL DEFAULT '' COMMENT '创建人，系统内置为空串',
  `created_at`      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  `deleted`         TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '软删',
  PRIMARY KEY (`id`),
  KEY `idx_mcp_template_slug` (`slug`, `deleted`),
  KEY `idx_mcp_template_category` (`category`, `enabled`, `deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='MCP 服务市场模板';

CREATE TABLE IF NOT EXISTS `mcp_template_version` (
  `id`          CHAR(26)     NOT NULL COMMENT '版本记录标识',
  `template_id` CHAR(26)     NOT NULL COMMENT '模板标识',
  `version`     VARCHAR(20)  NOT NULL COMMENT '语义化版本',
  `transport`   VARCHAR(8)   NOT NULL COMMENT 'stdio/http',
  `command`     VARCHAR(255) DEFAULT NULL COMMENT 'stdio 启动命令',
  `args_json`   JSON         DEFAULT NULL COMMENT 'stdio 参数',
  `url`         VARCHAR(512) DEFAULT NULL COMMENT 'http 地址',
  `params_json` JSON         DEFAULT NULL COMMENT '安装参数定义',
  `timeout_ms`  INT          NOT NULL DEFAULT 10000 COMMENT '调用超时',
  `changelog`   VARCHAR(255) NOT NULL DEFAULT '' COMMENT '变更说明',
  `created_by`  CHAR(26)     NOT NULL DEFAULT '' COMMENT '发布人',
  `created_at`  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mcp_template_version` (`template_id`, `version`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='MCP 模板版本历史';

CREATE TABLE IF NOT EXISTS `mcp_template_rating` (
  `id`          CHAR(26)    NOT NULL COMMENT '评分标识',
  `template_id` CHAR(26)    NOT NULL COMMENT '模板标识',
  `user_id`     CHAR(26)    NOT NULL COMMENT '评分用户',
  `score`       TINYINT     NOT NULL COMMENT '1~5 星',
  `created_at`  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  `updated_at`  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_mcp_template_rating_user` (`template_id`, `user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='MCP 模板评分';

ALTER TABLE `mcp_server`
  ADD COLUMN `template_id` CHAR(26) DEFAULT NULL COMMENT '来源模板，空表示手工注册' AFTER `tools_json`,
  ADD COLUMN `template_version` VARCHAR(20) DEFAULT NULL COMMENT '安装时的模板版本' AFTER `template_id`,
  ADD KEY `idx_mcp_template` (`template_id`);

-- 内置模板目录：首次安装前即可浏览与评分
INSERT INTO `mcp_template`
  (`id`, `name`, `slug`, `summary`, `description`, `category`, `transport`, `command`, `args_json`,
   `url`, `params_json`, `timeout_ms`, `version`, `install_count`, `rating_sum`, `rating_count`,
   `enabled`, `created_by`, `deleted`)
VALUES
  ('01M7TEMPLATE00000000000001', '天气查询', 'weather',
   '按城市查询实时天气与三日预报',
   '内置天气 MCP 服务模板，覆盖实时天气与未来三天预报，适合出行、物流等场景。安装后需填写天气服务密钥。',
   '生活服务', 'stdio', 'python',
   '["-m","mcp_servers.weather"]', NULL,
   '{"params":[{"key":"WEATHER_KEY","label":"天气服务密钥","required":true,"secret":true,"target":"env","defaultValue":""}]}',
   15000, '1.2.0', 0, 0, 0, 1, '', 0),
  ('01M7TEMPLATE00000000000002', '联网检索', 'web_search',
   '联网检索网页并返回摘要',
   '内置联网检索模板，向模型提供 query/topK 参数，返回检索摘要。适合需要实时信息的问答场景。',
   '内容检索', 'stdio', 'python',
   '["-m","mcp_servers.search"]', NULL,
   '{"params":[{"key":"SEARCH_KEY","label":"检索服务密钥","required":false,"secret":true,"target":"env","defaultValue":""}]}',
   15000, '1.0.0', 0, 0, 0, 1, '', 0),
  ('01M7TEMPLATE00000000000003', '连通性自检', 'demo_echo',
   '回显与探活，用于验证工具链路',
   '最小的 MCP 服务模板，提供 echo/ping 两个工具，用于验证注册、同步、授权与工具调用链路是否通畅。',
   '开发工具', 'stdio', 'python',
   '["-m","mcp_servers.echo"]', NULL,
   '{"params":[]}',
   10000, '1.0.0', 0, 0, 0, 1, '', 0);

INSERT INTO `mcp_template_version`
  (`id`, `template_id`, `version`, `transport`, `command`, `args_json`, `url`, `params_json`,
   `timeout_ms`, `changelog`, `created_by`, `created_at`)
VALUES
  ('01M7TPLV000000000000000001', '01M7TEMPLATE00000000000001', '1.2.0', 'stdio', 'python',
   '["-m","mcp_servers.weather"]', NULL,
   '{"params":[{"key":"WEATHER_KEY","label":"天气服务密钥","required":true,"secret":true,"target":"env","defaultValue":""}]}',
   15000, '支持三日预报，超时调整为 15s', '', CURRENT_TIMESTAMP(3)),
  ('01M7TPLV000000000000000002', '01M7TEMPLATE00000000000002', '1.0.0', 'stdio', 'python',
   '["-m","mcp_servers.search"]', NULL,
   '{"params":[{"key":"SEARCH_KEY","label":"检索服务密钥","required":false,"secret":true,"target":"env","defaultValue":""}]}',
   15000, '首个版本', '', CURRENT_TIMESTAMP(3)),
  ('01M7TPLV000000000000000003', '01M7TEMPLATE00000000000003', '1.0.0', 'stdio', 'python',
   '["-m","mcp_servers.echo"]', NULL, '{"params":[]}', 10000, '首个版本', '', CURRENT_TIMESTAMP(3));
