package com.agenthub.workspace.service;

import com.agenthub.conversation.entity.Conversation;
import com.agenthub.conversation.mapper.ConversationMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 会话产出归集：助手回答完成后，把回答里的代码块抽取为工作空间中的真实文件，
 * 用户可以直接下载或继续在自己的空间里操作。
 */
@Service
public class WorkspaceArtifactService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceArtifactService.class);

    /** 围栏代码块：```lang 换行 内容 ``` */
    private static final Pattern FENCE = Pattern.compile(
            "```([A-Za-z0-9_+#.\\-]*)[ \\t]*\\r?\\n(.*?)```", Pattern.DOTALL);

    /** 过短的片段大概率是示例占位符，不值得落成文件 */
    private static final int MIN_LENGTH = 24;
    private static final int MAX_SNIPPETS = 20;
    private static final int FOLDER_NAME_MAX = 40;

    private static final Map<String, String> EXTENSIONS = Map.ofEntries(
            Map.entry("java", "java"),
            Map.entry("python", "py"), Map.entry("py", "py"),
            Map.entry("typescript", "ts"), Map.entry("ts", "ts"),
            Map.entry("javascript", "js"), Map.entry("js", "js"),
            Map.entry("vue", "vue"),
            Map.entry("html", "html"), Map.entry("htm", "html"),
            Map.entry("css", "css"), Map.entry("scss", "scss"),
            Map.entry("sql", "sql"),
            Map.entry("bash", "sh"), Map.entry("sh", "sh"), Map.entry("shell", "sh"),
            Map.entry("json", "json"),
            Map.entry("xml", "xml"),
            Map.entry("yaml", "yml"), Map.entry("yml", "yml"),
            Map.entry("go", "go"),
            Map.entry("rust", "rs"),
            Map.entry("c", "c"),
            Map.entry("cpp", "cpp"),
            Map.entry("csharp", "cs"), Map.entry("cs", "cs"),
            Map.entry("kotlin", "kt"), Map.entry("kt", "kt"),
            Map.entry("php", "php"),
            Map.entry("ruby", "rb"), Map.entry("rb", "rb"),
            Map.entry("dockerfile", "dockerfile"),
            Map.entry("diff", "diff"),
            Map.entry("ini", "ini"), Map.entry("toml", "toml"),
            Map.entry("markdown", "md"), Map.entry("md", "md"));

    private final WorkspaceService workspaceService;
    private final ConversationMapper conversationMapper;

    public WorkspaceArtifactService(WorkspaceService workspaceService,
                                    ConversationMapper conversationMapper) {
        this.workspaceService = workspaceService;
        this.conversationMapper = conversationMapper;
    }

    /**
     * 抽取并保存代码块；任何异常都只记日志，绝不影响对话主流程。
     */
    public void capture(String userId, String conversationId, String content) {
        if (!StringUtils.hasText(content) || !StringUtils.hasText(userId)) {
            return;
        }
        try {
            doCapture(userId, conversationId, content);
        } catch (RuntimeException ex) {
            log.warn("会话产出写入工作空间失败 conversationId={}", conversationId, ex);
        }
    }

    private void doCapture(String userId, String conversationId, String content) {
        Matcher matcher = FENCE.matcher(content);
        String folderName = folderName(conversationId);
        int saved = 0;
        int index = 0;
        while (matcher.find() && saved < MAX_SNIPPETS) {
            String lang = matcher.group(1) == null ? "" : matcher.group(1).trim().toLowerCase(Locale.ROOT);
            String body = matcher.group(2);
            if (body == null || body.trim().length() < MIN_LENGTH) {
                continue;
            }
            String ext = EXTENSIONS.getOrDefault(lang, "txt");
            index++;
            String fileName = "代码片段-" + index + "." + ext;
            try {
                workspaceService.saveGeneratedFile(userId, conversationId, folderName,
                        fileName, mimeOf(ext), body.getBytes(StandardCharsets.UTF_8), sha256(body));
                saved++;
            } catch (RuntimeException ex) {
                log.warn("代码片段保存失败 conversationId={} name={}", conversationId, fileName, ex);
            }
        }
        if (saved > 0) {
            log.info("会话产出已归集 conversationId={} 片段数={}", conversationId, saved);
        }
    }

    /** 会话标题作为子目录名；标题为空或含非法字符时回退为会话标识 */
    private String folderName(String conversationId) {
        String title = null;
        if (StringUtils.hasText(conversationId)) {
            Conversation conversation = conversationMapper.selectById(conversationId);
            if (conversation != null) {
                title = conversation.getTitle();
            }
        }
        String cleaned = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", " ").trim();
        if (cleaned.isEmpty()) {
            cleaned = "会话-" + (conversationId == null ? "未命名"
                    : conversationId.substring(Math.max(0, conversationId.length() - 6)));
        }
        return cleaned.length() > FOLDER_NAME_MAX ? cleaned.substring(0, FOLDER_NAME_MAX) : cleaned;
    }

    private String mimeOf(String ext) {
        return switch (ext) {
            case "json" -> "application/json";
            case "md" -> "text/markdown";
            case "html" -> "text/html";
            case "xml" -> "application/xml";
            default -> "text/plain";
        };
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            // SHA-256 是 JDK 必备算法，理论上不会走到这里
            return null;
        }
    }
}
