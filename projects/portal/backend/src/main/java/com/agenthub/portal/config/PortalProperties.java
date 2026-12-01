package com.agenthub.portal.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 门户基础配置，前缀 {@code portal}。
 */
@ConfigurationProperties(prefix = "portal")
public record PortalProperties(Cors cors,
                               Manifests manifests,
                               Content content,
                               Admin admin,
                               Media media,
                               String dataDir,
                               Links links) {

    public PortalProperties {
        cors = cors == null ? new Cors(List.of()) : cors;
        manifests = manifests == null ? new Manifests("", 60) : manifests;
        content = content == null ? new Content("") : content;
        admin = admin == null ? new Admin("admin", "portal-admin", 8) : admin;
        media = media == null
                ? new Media("http://localhost:9005", "zengwenqi", "zengwenqi", "portal-media",
                        10L * 1024 * 1024, 100L * 1024 * 1024)
                : media;
        dataDir = dataDir == null || dataDir.isBlank() ? "./data/portal" : dataDir.trim();
        links = links == null ? new Links("", "", "") : links;
    }

    /**
     * 对外站点地址，运行时下发给前端，避免把 localhost 烘焙进前端包。
     * 生产未配置时保持空串，前端会隐藏对应外链，不会跳到访问者本机的 localhost。
     *
     * @param agentUrl Agent 工作台前端地址
     * @param blogUrl  博客前端地址
     * @param ssoUrl   身份中心地址
     */
    public record Links(String agentUrl, String blogUrl, String ssoUrl) {
        public Links {
            agentUrl = normalize(agentUrl);
            blogUrl = normalize(blogUrl);
            ssoUrl = normalize(ssoUrl);
        }

        private static String normalize(String value) {
            if (value == null || value.isBlank()) {
                return "";
            }
            String trimmed = value.trim();
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            return trimmed;
        }
    }

    public record Cors(List<String> allowedOrigins) {
        public Cors {
            allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
        }
    }

    /**
     * @param dir            清单目录；为空时使用 {@code dataDir/projects}
     * @param refreshSeconds 目录检查周期
     */
    public record Manifests(String dir, long refreshSeconds) {
        public Manifests {
            dir = dir == null ? "" : dir.trim();
            refreshSeconds = refreshSeconds <= 0 ? 60 : refreshSeconds;
        }
    }

    /**
     * @param file 站点内容文件；为空时使用 {@code dataDir/site.yml}，首次启动从 classpath 复制
     */
    public record Content(String file) {
        public Content {
            file = file == null ? "" : file.trim();
        }
    }

    /**
     * @param sessionHours 后台登录有效期
     */
    public record Admin(String username, String password, int sessionHours) {
        public Admin {
            username = username == null || username.isBlank() ? "admin" : username.trim();
            password = password == null ? "" : password;
            sessionHours = sessionHours <= 0 ? 8 : sessionHours;
        }
    }

    public record Media(String endpoint,
                        String accessKey,
                        String secretKey,
                        String bucket,
                        long maxBytes,
                        long videoMaxBytes) {
        public Media {
            endpoint = endpoint == null || endpoint.isBlank() ? "http://localhost:9005" : endpoint.trim();
            accessKey = accessKey == null ? "" : accessKey.trim();
            secretKey = secretKey == null ? "" : secretKey.trim();
            bucket = bucket == null || bucket.isBlank() ? "portal-media" : bucket.trim();
            maxBytes = maxBytes <= 0 ? 10L * 1024 * 1024 : maxBytes;
            videoMaxBytes = videoMaxBytes <= 0 ? 100L * 1024 * 1024 : videoMaxBytes;
        }
    }
}
