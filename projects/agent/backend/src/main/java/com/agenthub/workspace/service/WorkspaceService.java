package com.agenthub.workspace.service;

import com.agenthub.attachment.storage.FileStorage;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.workspace.entity.WorkspaceNode;
import com.agenthub.workspace.mapper.WorkspaceNodeMapper;
import com.agenthub.workspace.vo.WorkspaceNodeVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 用户文件工作空间：每个用户一棵独立的文件树，文件实体存放在对象存储中。
 *
 * <p>节点路径 {@code path} 是全量路径（形如 {@code /a/b.txt}），用于递归删除与改名时
 * 批量修正下级节点；对象键只含节点标识，因此改名不涉及对象搬迁。</p>
 */
@Service
public class WorkspaceService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceService.class);

    private static final int NAME_MAX = 120;
    private static final int PATH_MAX = 800;
    private static final long MAX_FILE_SIZE = 32L * 1024 * 1024;
    private static final String ROOT_OBJECT_DIR = "workspace/";
    private static final Pattern INVALID_NAME = Pattern.compile("[\\\\/:*?\"<>|\\r\\n\\t]");

    private final WorkspaceNodeMapper nodeMapper;
    private final FileStorage fileStorage;

    public WorkspaceService(WorkspaceNodeMapper nodeMapper, FileStorage fileStorage) {
        this.nodeMapper = nodeMapper;
        this.fileStorage = fileStorage;
    }

    /* ---------------- 查询 ---------------- */

    public List<WorkspaceNodeVO> children(String userId, String parentId) {
        String pid = StringUtils.hasText(parentId) ? parentId.trim() : null;
        if (pid != null) {
            requireFolder(userId, pid);
        }
        return sortNodes(listByParent(userId, pid)).stream().map(WorkspaceNodeVO::of).toList();
    }

    /** 返回整棵树的扁平列表，前端按 parentId 自行组装层级 */
    public List<WorkspaceNodeVO> tree(String userId) {
        List<WorkspaceNode> nodes = nodeMapper.selectList(Wrappers.<WorkspaceNode>lambdaQuery()
                .eq(WorkspaceNode::getUserId, userId));
        return sortNodes(nodes).stream().map(WorkspaceNodeVO::of).toList();
    }

    /* ---------------- 写操作 ---------------- */

    public WorkspaceNodeVO createFolder(String userId, String parentId, String rawName) {
        WorkspaceNode parent = requireFolderOrNull(userId, parentId);
        String name = normalizeName(rawName);
        assertNameFree(userId, parent == null ? null : parent.getId(), name, null);

        WorkspaceNode node = new WorkspaceNode();
        node.setId(Ulid.generate());
        node.setUserId(userId);
        node.setParentId(parent == null ? null : parent.getId());
        node.setName(name);
        node.setPath(buildPath(parent, name));
        node.setNodeType(WorkspaceNode.TYPE_FOLDER);
        node.setSizeBytes(0L);
        node.setSource(WorkspaceNode.SOURCE_MANUAL);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        node.setCreatedAt(now);
        node.setUpdatedAt(now);
        nodeMapper.insert(node);
        return WorkspaceNodeVO.of(node);
    }

    public WorkspaceNodeVO upload(String userId, String parentId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请选择要上传的文件");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "单个文件不能超过 32MB");
        }
        WorkspaceNode parent = requireFolderOrNull(userId, parentId);
        String name = normalizeName(originalName(file.getOriginalFilename()));
        assertNameFree(userId, parent == null ? null : parent.getId(), name, null);

        String mimeType = resolveMime(file.getContentType(), name);
        WorkspaceNode node = new WorkspaceNode();
        node.setId(Ulid.generate());
        node.setUserId(userId);
        node.setParentId(parent == null ? null : parent.getId());
        node.setName(name);
        node.setPath(buildPath(parent, name));
        node.setNodeType(WorkspaceNode.TYPE_FILE);
        node.setMimeType(mimeType);
        node.setSizeBytes(file.getSize());
        node.setObjectKey(objectKey(userId, node.getId()));
        node.setSource(WorkspaceNode.SOURCE_UPLOAD);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        node.setCreatedAt(now);
        node.setUpdatedAt(now);

        try (InputStream in = file.getInputStream()) {
            fileStorage.store(in, node.getObjectKey());
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件保存失败，请稍后重试");
        }
        try {
            nodeMapper.insert(node);
        } catch (RuntimeException ex) {
            safeDeleteObject(node.getObjectKey());
            throw ex;
        }
        return WorkspaceNodeVO.of(node);
    }

    public WorkspaceNodeVO rename(String userId, String nodeId, String rawName) {
        WorkspaceNode node = requireNode(userId, nodeId);
        String name = normalizeName(rawName);
        if (name.equals(node.getName())) {
            return WorkspaceNodeVO.of(node);
        }
        assertNameFree(userId, node.getParentId(), name, node.getId());

        String oldPath = node.getPath();
        WorkspaceNode parent = node.getParentId() == null ? null : requireNode(userId, node.getParentId());
        String newPath = buildPath(parent, name);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        node.setName(name);
        node.setPath(newPath);
        node.setMimeType(WorkspaceNode.TYPE_FILE.equals(node.getNodeType())
                ? resolveMime(node.getMimeType(), name) : null);
        node.setUpdatedAt(now);
        nodeMapper.updateById(node);

        // 文件夹改名需要同步修正所有下级节点的全量路径
        if (WorkspaceNode.TYPE_FOLDER.equals(node.getNodeType())) {
            for (WorkspaceNode child : listDescendants(userId, oldPath)) {
                WorkspaceNode patch = new WorkspaceNode();
                patch.setId(child.getId());
                patch.setPath(newPath + child.getPath().substring(oldPath.length()));
                patch.setUpdatedAt(now);
                nodeMapper.updateById(patch);
            }
        }
        return WorkspaceNodeVO.of(node);
    }

    /**
     * 把文件或文件夹移动到另一个目录；targetParentId 为空表示根目录。
     *
     * <p>文件夹移动后需要同步修正所有下级节点的全量路径，改名与移动都不涉及对象存储搬迁。</p>
     */
    @Transactional
    public WorkspaceNodeVO move(String userId, String nodeId, String targetParentId) {
        WorkspaceNode node = requireNode(userId, nodeId);
        WorkspaceNode target = requireFolderOrNull(userId, targetParentId);
        String targetId = target == null ? null : target.getId();

        if (Objects.equals(node.getParentId(), targetId)) {
            return WorkspaceNodeVO.of(node);
        }
        if (target != null) {
            if (target.getId().equals(node.getId())) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "不能把文件夹移动到它自己");
            }
            if (WorkspaceNode.TYPE_FOLDER.equals(node.getNodeType())
                    && target.getPath().startsWith(node.getPath() + "/")) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "不能把文件夹移动到它自己的子目录");
            }
        }
        assertNameFree(userId, targetId, node.getName(), node.getId());

        String oldPath = node.getPath();
        String newPath = buildPath(target, node.getName());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);

        List<WorkspaceNode> descendants = WorkspaceNode.TYPE_FOLDER.equals(node.getNodeType())
                ? listDescendants(userId, oldPath)
                : List.of();
        for (WorkspaceNode child : descendants) {
            if (newPath.length() + child.getPath().length() - oldPath.length() > PATH_MAX) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "目录层级过深，请精简路径");
            }
        }

        node.setParentId(targetId);
        node.setPath(newPath);
        node.setUpdatedAt(now);
        // 移到根目录时 parentId 为 null，updateById 默认忽略 null 字段，必须显式 set
        nodeMapper.update(null, Wrappers.<WorkspaceNode>lambdaUpdate()
                .eq(WorkspaceNode::getId, node.getId())
                .set(WorkspaceNode::getParentId, targetId)
                .set(WorkspaceNode::getPath, newPath)
                .set(WorkspaceNode::getUpdatedAt, now));

        for (WorkspaceNode child : descendants) {
            WorkspaceNode patch = new WorkspaceNode();
            patch.setId(child.getId());
            patch.setPath(newPath + child.getPath().substring(oldPath.length()));
            patch.setUpdatedAt(now);
            nodeMapper.updateById(patch);
        }
        return WorkspaceNodeVO.of(node);
    }

    public void delete(String userId, String nodeId) {
        WorkspaceNode node = requireNode(userId, nodeId);
        List<WorkspaceNode> targets = new ArrayList<>();
        targets.add(node);
        targets.addAll(listDescendants(userId, node.getPath()));

        for (WorkspaceNode target : targets) {
            if (WorkspaceNode.TYPE_FILE.equals(target.getNodeType()) && target.getObjectKey() != null) {
                safeDeleteObject(target.getObjectKey());
            }
        }
        nodeMapper.deleteBatchIds(targets.stream().map(WorkspaceNode::getId).toList());
    }

    /* ---------------- 下载 ---------------- */

    public WorkspaceNode requireFile(String userId, String nodeId) {
        WorkspaceNode node = requireNode(userId, nodeId);
        if (!WorkspaceNode.TYPE_FILE.equals(node.getNodeType()) || node.getObjectKey() == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "该节点不是可下载的文件");
        }
        return node;
    }

    public InputStream openStream(WorkspaceNode node) {
        return fileStorage.open(node.getObjectKey());
    }

    /**
     * 把目录连同全部下级节点打包为 ZIP 写入响应流，供前端下载整个项目。
     *
     * <p>ZIP 内保留所选目录本身作为根，例如下载 {@code /uidemo/favorite-demo}
     * 会得到 {@code favorite-demo/src/...} 的目录结构。</p>
     */
    public void writeArchive(String userId, String folderId, OutputStream out) throws IOException {
        WorkspaceNode root = requireFolder(userId, folderId);
        List<WorkspaceNode> nodes = new ArrayList<>();
        nodes.add(root);
        nodes.addAll(listDescendants(userId, root.getPath()));
        nodes.sort(Comparator.comparing(WorkspaceNode::getPath));

        String rootPath = root.getPath();
        String parentPath = rootPath.substring(0, rootPath.lastIndexOf('/'));
        ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8);
        for (WorkspaceNode node : nodes) {
            String entryName = node.getPath().substring(parentPath.length() + 1);
            if (WorkspaceNode.TYPE_FOLDER.equals(node.getNodeType())) {
                zip.putNextEntry(new ZipEntry(entryName + "/"));
                zip.closeEntry();
                continue;
            }
            if (node.getObjectKey() == null) {
                continue;
            }
            zip.putNextEntry(new ZipEntry(entryName));
            try (InputStream in = fileStorage.open(node.getObjectKey())) {
                in.transferTo(zip);
            }
            zip.closeEntry();
        }
        zip.finish();
    }

    /**
     * 读取文件内容，超过上限直接拒绝，避免把超大文件塞进模型上下文。
     */
    public byte[] readBytes(WorkspaceNode node, int maxBytes) {
        try (InputStream in = fileStorage.open(node.getObjectKey())) {
            byte[] data = in.readNBytes(maxBytes + 1);
            if (data.length > maxBytes) {
                throw new BusinessException(ErrorCode.BAD_REQUEST,
                        "文件过大，最多读取 " + (maxBytes / 1024) + "KB");
            }
            return data;
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件读取失败，请稍后重试");
        }
    }

    /**
     * 读取文件前缀，超过上限时多读 1 字节用于判断是否被截断。
     */
    public byte[] readPrefix(WorkspaceNode node, int maxBytes) {
        try (InputStream in = fileStorage.open(node.getObjectKey())) {
            return in.readNBytes(maxBytes + 1);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件读取失败，请稍后重试");
        }
    }

    /**
     * 智能体写入文本文件：已存在同名文件则覆盖，不存在则新建。
     */
    public WorkspaceNodeVO writeTextFile(String userId, String parentId, String rawName,
                                         String content, String mimeType) {
        String name = normalizeName(rawName);
        String text = content == null ? "" : content;
        WorkspaceNode existing = findChild(userId, parentId, name);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        if (existing != null) {
            if (WorkspaceNode.TYPE_FOLDER.equals(existing.getNodeType())) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "同名文件夹已存在：" + name);
            }
            fileStorage.store(new java.io.ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    existing.getObjectKey());
            existing.setSizeBytes((long) text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
            existing.setMimeType(resolveMime(mimeType, name));
            existing.setContentHash(sha256(text));
            existing.setUpdatedAt(now);
            nodeMapper.updateById(existing);
            return WorkspaceNodeVO.of(existing);
        }

        WorkspaceNode parent = parentId == null ? null : requireFolder(userId, parentId);
        byte[] data = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        WorkspaceNode node = new WorkspaceNode();
        node.setId(Ulid.generate());
        node.setUserId(userId);
        node.setParentId(parentId);
        node.setName(name);
        node.setPath(buildPath(parent, name));
        node.setNodeType(WorkspaceNode.TYPE_FILE);
        node.setMimeType(resolveMime(mimeType, name));
        node.setSizeBytes((long) data.length);
        node.setObjectKey(objectKey(userId, node.getId()));
        node.setSource(WorkspaceNode.SOURCE_ASSISTANT);
        node.setContentHash(sha256(text));
        node.setCreatedAt(now);
        node.setUpdatedAt(now);
        fileStorage.store(new java.io.ByteArrayInputStream(data), node.getObjectKey());
        nodeMapper.insert(node);
        return WorkspaceNodeVO.of(node);
    }

    /** 按名称查找直属子节点，供智能体相对路径解析复用 */
    public WorkspaceNode findChildNode(String userId, String parentId, String name) {
        return findChild(userId, parentId, name);
    }

    /* ---------------- 会话自动产出 ---------------- */

    /**
     * 保存会话自动产出的代码片段：根目录「对话产出」下按会话标题建子目录，
     * 相同内容哈希已存在时直接跳过，避免重复生成刷屏。
     */
    public WorkspaceNodeVO saveGeneratedFile(String userId,
                                             String conversationId,
                                             String folderName,
                                             String fileName,
                                             String mimeType,
                                             byte[] data,
                                             String contentHash) {
        WorkspaceNode root = ensureFolder(userId, null, "对话产出");
        WorkspaceNode folder = ensureFolder(userId, root.getId(), folderName);
        if (contentHash != null) {
            Long exists = nodeMapper.selectCount(Wrappers.<WorkspaceNode>lambdaQuery()
                    .eq(WorkspaceNode::getUserId, userId)
                    .eq(WorkspaceNode::getParentId, folder.getId())
                    .eq(WorkspaceNode::getContentHash, contentHash));
            if (exists != null && exists > 0) {
                return null;
            }
        }

        String name = uniqueFileName(userId, folder.getId(), fileName);
        WorkspaceNode node = new WorkspaceNode();
        node.setId(Ulid.generate());
        node.setUserId(userId);
        node.setParentId(folder.getId());
        node.setName(name);
        node.setPath(buildPath(folder, name));
        node.setNodeType(WorkspaceNode.TYPE_FILE);
        node.setMimeType(mimeType);
        node.setSizeBytes((long) data.length);
        node.setObjectKey(objectKey(userId, node.getId()));
        node.setSource(WorkspaceNode.SOURCE_ASSISTANT);
        node.setConversationId(conversationId);
        node.setContentHash(contentHash);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        node.setCreatedAt(now);
        node.setUpdatedAt(now);

        fileStorage.store(new java.io.ByteArrayInputStream(data), node.getObjectKey());
        nodeMapper.insert(node);
        return WorkspaceNodeVO.of(node);
    }

    /* ---------------- 内部工具 ---------------- */

    /** 按名称确保目录存在（不存在则创建），供智能体写文件时补齐中间目录 */
    public WorkspaceNode ensureFolder(String userId, String parentId, String rawName) {
        String name = normalizeName(rawName);
        WorkspaceNode existing = findChild(userId, parentId, name);
        if (existing != null) {
            if (!WorkspaceNode.TYPE_FOLDER.equals(existing.getNodeType())) {
                throw new BusinessException(ErrorCode.BAD_REQUEST, "同名文件已存在：" + name);
            }
            return existing;
        }
        WorkspaceNode parent = parentId == null ? null : requireNode(userId, parentId);
        WorkspaceNode node = new WorkspaceNode();
        node.setId(Ulid.generate());
        node.setUserId(userId);
        node.setParentId(parentId);
        node.setName(name);
        node.setPath(buildPath(parent, name));
        node.setNodeType(WorkspaceNode.TYPE_FOLDER);
        node.setSizeBytes(0L);
        node.setSource(WorkspaceNode.SOURCE_MANUAL);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        node.setCreatedAt(now);
        node.setUpdatedAt(now);
        nodeMapper.insert(node);
        return node;
    }

    private WorkspaceNode findChild(String userId, String parentId, String name) {
        var query = Wrappers.<WorkspaceNode>lambdaQuery()
                .eq(WorkspaceNode::getUserId, userId)
                .eq(WorkspaceNode::getName, name);
        if (parentId == null) {
            query.isNull(WorkspaceNode::getParentId);
        } else {
            query.eq(WorkspaceNode::getParentId, parentId);
        }
        return nodeMapper.selectOne(query.last("LIMIT 1"));
    }

    private String uniqueFileName(String userId, String parentId, String fileName) {
        String candidate = fileName;
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        int index = 2;
        while (findChild(userId, parentId, candidate) != null) {
            candidate = base + "-" + index + ext;
            index++;
            if (index > 999) {
                candidate = base + "-" + Ulid.generate().substring(20) + ext;
                break;
            }
        }
        return candidate;
    }

    private List<WorkspaceNode> listByParent(String userId, String parentId) {
        var query = Wrappers.<WorkspaceNode>lambdaQuery().eq(WorkspaceNode::getUserId, userId);
        if (parentId == null) {
            query.isNull(WorkspaceNode::getParentId);
        } else {
            query.eq(WorkspaceNode::getParentId, parentId);
        }
        return nodeMapper.selectList(query);
    }

    private List<WorkspaceNode> listDescendants(String userId, String folderPath) {
        String prefix = folderPath + "/";
        return nodeMapper.selectList(Wrappers.<WorkspaceNode>lambdaQuery()
                        .eq(WorkspaceNode::getUserId, userId))
                .stream()
                .filter(node -> node.getPath() != null && node.getPath().startsWith(prefix))
                .toList();
    }

    private List<WorkspaceNode> sortNodes(List<WorkspaceNode> nodes) {
        List<WorkspaceNode> sorted = new ArrayList<>(nodes);
        sorted.sort(Comparator
                .comparing((WorkspaceNode node) -> WorkspaceNode.TYPE_FOLDER.equals(node.getNodeType()) ? 0 : 1)
                .thenComparing(WorkspaceNode::getName, String.CASE_INSENSITIVE_ORDER));
        return sorted;
    }

    /** 校验节点归属并返回，供智能体工具做根目录校验 */
    public WorkspaceNode requireNode(String userId, String nodeId) {
        if (!StringUtils.hasText(nodeId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "缺少节点标识");
        }
        WorkspaceNode node = nodeMapper.selectOne(Wrappers.<WorkspaceNode>lambdaQuery()
                .eq(WorkspaceNode::getId, nodeId.trim())
                .eq(WorkspaceNode::getUserId, userId));
        if (node == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文件或文件夹不存在");
        }
        return node;
    }

    public WorkspaceNode requireFolder(String userId, String folderId) {
        WorkspaceNode node = requireNode(userId, folderId);
        if (!WorkspaceNode.TYPE_FOLDER.equals(node.getNodeType())) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "目标不是文件夹");
        }
        return node;
    }

    private WorkspaceNode requireFolderOrNull(String userId, String folderId) {
        return StringUtils.hasText(folderId) ? requireFolder(userId, folderId) : null;
    }

    private void assertNameFree(String userId, String parentId, String name, String excludeId) {
        WorkspaceNode existing = findChild(userId, parentId, name);
        if (existing != null && !existing.getId().equals(excludeId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "同级目录下已存在同名文件或文件夹");
        }
    }

    private String normalizeName(String rawName) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "名称不能为空");
        }
        if (".".equals(name) || "..".equals(name)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "名称不合法");
        }
        if (INVALID_NAME.matcher(name).find()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "名称不能包含 / \\ : * ? \" < > | 等字符");
        }
        if (name.length() > NAME_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "名称不能超过 " + NAME_MAX + " 个字符");
        }
        return name;
    }

    private String buildPath(WorkspaceNode parent, String name) {
        String path = (parent == null ? "" : parent.getPath()) + "/" + name;
        if (path.length() > PATH_MAX) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "目录层级过深，请精简路径");
        }
        return path;
    }

    private String objectKey(String userId, String nodeId) {
        return ROOT_OBJECT_DIR + userId + "/" + nodeId;
    }

    private String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    /** 从浏览器文件名中剥离路径部分，只保留最后一段 */
    private String originalName(String original) {
        String name = original == null ? "" : original.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return name;
    }

    private String resolveMime(String contentType, String fileName) {
        int dot = fileName.lastIndexOf('.');
        String ext = dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        String mime = StringUtils.hasText(contentType) && !"application/octet-stream".equals(contentType)
                ? contentType
                : switch (ext) {
                    case "png" -> "image/png";
                    case "jpg", "jpeg" -> "image/jpeg";
                    case "gif" -> "image/gif";
                    case "webp" -> "image/webp";
                    case "svg" -> "image/svg+xml";
                    case "pdf" -> "application/pdf";
                    case "md" -> "text/markdown";
                    case "json" -> "application/json";
                    case "html", "htm" -> "text/html";
                    case "css" -> "text/css";
                    case "js" -> "text/javascript";
                    case "ts" -> "text/typescript";
                    case "java" -> "text/x-java-source";
                    case "py" -> "text/x-python";
                    case "xml" -> "application/xml";
                    case "zip" -> "application/zip";
                    default -> "text/plain";
                };
        return mime.length() > 128 ? mime.substring(0, 128).toLowerCase(Locale.ROOT) : mime.toLowerCase(Locale.ROOT);
    }

    private void safeDeleteObject(String objectKey) {
        try {
            fileStorage.delete(objectKey);
        } catch (RuntimeException ex) {
            log.warn("工作空间对象删除失败 key={}", objectKey, ex);
        }
    }
}
