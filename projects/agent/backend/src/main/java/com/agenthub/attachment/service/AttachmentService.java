package com.agenthub.attachment.service;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.entity.KnowledgeBase;
import com.agenthub.attachment.mapper.DocumentMapper;
import com.agenthub.attachment.mapper.KnowledgeBaseMapper;
import com.agenthub.attachment.storage.FileStorage;
import com.agenthub.attachment.vo.AttachmentVO;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 对话附件：上传到 {@code kind=temp} 的隐藏知识库，24 小时后清理，契约见 05 §12.2。
 *
 * <p>附件以 {@code document} 记录存在，{@code docId} 即发送消息时的 {@code attachments}。
 * 真实的解析、切片与向量化由 Python 智能面完成；未接入前（{@code agent.mock-enabled=true}）
 * 上传成功后直接置为 {@code ready}，保证链路可联调。</p>
 */
@Service
public class AttachmentService {

    private static final Logger log = LoggerFactory.getLogger(AttachmentService.class);

    /** 附件保留时长，契约固定 24 小时 */
    public static final Duration TEMP_TTL = Duration.ofHours(24);

    private static final String TEMP_KB_NAME = "临时附件";
    private static final String TEMP_KB_DESCRIPTION = "对话附件临时知识库，24 小时自动清理";
    private static final String EMBEDDING_MODEL = "BAAI/bge-m3";
    private static final int NAME_MAX = 255;

    private final DocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final FileStorage fileStorage;
    private final AppProperties properties;

    public AttachmentService(DocumentMapper documentMapper,
                             KnowledgeBaseMapper knowledgeBaseMapper,
                             FileStorage fileStorage,
                             AppProperties properties) {
        this.documentMapper = documentMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.fileStorage = fileStorage;
        this.properties = properties;
    }

