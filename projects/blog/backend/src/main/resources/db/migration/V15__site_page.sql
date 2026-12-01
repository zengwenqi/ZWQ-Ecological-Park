-- 功能页面内容维护：管理台编辑、前台动态渲染（如「关于」页）
CREATE TABLE blog_site_page (
    page_key   VARCHAR(64)  NOT NULL COMMENT '页面标识，如 about',
    content_md MEDIUMTEXT   NOT NULL COMMENT '页面正文 Markdown，支持图片/视频/emoji',
    updated_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近维护时间',
    PRIMARY KEY (page_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT = '功能页面内容';
