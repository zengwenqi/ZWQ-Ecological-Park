package com.agenthub.workspace.service;

import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.workspace.entity.WorkspaceChange;
import com.agenthub.workspace.entity.WorkspaceNode;
import com.agenthub.workspace.mapper.WorkspaceChangeMapper;
import com.agenthub.workspace.vo.WorkspaceChangeDetailVO;
import com.agenthub.workspace.vo.WorkspaceChangeVO;
import com.agenthub.workspace.vo.WorkspaceDiffVO;
import com.agenthub.workspace.vo.WorkspaceFileTextVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

/**
 * 智能体文件变更：写/删立即执行，按会话与文件聚合净变更，供用户事后保留或还原。
 *
 * <p>服务端是审阅状态的唯一事实来源：切换会话或刷新页面后，前端从
 * {@code /workspace/changes} 重新拉取即可恢复待确认列表。</p>
 */
@Service
public class WorkspaceChangeService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceChangeService.class);

    private static final int MAX_SEGMENTS = 20;
    private static final int MAX_CONTENT_CHARS = 2 * 1024 * 1024;
    private static final int MAX_SNAPSHOT_BYTES = 2 * 1024 * 1024;

    private final WorkspaceService workspaceService;
    private final WorkspaceChangeMapper changeMapper;

    public WorkspaceChangeService(WorkspaceService workspaceService,
                                  WorkspaceChangeMapper changeMapper) {
        this.workspaceService = workspaceService;
        this.changeMapper = changeMapper;
    }

    /* ---------------- 记录变更 ---------------- */

    /**
     * 立即写入文本文件并记录本次会话对该文件的净变更。
     *
     * @return 变更摘要；写回基线内容使净变更为空时返回 {@code reverted} 状态，
     * 前端据此把该文件从待确认列表移除
     */
    public WorkspaceChangeVO recordWrite(String userId, String conversationId, String folderId,
                                         String rawPath, String content) {
        List<String> segments = normalizeSegments(rawPath);
        if (segments.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请指定要写入的文件路径");
        }
        if (content != null && content.length() > MAX_CONTENT_CHARS) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "写入内容过大，最多 2MB");
        }
        workspaceService.requireFolder(userId, folderId);

        String path = displayPath(segments);
        String text = content == null ? "" : content;
        WorkspaceChange prior = findPending(userId, conversationId, path);

        String baseContent;
        String baseHash;
        boolean revertible;
        if (prior != null) {
            baseContent = prior.getBaseContent();
            baseHash = prior.getBaseHash();
            revertible = !Boolean.FALSE.equals(prior.getRevertible());
        } else {
            WorkspaceNode existing = findNode(userId, folderId, segments);
            Snapshot snapshot = existing == null
                    ? Snapshot.EMPTY_FILE
                    : snapshot(existing);
            baseContent = snapshot.content();
            baseHash = snapshot.hash();
            revertible = snapshot.revertible();
        }

        String nodeId = write(userId, folderId, segments, text);

        if (prior != null && revertible && baseContent != null && baseContent.equals(text)) {
            // 改回基线内容，净变更为空，直接移除记录
            changeMapper.deleteById(prior.getId());
            return new WorkspaceChangeVO(prior.getId(), conversationId, path,
                    prior.getOp(), WorkspaceChange.STATUS_REVERTED, 0, 0, true,
                    prior.getCreatedAt());
        }

        WorkspaceChange change = prior == null ? new WorkspaceChange() : prior;
        if (prior == null) {
            change.setId(Ulid.generate());
            change.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        }
        String op = !revertible
                ? (prior == null ? WorkspaceChange.OP_MODIFY : prior.getOp())
                : (baseContent == null ? WorkspaceChange.OP_CREATE : WorkspaceChange.OP_MODIFY);
        TextDiff.Stats stats = TextDiff.stats(baseContent, text);

        change.setUserId(userId);
        change.setConversationId(conversationId);
        change.setFolderId(folderId);
        change.setNodeId(nodeId);
        change.setTargetPath(path);
        change.setOp(op);
        change.setBaseContent(baseContent);
        change.setBaseHash(baseHash);
        change.setCurrentContent(text);
        change.setCurrentHash(sha256(text));
        change.setAdditions(stats.additions());
        change.setDeletions(stats.deletions());
        change.setRevertible(revertible);
        change.setStatus(WorkspaceChange.STATUS_PENDING);
        change.setActiveKey(activeKey(conversationId, path));
        change.setDecidedAt(null);
        if (prior == null) {
            changeMapper.insert(change);
        } else {
            changeMapper.updateById(change);
        }
        return WorkspaceChangeVO.of(change);
    }

    /** 立即删除文件或目录并记录净变更；删除不可回滚的目录时 {@code revertible=false}。 */
    public WorkspaceChangeVO recordDelete(String userId, String conversationId, String folderId,
                                          String rawPath) {
        List<String> segments = normalizeSegments(rawPath);
        if (segments.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "不能删除绑定的根目录");
        }
        workspaceService.requireFolder(userId, folderId);
        WorkspaceNode node = findNode(userId, folderId, segments);
        if (node == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "路径不存在：" + displayPath(segments));
        }

        String path = displayPath(segments);
        WorkspaceChange prior = findPending(userId, conversationId, path);

        if (prior != null && Boolean.TRUE.equals(prior.getRevertible()) && prior.getBaseContent() == null) {
            // 会话内新建后又删除，净变更为空
            workspaceService.delete(userId, node.getId());
            changeMapper.deleteById(prior.getId());
            return new WorkspaceChangeVO(prior.getId(), conversationId, path,
                    prior.getOp(), WorkspaceChange.STATUS_REVERTED, 0, 0, true,
                    prior.getCreatedAt());
        }

        String baseContent;
        String baseHash;
        boolean revertible;
        if (prior != null) {
            baseContent = prior.getBaseContent();
            baseHash = prior.getBaseHash();
            revertible = !Boolean.FALSE.equals(prior.getRevertible());
        } else {
            Snapshot snapshot = snapshot(node);
            baseContent = snapshot.content();
            baseHash = snapshot.hash();
            revertible = snapshot.revertible();
        }

        String nodeId = node.getId();
        workspaceService.delete(userId, nodeId);

        TextDiff.Stats stats = TextDiff.stats(baseContent, null);
        WorkspaceChange change = prior == null ? new WorkspaceChange() : prior;
        if (prior == null) {
            change.setId(Ulid.generate());
            change.setCreatedAt(LocalDateTime.now(ZoneOffset.UTC));
        }
        change.setUserId(userId);
        change.setConversationId(conversationId);
        change.setFolderId(folderId);
        change.setNodeId(nodeId);
        change.setTargetPath(path);
        change.setOp(WorkspaceChange.OP_DELETE);
        change.setBaseContent(baseContent);
        change.setBaseHash(baseHash);
        change.setCurrentContent(null);
        change.setCurrentHash(null);
        change.setAdditions(stats.additions());
        change.setDeletions(stats.deletions());
        change.setRevertible(revertible);
        change.setStatus(WorkspaceChange.STATUS_PENDING);
        change.setActiveKey(activeKey(conversationId, path));
        change.setDecidedAt(null);
        if (prior == null) {
            changeMapper.insert(change);
        } else {
            changeMapper.updateById(change);
        }
        return WorkspaceChangeVO.of(change);
    }

    /* ---------------- 查询 ---------------- */

    public List<WorkspaceChangeVO> listPending(String userId, String conversationId) {
        return changeMapper.selectList(Wrappers.<WorkspaceChange>lambdaQuery()
                        .eq(WorkspaceChange::getUserId, userId)
                        .eq(WorkspaceChange::getConversationId, conversationId)
                        .eq(WorkspaceChange::getStatus, WorkspaceChange.STATUS_PENDING)
                        .orderByDesc(WorkspaceChange::getCreatedAt))
                .stream()
                .map(WorkspaceChangeVO::of)
                .toList();
    }

    public WorkspaceChangeDetailVO detail(String userId, String changeId) {
        WorkspaceChange change = requireOwned(userId, changeId);
        boolean binary = Boolean.FALSE.equals(change.getRevertible());
        TextDiff.Result result = binary
                ? new TextDiff.Result(false, List.of(), new TextDiff.Stats(
                        change.getAdditions() == null ? 0 : change.getAdditions(),
                        change.getDeletions() == null ? 0 : change.getDeletions()))
                : TextDiff.diff(change.getBaseContent(), change.getCurrentContent());
        WorkspaceDiffVO diff = new WorkspaceDiffVO(binary, result.truncated(), result.lines());
        return new WorkspaceChangeDetailVO(WorkspaceChangeVO.of(change), diff);
    }

    /** 读取文本文件内容，供右侧看板预览与语法高亮 */
    public WorkspaceFileTextVO fileText(String userId, String nodeId) {
        WorkspaceNode node = workspaceService.requireNode(userId, nodeId);
        if (!WorkspaceNode.TYPE_FILE.equals(node.getNodeType())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该节点不是文件");
        }
        Snapshot snapshot = snapshot(node);
        String content = snapshot.content();
        return new WorkspaceFileTextVO(node.getId(), node.getName(), node.getPath(),
                node.getMimeType(), languageOf(node.getName()),
                content == null && !snapshot.truncated(), snapshot.truncated(),
                node.getSizeBytes() == null ? 0 : node.getSizeBytes(), content);
    }

    /* ---------------- 决策 ---------------- */

    public WorkspaceChangeVO approve(String userId, String changeId) {
        WorkspaceChange change = requireOwned(userId, changeId);
        if (!WorkspaceChange.STATUS_PENDING.equals(change.getStatus())) {
            return WorkspaceChangeVO.of(change);
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int updated = changeMapper.update(null, Wrappers.<WorkspaceChange>lambdaUpdate()
                .eq(WorkspaceChange::getId, change.getId())
                .eq(WorkspaceChange::getStatus, WorkspaceChange.STATUS_PENDING)
                .set(WorkspaceChange::getStatus, WorkspaceChange.STATUS_APPROVED)
                .set(WorkspaceChange::getActiveKey, null)
                .set(WorkspaceChange::getDecidedAt, now));
        return WorkspaceChangeVO.of(updated > 0 ? reload(change.getId()) : change);
    }

    /** 按基线快照还原；当前文件已被外部修改时拒绝覆盖 */
    public WorkspaceChangeVO revert(String userId, String changeId) {
        WorkspaceChange change = requireOwned(userId, changeId);
        if (!WorkspaceChange.STATUS_PENDING.equals(change.getStatus())) {
            return WorkspaceChangeVO.of(change);
        }
        if (Boolean.FALSE.equals(change.getRevertible())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该文件是二进制或超过 2MB，无法自动还原");
        }
        List<String> segments = normalizeSegments(change.getTargetPath());
        WorkspaceNode current = findNode(userId, change.getFolderId(), segments);
        if (change.getCurrentContent() == null) {
            if (current != null) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "文件已被重新创建，无法自动还原");
            }
        } else if (!matchesCurrent(current, change.getCurrentHash())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "文件已被修改，无法自动还原");
        }

        if (change.getBaseContent() == null) {
            if (current != null) {
                workspaceService.delete(userId, current.getId());
            }
        } else {
            String name = segments.get(segments.size() - 1);
            WorkspaceNode parent = ensureParent(userId, change.getFolderId(),
                    segments.subList(0, segments.size() - 1));
            workspaceService.writeTextFile(userId, parent == null ? null : parent.getId(),
                    name, change.getBaseContent(), null);
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        int updated = changeMapper.update(null, Wrappers.<WorkspaceChange>lambdaUpdate()
                .eq(WorkspaceChange::getId, change.getId())
                .eq(WorkspaceChange::getStatus, WorkspaceChange.STATUS_PENDING)
                .set(WorkspaceChange::getStatus, WorkspaceChange.STATUS_REVERTED)
                .set(WorkspaceChange::getActiveKey, null)
                .set(WorkspaceChange::getDecidedAt, now));
        return WorkspaceChangeVO.of(updated > 0 ? reload(change.getId()) : change);
    }

    /* ---------------- 内部实现 ---------------- */

    private boolean matchesCurrent(WorkspaceNode node, String expectedHash) {
        if (node == null || !WorkspaceNode.TYPE_FILE.equals(node.getNodeType())) {
            return false;
        }
        Snapshot snapshot = snapshot(node);
        return snapshot.revertible() && snapshot.hash() != null
                && snapshot.hash().equals(expectedHash);
    }

    private String write(String userId, String folderId, List<String> segments, String content) {
        String name = segments.get(segments.size() - 1);
        WorkspaceNode parent = ensureParent(userId, folderId,
                segments.subList(0, segments.size() - 1));
        return workspaceService.writeTextFile(userId, parent == null ? null : parent.getId(),
                name, content, null).id();
    }

    private WorkspaceNode ensureParent(String userId, String folderId, List<String> folders) {
        WorkspaceNode current = workspaceService.requireFolder(userId, folderId);
        for (String folder : folders) {
            current = workspaceService.ensureFolder(userId, current.getId(), folder);
        }
        return current;
    }

    private WorkspaceNode findNode(String userId, String folderId, List<String> segments) {
        WorkspaceNode current = workspaceService.requireFolder(userId, folderId);
        for (String segment : segments) {
            WorkspaceNode child = workspaceService.findChildNode(userId, current.getId(), segment);
            if (child == null) {
                return null;
            }
            current = child;
        }
        return current;
    }

    private WorkspaceChange findPending(String userId, String conversationId, String path) {
        return changeMapper.selectOne(Wrappers.<WorkspaceChange>lambdaQuery()
                .eq(WorkspaceChange::getUserId, userId)
                .eq(WorkspaceChange::getActiveKey, activeKey(conversationId, path))
                .eq(WorkspaceChange::getStatus, WorkspaceChange.STATUS_PENDING)
                .last("LIMIT 1"));
    }

    private WorkspaceChange requireOwned(String userId, String changeId) {
        WorkspaceChange change = changeId == null ? null : changeMapper.selectById(changeId.trim());
        if (change == null || !change.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "变更记录不存在");
        }
        return change;
    }

    private WorkspaceChange reload(String changeId) {
        WorkspaceChange latest = changeMapper.selectById(changeId);
        return latest == null ? new WorkspaceChange() : latest;
    }

    private record Snapshot(String content, String hash, boolean revertible, boolean truncated) {
        static final Snapshot EMPTY_FILE = new Snapshot(null, null, true, false);
    }

    /** 读取基线快照；二进制、读写失败或超过 2MB 时标记为不可还原 */
    private Snapshot snapshot(WorkspaceNode node) {
        if (!WorkspaceNode.TYPE_FILE.equals(node.getNodeType()) || node.getObjectKey() == null) {
            return new Snapshot(null, null, false, false);
        }
        try {
            byte[] data = workspaceService.readPrefix(node, MAX_SNAPSHOT_BYTES);
            if (data.length > MAX_SNAPSHOT_BYTES) {
                return new Snapshot(null, null, false, true);
            }
            if (isBinary(data)) {
                return new Snapshot(null, null, false, false);
            }
            String text = new String(data, StandardCharsets.UTF_8);
            return new Snapshot(text, sha256(text), true, false);
        } catch (RuntimeException ex) {
            log.warn("workspace_snapshot_failed nodeId={}", node.getId(), ex);
            return new Snapshot(null, null, false, false);
        }
    }

    private boolean isBinary(byte[] data) {
        for (byte item : data) {
            if (item == 0) {
                return true;
            }
        }
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            decoder.decode(ByteBuffer.wrap(data));
            return false;
        } catch (CharacterCodingException ex) {
            return true;
        }
    }

    private String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private String activeKey(String conversationId, String path) {
        return sha256(conversationId + ":" + path);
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

    private String displayPath(List<String> segments) {
        return segments.isEmpty() ? "/" : "/" + String.join("/", segments);
    }

    private String languageOf(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String ext = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "java" -> "java";
            case "py" -> "python";
            case "ts", "tsx" -> "typescript";
            case "js", "jsx", "mjs", "cjs" -> "javascript";
            case "json" -> "json";
            case "vue" -> "xml";
            case "html", "htm" -> "xml";
            case "css", "scss", "less" -> "css";
            case "sql" -> "sql";
            case "yml", "yaml" -> "yaml";
            case "xml" -> "xml";
            case "md", "markdown" -> "markdown";
            case "sh", "bash" -> "bash";
            case "go" -> "go";
            case "rs" -> "rust";
            case "c", "h" -> "c";
            case "cpp", "cc", "hpp" -> "cpp";
            case "php" -> "php";
            case "rb" -> "ruby";
            case "kt", "kts" -> "kotlin";
            case "cs" -> "csharp";
            case "toml", "ini", "conf", "properties" -> "ini";
            default -> "plaintext";
        };
    }
}