    public AttachmentVO upload(String userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "请选择要上传的文件");
        }
        String name = safeName(file.getOriginalFilename());
        String ext = AttachmentPolicy.requireExtension(name, properties.limits().allowedFileTypes());
        AttachmentPolicy.requireSize(file.getSize(), properties.limits().maxUploadMb());

        KnowledgeBase kb = getOrCreateTempKb(userId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        String docId = Ulid.generate();
        String relativePath = "attachments/" + userId + "/" + docId + "." + ext;
        String sha256 = writeAndDigest(file, relativePath);

        // 同一临时库内 24 小时内相同内容复用，避免重复占用存储
        Document existing = documentMapper.selectOne(Wrappers.<Document>lambdaQuery()
                .eq(Document::getKbId, kb.getId())
                .eq(Document::getSha256, sha256)
                .ge(Document::getCreatedAt, now.minus(TEMP_TTL))
                .orderByDesc(Document::getCreatedAt)
                .last("LIMIT 1"));
        if (existing != null) {
            fileStorage.delete(relativePath);
            return toVo(existing);
        }

        Document document = new Document();
        document.setId(docId);
        document.setKbId(kb.getId());
        document.setOwnerId(userId);
        document.setName(name);
        document.setExt(ext);
        document.setMime(resolveMime(file.getContentType(), ext));
        document.setSizeBytes(file.getSize());
        document.setSha256(sha256);
        document.setStoragePath(relativePath);
        document.setPageCount(0);
        document.setStatus(Document.STATUS_PENDING);
        document.setIndexVersion(kb.getIndexVersion() == null ? 0 : kb.getIndexVersion());
        document.setCreatedAt(now);
        document.setUpdatedAt(now);
        document.setDeleted(0);

        if (properties.agent().mockEnabled()) {
            // 未接入 Python 时没有解析任务，直接标记就绪，避免附件永远停留在 pending
            document.setStatus(Document.STATUS_READY);
            document.setParsedAt(now);
        }

        try {
            documentMapper.insert(document);
        } catch (RuntimeException ex) {
            fileStorage.delete(relativePath);
            throw ex;
        }
        if (Document.STATUS_READY.equals(document.getStatus())) {
            knowledgeBaseMapper.update(null, Wrappers.<KnowledgeBase>lambdaUpdate()
                    .setSql("doc_count = doc_count + 1")
                    .eq(KnowledgeBase::getId, kb.getId()));
        }
        log.info("附件已上传 userId={} docId={} name={} size={} status={}",
                userId, docId, name, file.getSize(), document.getStatus());
        return toVo(document);
    }

    /**
     * 发送消息前校验附件：必须属于当前用户、位于临时库、未过期且已就绪。
     *
     * @return 去重后的文档标识，顺序与入参一致
     */
    public List<String> resolveReady(String userId, List<String> docIds) {
        List<String> ids = normalizeIds(docIds);
        AttachmentPolicy.requireCount(ids.size());
        if (ids.isEmpty()) {
            return List.of();
        }

        LocalDateTime cutoff = LocalDateTime.now(ZoneOffset.UTC).minus(TEMP_TTL);
        Map<String, Document> byId = documentMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(Document::getId, Function.identity()));
        List<String> kbIds = byId.values().stream().map(Document::getKbId).distinct().toList();
        Set<String> tempKbIds = kbIds.isEmpty()
                ? Set.of()
                : knowledgeBaseMapper.selectBatchIds(kbIds).stream()
                        .filter(kb -> KnowledgeBase.KIND_TEMP.equals(kb.getKind())
                                && userId.equals(kb.getOwnerId()))
                        .map(KnowledgeBase::getId)
                        .collect(Collectors.toSet());

        List<String> ready = new ArrayList<>(ids.size());
        for (String id : ids) {
            Document document = byId.get(id);
            if (document == null
                    || !userId.equals(document.getOwnerId())
                    || !tempKbIds.contains(document.getKbId())
                    || document.getCreatedAt() == null
                    || document.getCreatedAt().isBefore(cutoff)) {
                throw new BusinessException(ErrorCode.RESOURCE_NOT_READY, "附件不存在或已过期，请重新上传");
            }
            if (!Document.STATUS_READY.equals(document.getStatus())) {
                throw new BusinessException(ErrorCode.RESOURCE_NOT_READY);
            }
            ready.add(id);
        }
        return ready;
    }

    /**
     * 清理过期的临时附件：删除文件并软删文档记录，回填知识库就绪文档数。
     *
     * @return 清理数量
     */
    public int cleanupExpired() {
        List<String> tempKbIds = knowledgeBaseMapper.selectList(Wrappers.<KnowledgeBase>lambdaQuery()
                        .eq(KnowledgeBase::getKind, KnowledgeBase.KIND_TEMP))
                .stream()
                .map(KnowledgeBase::getId)
                .toList();
        if (tempKbIds.isEmpty()) {
            return 0;
        }
        LocalDateTime cutoff = LocalDateTime.now(ZoneOffset.UTC).minus(TEMP_TTL);
        List<Document> expired = documentMapper.selectList(Wrappers.<Document>lambdaQuery()
                .in(Document::getKbId, tempKbIds)
                .lt(Document::getCreatedAt, cutoff));
        if (expired.isEmpty()) {
            return 0;
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        for (Document document : expired) {
            fileStorage.delete(document.getStoragePath());
        }
        documentMapper.update(null, Wrappers.<Document>lambdaUpdate()
                .set(Document::getDeleted, 1)
                .set(Document::getDeletedAt, now)
                .in(Document::getId, expired.stream().map(Document::getId).toList()));

        expired.stream().map(Document::getKbId).distinct().forEach(kbId -> {
            long ready = documentMapper.selectCount(Wrappers.<Document>lambdaQuery()
                    .eq(Document::getKbId, kbId)
                    .eq(Document::getStatus, Document.STATUS_READY));
            knowledgeBaseMapper.update(null, Wrappers.<KnowledgeBase>lambdaUpdate()
                    .set(KnowledgeBase::getDocCount, (int) ready)
                    .eq(KnowledgeBase::getId, kbId));
        });
        log.info("临时附件清理完成 count={}", expired.size());
        return expired.size();
    }

    private KnowledgeBase getOrCreateTempKb(String userId) {
        KnowledgeBase existing = knowledgeBaseMapper.selectOne(Wrappers.<KnowledgeBase>lambdaQuery()
                .eq(KnowledgeBase::getOwnerId, userId)
                .eq(KnowledgeBase::getKind, KnowledgeBase.KIND_TEMP)
                .orderByAsc(KnowledgeBase::getCreatedAt)
                .last("LIMIT 1"));
        if (existing != null) {
            return existing;
        }
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(Ulid.generate());
        kb.setOwnerId(userId);
        kb.setName(TEMP_KB_NAME);
        kb.setDescription(TEMP_KB_DESCRIPTION);
        kb.setVisibility("private");
        kb.setKind(KnowledgeBase.KIND_TEMP);
        kb.setEmbeddingModel(EMBEDDING_MODEL);
        kb.setIndexVersion(0);
        kb.setStatus("active");
        kb.setDocCount(0);
        kb.setChunkCount(0);
        kb.setVersion(0);
        kb.setCreatedAt(now);
        kb.setUpdatedAt(now);
        kb.setDeleted(0);
        knowledgeBaseMapper.insert(kb);
        return kb;
    }

    private String writeAndDigest(MultipartFile file, String relativePath) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
        try (InputStream in = new DigestInputStream(file.getInputStream(), digest)) {
            fileStorage.store(in, relativePath);
        } catch (IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "文件读取失败，请重试");
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private AttachmentVO toVo(Document document) {
        LocalDateTime created = document.getCreatedAt() == null
                ? LocalDateTime.now(ZoneOffset.UTC)
                : document.getCreatedAt();
        long expiresAt = created.plus(TEMP_TTL).toInstant(ZoneOffset.UTC).toEpochMilli();
        return new AttachmentVO(document.getId(), document.getKbId(), document.getName(),
                document.getStatus(), expiresAt);
    }

    private List<String> normalizeIds(List<String> docIds) {
        if (docIds == null) {
            return List.of();
        }
        return docIds.stream()
                .map(id -> id == null ? "" : id.trim())
                .filter(StringUtils::hasText)
                .distinct()
                .toList();
    }

    private String safeName(String original) {
        String name = StringUtils.hasText(original) ? original.trim() : "未命名文件";
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return name.length() > NAME_MAX ? name.substring(name.length() - NAME_MAX) : name;
    }

    private String resolveMime(String contentType, String ext) {
        String mime = StringUtils.hasText(contentType)
                ? contentType
                : switch (ext) {
                    case "pdf" -> "application/pdf";
                    case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
                    case "md" -> "text/markdown";
                    default -> "text/plain";
                };
        return mime.length() > 128 ? mime.substring(0, 128).toLowerCase(Locale.ROOT) : mime;
    }
}
