package com.agenthub.workspace.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.workspace.entity.WorkspaceNode;
import com.agenthub.workspace.vo.WorkspaceChangeVO;
import com.agenthub.workspace.vo.WorkspaceNodeVO;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 智能体工作空间工具：在会话绑定的目录内做相对路径的列目录、读文件、写文件与删除。
 *
 * <p>写与删立即执行，同时由 {@link WorkspaceChangeService} 记录净变更，
 * 用户在前端右侧看板事后保留或还原。</p>
 */
@Service
public class WorkspaceAgentService {

    private static final int MAX_SEGMENTS = 20;
    private static final int MAX_READ_BYTES = 256 * 1024;

    private final WorkspaceService workspaceService;
    private final WorkspaceChangeService changeService;

    public WorkspaceAgentService(WorkspaceService workspaceService,
                                 WorkspaceChangeService changeService) {
        this.workspaceService = workspaceService;
        this.changeService = changeService;
    }

    /** 目录条目，供模型读取 */
    public record Entry(String name, String type, long sizeBytes, String path) {
    }

    /** 文件内容读取结果 */
    public record ReadResult(String path, String name, String mimeType, long sizeBytes, String content) {
    }

    /* ---------------- 读操作 ---------------- */

    public List<Entry> list(String userId, String rootFolderId, String rawPath) {
        List<String> segments = normalizeSegments(rawPath);
        WorkspaceNode target = resolve(userId, rootFolderId, segments);
        if (WorkspaceNode.TYPE_FILE.equals(target.getNodeType())) {
            return List.of(new Entry(target.getName(), "file",
                    target.getSizeBytes() == null ? 0L : target.getSizeBytes(),
                    displayPath(segments)));
        }
        List<Entry> entries = new ArrayList<>();
        for (WorkspaceNodeVO child : workspaceService.children(userId, target.getId())) {
            entries.add(new Entry(child.name(), child.nodeType(), child.sizeBytes(),
                    displayPath(append(segments, child.name()))));
        }
        return entries;
    }

    public ReadResult read(String userId, String rootFolderId, String rawPath) {
        List<String> segments = normalizeSegments(rawPath);
        if (segments.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请指定要读取的文件路径");
        }
        WorkspaceNode node = resolve(userId, rootFolderId, segments);
        if (!WorkspaceNode.TYPE_FILE.equals(node.getNodeType())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该路径是文件夹，不能读取内容");
        }
        byte[] data = workspaceService.readBytes(node, MAX_READ_BYTES);
        return new ReadResult(displayPath(segments), node.getName(), node.getMimeType(),
                node.getSizeBytes() == null ? 0L : node.getSizeBytes(),
                new String(data, StandardCharsets.UTF_8));
    }

    /* ---------------- 写/删：立即执行并记录变更 ---------------- */

    public WorkspaceChangeVO write(String userId, String conversationId, String rootFolderId,
                                   String rawPath, String content) {
        return changeService.recordWrite(userId, conversationId, rootFolderId, rawPath, content);
    }

    public WorkspaceChangeVO delete(String userId, String conversationId, String rootFolderId,
                                    String rawPath) {
        return changeService.recordDelete(userId, conversationId, rootFolderId, rawPath);
    }

    /* ---------------- 内部实现 ---------------- */

    private WorkspaceNode resolve(String userId, String rootFolderId, List<String> segments) {
        WorkspaceNode current = workspaceService.requireFolder(userId, rootFolderId);
        for (String segment : segments) {
            WorkspaceNode child = workspaceService.findChildNode(userId, current.getId(), segment);
            if (child == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND, "路径不存在：" + displayPath(segments));
            }
            current = child;
        }
        return current;
    }

    private List<String> normalizeSegments(String rawPath) {
        String path = rawPath == null ? "" : rawPath.trim().replace('\\', '/');
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        if (path.isEmpty() || ".".equals(path)) {
            return List.of();
        }
        List<String> segments = new ArrayList<>();
        for (String segment : path.split("/")) {
            String item = segment.trim();
            if (item.isEmpty() || ".".equals(item)) {
                continue;
            }
            if ("..".equals(item)) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "路径不合法");
            }
            segments.add(item);
            if (segments.size() > MAX_SEGMENTS) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "目录层级过深");
            }
        }
        return segments;
    }

    private List<String> append(List<String> segments, String name) {
        List<String> result = new ArrayList<>(segments);
        result.add(name);
        return result;
    }

    private String displayPath(List<String> segments) {
        return segments.isEmpty() ? "/" : "/" + String.join("/", segments);
    }
}
