package com.agenthub.knowledge.service;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.entity.KnowledgeBase;
import com.agenthub.attachment.mapper.DocumentMapper;
import com.agenthub.attachment.mapper.KnowledgeBaseMapper;
import com.agenthub.attachment.storage.FileStorage;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.knowledge.entity.ChunkMeta;
import com.agenthub.knowledge.entity.IngestTask;
import com.agenthub.knowledge.mapper.ChunkMetaMapper;
import com.agenthub.knowledge.mapper.IngestTaskMapper;
import com.agenthub.knowledge.vo.ChunkDetailVO;
import com.agenthub.knowledge.vo.ChunkVO;
import com.agenthub.knowledge.vo.DocumentVO;
import com.agenthub.knowledge.vo.RetryVO;
import com.agenthub.knowledge.vo.UploadItemVO;
import com.agenthub.knowledge.vo.UploadResultVO;
import com.agenthub.tool.entity.AuditLog;
import com.agenthub.tool.service.AuditLogService;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 知识库文档：上传、列表、详情、下载、删除、重试、切片预览与启停，契约见 05 §12.3 K-06~K-13。
 *
 * <p>上传成功后创建 {@code ingest_task}，状态由 {@link IngestService} 投影回文档；
 * {@code kind=temp} 的附件库不对外暴露文档管理接口。</p>
 */
@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    public static final int MAX_UPLOAD_FILES = 5;
    private static final int TOTAL_UPLOAD_MB = 100;
    private static final int PAGE_SIZE_MAX = 100;
    private static final int CHUNK_PAGE_SIZE_MAX = 200;
    private static final int NAME_MAX = 255;

    private final DocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final ChunkMetaMapper chunkMetaMapper;
    private final IngestTaskMapper ingestTaskMapper;
    private final KnowledgeBaseService knowledgeBaseService;
    private final IngestService ingestService;
    private final FileStorage fileStorage;
    private final AppProperties properties;
    private final AuditLogService auditLogService;

    public DocumentService(DocumentMapper documentMapper,
                           KnowledgeBaseMapper knowledgeBaseMapper,
                           ChunkMetaMapper chunkMetaMapper,
                           IngestTaskMapper ingestTaskMapper,
                           KnowledgeBaseService knowledgeBaseService,
                           IngestService ingestService,
                           FileStorage fileStorage,
                           AppProperties properties,
                           AuditLogService auditLogService) {
        this.documentMapper = documentMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.chunkMetaMapper = chunkMetaMapper;
        this.ingestTaskMapper = ingestTaskMapper;
        this.knowledgeBaseService = knowledgeBaseService;
        this.ingestService = ingestService;
        this.fileStorage = fileStorage;
        this.properties = properties;
        this.auditLogService = auditLogService;
    }

    /** 下载流，控制器负责写出与 Content-Disposition */
    public record DownloadFile(String name, String mime, long size, InputStream stream) {
    }

    public PageResult<DocumentVO> list(String userId, String kbId, String status, String keyword,
                                       int page, int size) {
        knowledgeBaseService.requireVisible(userId, kbId);
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);

        var query = Wrappers.<Document>lambdaQuery()
                .eq(Document::getKbId, kbId)
                .eq(StringUtils.hasText(status), Document::getStatus, status)
                .likeRight(StringUtils.hasText(keyword), Document::getName, keyword)
                .orderByDesc(Document::getCreatedAt);
        long total = documentMapper.selectCount(query);
        List<Document> rows = documentMapper.selectList(query
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        Map<String, Integer> chunkCounts = childChunkCounts(rows.stream().map(Document::getId).toList());
        Map<String, Integer> progressMap = latestProgress(rows.stream().map(Document::getId).toList());
        List<DocumentVO> items = rows.stream()
                .map(document -> toVo(document, chunkCounts.getOrDefault(document.getId(), 0),
                        progressMap.getOrDefault(document.getId(), 0)))
                .toList();
        return new PageResult<>(items, total, currentPage, pageSize);
    }

    /** 批量取每个文档最新入库任务的进度，避免逐行查询 */
    private Map<String, Integer> latestProgress(List<String> docIds) {
        if (docIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> progress = new HashMap<>();
        ingestTaskMapper.selectList(Wrappers.<IngestTask>lambdaQuery()
                        .in(IngestTask::getDocId, docIds)
                        .orderByDesc(IngestTask::getCreatedAt))
                .forEach(task -> progress.putIfAbsent(task.getDocId(),
                        task.getProgress() == null ? 0 : task.getProgress()));
        return progress;
    }

    /** 批量统计子块数，避免逐行查询 */
    private Map<String, Integer> childChunkCounts(List<String> docIds) {
        if (docIds.isEmpty()) {
            return Map.of();
        }
        return chunkMetaMapper.selectMaps(new QueryWrapper<ChunkMeta>()
                        .select("doc_id", "COUNT(*) AS cnt")
                        .in("doc_id", docIds)
                        .eq("level", ChunkMeta.LEVEL_CHILD)
                        .groupBy("doc_id"))
                .stream()
                .collect(Collectors.toMap(row -> String.valueOf(row.get("doc_id")),
                        row -> ((Number) row.get("cnt")).intValue(), (a, b) -> a));
    }

    /**
     * 批量上传：单个文件失败不影响其他文件，重复文件返回已有 {@code docId} 并标记 {@code duplicate}。
     */
    public UploadResultVO upload(String userId, String role, String kbId, List<MultipartFile> files,
                                 boolean ocr) {
        KnowledgeBase kb = knowledgeBaseService.requireWritable(userId, role, kbId);
        if (files == null || files.isEmpty()) {
            throw new BusinessException(ErrorCode.DOC_UPLOAD_LIMIT, "请选择要上传的文件");
        }
        if (files.size() > MAX_UPLOAD_FILES) {
            throw new BusinessException(ErrorCode.DOC_UPLOAD_LIMIT);
        }
        long totalBytes = files.stream().mapToLong(MultipartFile::getSize).sum();
        if (totalBytes > (long) TOTAL_UPLOAD_MB * 1024 * 1024) {
            throw new BusinessException(ErrorCode.DOC_TOO_LARGE, "单次上传总大小不能超过 " + TOTAL_UPLOAD_MB + "MB");
        }

        List<UploadItemVO> items = new ArrayList<>(files.size());
        int accepted = 0;
        int rejected = 0;
        for (MultipartFile file : files) {
            String fileName = safeName(file == null ? null : file.getOriginalFilename());
            try {
                UploadItemVO item = acceptOne(userId, kb, fileName, file, ocr);
                if (item.duplicate()) {
                    rejected++;
                } else {
                    accepted++;
                }
                items.add(item);
            } catch (BusinessException ex) {
                rejected++;
                items.add(new UploadItemVO(fileName, null, "rejected", false,
                        String.valueOf(ex.getErrorCode().getCode()), ex.getMessage()));
            }
        }
        log.info("文档上传 kbId={} userId={} accepted={} rejected={}", kbId, userId, accepted, rejected);
        auditLogService.record(userId, AuditLog.ACTION_DOC_UPLOAD, "knowledge_base", kbId,
                Map.of("kbName", kb.getName(), "accepted", accepted, "rejected", rejected), true);
        return new UploadResultVO(items, accepted, rejected);
    }

    private UploadItemVO acceptOne(String userId, KnowledgeBase kb, String fileName, MultipartFile file,
                                   boolean ocr) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ErrorCode.DOC_EMPTY, "文档内容为空");
        }
        String ext = requireExtension(fileName);
        long maxBytes = (long) properties.limits().maxUploadMb() * 1024 * 1024;
        if (file.getSize() > maxBytes) {
            throw new BusinessException(ErrorCode.DOC_TOO_LARGE);
        }

        String docId = Ulid.generate();
        String relativePath = "documents/" + kb.getId() + "/" + docId + "." + ext;
        String sha256 = writeAndDigest(file, relativePath);

        Document existing = documentMapper.selectOne(Wrappers.<Document>lambdaQuery()
                .eq(Document::getKbId, kb.getId())
                .eq(Document::getSha256, sha256)
                .orderByDesc(Document::getCreatedAt)
                .last("LIMIT 1"));
        if (existing != null) {
            fileStorage.delete(relativePath);
            return new UploadItemVO(fileName, existing.getId(), existing.getStatus(), true,
                    String.valueOf(ErrorCode.DOC_DUPLICATE.getCode()), ErrorCode.DOC_DUPLICATE.getMessage());
        }

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        Document document = new Document();
        document.setId(docId);
        document.setKbId(kb.getId());
        document.setOwnerId(userId);
        document.setName(fileName);
        document.setExt(ext);
        document.setMime(resolveMime(file.getContentType(), ext));
        document.setSizeBytes(file.getSize());
        document.setSha256(sha256);
        document.setStoragePath(relativePath);
        document.setPageCount(0);
        document.setOcrFlag(ocr && "pdf".equals(ext) ? 1 : 0);
        document.setStatus(Document.STATUS_PENDING);
        document.setIndexVersion(kb.getIndexVersion() == null ? 0 : kb.getIndexVersion());
        document.setCreatedAt(now);
        document.setUpdatedAt(now);
        document.setDeleted(0);
        try {
            documentMapper.insert(document);
        } catch (RuntimeException ex) {
            fileStorage.delete(relativePath);
            throw ex;
        }
        ingestService.createTask(document, document.getIndexVersion(), null);
        return new UploadItemVO(fileName, docId, Document.STATUS_PENDING, false, null, null);
    }

    public DocumentVO detail(String userId, String role, String docId) {
        Document document = requireReadable(userId, role, docId);
        long chunkCount = chunkMetaMapper.selectCount(Wrappers.<ChunkMeta>lambdaQuery()
                .eq(ChunkMeta::getDocId, docId)
                .eq(ChunkMeta::getLevel, ChunkMeta.LEVEL_CHILD));
        return toVo(document, (int) chunkCount,
                latestProgress(List.of(docId)).getOrDefault(docId, 0));
    }

    public DownloadFile download(String userId, String role, String docId) {
        Document document = requireReadable(userId, role, docId);
        return new DownloadFile(document.getName(),
                StringUtils.hasText(document.getMime()) ? document.getMime() : "application/octet-stream",
                document.getSizeBytes() == null ? 0L : document.getSizeBytes(),
                fileStorage.open(document.getStoragePath()));
    }

    public void delete(String userId, String role, String docId) {
        Document document = requireReadable(userId, role, docId);
        knowledgeBaseService.requireWritable(userId, role, document.getKbId());
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        documentMapper.update(null, Wrappers.<Document>lambdaUpdate()
                .set(Document::getDeleted, 1)
                .set(Document::getDeletedAt, now)
                .set(Document::getStatus, Document.STATUS_DELETED)
                .set(Document::getUpdatedAt, now)
                .eq(Document::getId, docId));
        ingestService.cancelForDocument(docId);
        ingestService.purgeChunks(docId);
        fileStorage.delete(document.getStoragePath());
        ingestService.refreshCounts(document.getKbId());
        log.info("文档删除 docId={} kbId={} userId={}", docId, document.getKbId(), userId);
        auditLogService.record(userId, AuditLog.ACTION_DOC_DELETE, "document", docId,
                Map.of("name", document.getName(), "kbId", document.getKbId()), true);
    }

    public RetryVO retry(String userId, String role, String docId, boolean ocr) {
        Document document = requireReadable(userId, role, docId);
        knowledgeBaseService.requireWritable(userId, role, document.getKbId());
        if (!Document.STATUS_FAILED.equals(document.getStatus())) {
            throw new BusinessException(ErrorCode.DOC_STATE_INVALID, "仅失败状态的文档可以重试");
        }
        if (ocr && "pdf".equalsIgnoreCase(document.getExt())) {
            document.setOcrFlag(1);
            documentMapper.update(null, Wrappers.<Document>lambdaUpdate()
                    .set(Document::getOcrFlag, 1)
                    .eq(Document::getId, docId));
        }
        auditLogService.record(userId, AuditLog.ACTION_DOC_RETRY, "document", docId,
                Map.of("name", document.getName(), "ocr", ocr), true);
        return ingestService.retry(document);
    }

    public PageResult<ChunkVO> chunks(String userId, String role, String docId,
                                      Integer level, Boolean enabled, int page, int size) {
        requireReadable(userId, role, docId);
        int chunkLevel = level == null ? ChunkMeta.LEVEL_CHILD : level;
        if (chunkLevel != ChunkMeta.LEVEL_PARENT && chunkLevel != ChunkMeta.LEVEL_CHILD) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "level 仅支持 0 或 1");
        }
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), CHUNK_PAGE_SIZE_MAX);

        var query = Wrappers.<ChunkMeta>lambdaQuery()
                .eq(ChunkMeta::getDocId, docId)
                .eq(ChunkMeta::getLevel, chunkLevel)
                .eq(enabled != null, ChunkMeta::getEnabled, Boolean.TRUE.equals(enabled) ? 1 : 0)
                .orderByAsc(ChunkMeta::getSeq);
        long total = chunkMetaMapper.selectCount(query);
        List<ChunkVO> items = chunkMetaMapper.selectList(query
                        .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize))
                .stream()
                .map(this::toVo)
                .toList();
        return new PageResult<>(items, total, currentPage, pageSize);
    }

    /**
     * 引用角标定位：按 chunkId 返回切片原文、所属文档与前后同级切片。
     *
     * <p>临时附件库的切片只对所属用户可见；越权与不存在统一按 30008 处理，避免探测切片是否存在。</p>
     */
    public ChunkDetailVO chunkDetail(String userId, String role, String chunkId) {
        ChunkMeta chunk = chunkMetaMapper.selectById(chunkId);
        if (chunk == null) {
            throw new BusinessException(ErrorCode.CHUNK_NOT_FOUND);
        }
        KnowledgeBase kb = knowledgeBaseMapper.selectById(chunk.getKbId());
        if (kb == null || KnowledgeBase.STATUS_DELETED.equals(kb.getStatus())) {
            throw new BusinessException(ErrorCode.CHUNK_NOT_FOUND);
        }
        Document document = documentMapper.selectById(chunk.getDocId());
        boolean owner = userId.equals(kb.getOwnerId())
                || (document != null && userId.equals(document.getOwnerId()));
        boolean isPublic = KnowledgeBase.VISIBILITY_PUBLIC.equals(kb.getVisibility());
        if (!owner && !isPublic && !knowledgeBaseService.isAdmin(role)) {
            throw new BusinessException(ErrorCode.CHUNK_NOT_FOUND);
        }

        ChunkMeta parent = StringUtils.hasText(chunk.getParentId())
                && !chunk.getParentId().equals(chunk.getChunkId())
                ? chunkMetaMapper.selectById(chunk.getParentId())
                : null;
        return new ChunkDetailVO(
                chunk.getChunkId(),
                chunk.getDocId(),
                document == null ? null : document.getName(),
                chunk.getKbId(),
                kb.getName(),
                chunk.getLevel() == null ? ChunkMeta.LEVEL_CHILD : chunk.getLevel(),
                chunk.getSeq() == null ? 0 : chunk.getSeq(),
                chunk.getContent(),
                chunk.getTokenCount() == null ? 0 : chunk.getTokenCount(),
                chunk.getPageStart(),
                chunk.getPageEnd(),
                chunk.getHeadingPath(),
                chunk.getEnabled() != null && chunk.getEnabled() == 1,
                parent == null ? null : toVo(parent),
                sibling(chunk, -1),
                sibling(chunk, 1));
    }

    private ChunkVO sibling(ChunkMeta chunk, int offset) {
        if (chunk.getSeq() == null) {
            return null;
        }
        int seq = chunk.getSeq() + offset;
        if (seq < 0) {
            return null;
        }
        ChunkMeta row = chunkMetaMapper.selectOne(Wrappers.<ChunkMeta>lambdaQuery()
                .eq(ChunkMeta::getDocId, chunk.getDocId())
                .eq(ChunkMeta::getLevel, chunk.getLevel())
                .eq(ChunkMeta::getSeq, seq)
                .last("LIMIT 1"));
        return row == null ? null : toVo(row);
    }

    public ChunkVO toggleChunk(String userId, String role, String chunkId, boolean enabled) {
        ChunkMeta chunk = chunkMetaMapper.selectById(chunkId);
        if (chunk == null) {
            throw new BusinessException(ErrorCode.CHUNK_NOT_FOUND);
        }
        knowledgeBaseService.requireWritable(userId, role, chunk.getKbId());
        chunk.setEnabled(enabled ? 1 : 0);
        chunk.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        chunkMetaMapper.updateById(chunk);
        return toVo(chunk);
    }

    /** 可见性：文档所属知识库对当前用户可见；附件临时库不通过文档接口暴露 */
    private Document requireReadable(String userId, String role, String docId) {
        Document document = documentMapper.selectById(docId);
        if (document == null) {
            throw new BusinessException(ErrorCode.DOC_NOT_FOUND);
        }
        KnowledgeBase kb = knowledgeBaseMapper.selectById(document.getKbId());
        if (kb == null
                || KnowledgeBase.KIND_TEMP.equals(kb.getKind())
                || KnowledgeBase.STATUS_DELETED.equals(kb.getStatus())) {
            throw new BusinessException(ErrorCode.DOC_NOT_FOUND);
        }
        boolean owner = userId.equals(kb.getOwnerId()) || userId.equals(document.getOwnerId());
        boolean isPublic = KnowledgeBase.VISIBILITY_PUBLIC.equals(kb.getVisibility());
        if (!owner && !isPublic && !knowledgeBaseService.isAdmin(role)) {
            throw new BusinessException(ErrorCode.DOC_NOT_FOUND);
        }
        return document;
    }

    private DocumentVO toVo(Document document, int chunkCount, int progress) {
        return new DocumentVO(document.getId(), document.getKbId(), document.getName(), document.getExt(),
                document.getMime(), document.getSizeBytes() == null ? 0L : document.getSizeBytes(),
                document.getStatus(), document.getErrorCode(), document.getErrorMessage(),
                document.getPageCount() == null ? 0 : document.getPageCount(), chunkCount,
                document.getOcrFlag() != null && document.getOcrFlag() == 1,
                progress,
                document.getOcrTruncated() != null && document.getOcrTruncated() == 1,
                document.getOcrProcessedPages() == null ? 0 : document.getOcrProcessedPages(),
                document.getCreatedAt() == null ? 0L
                        : document.getCreatedAt().toInstant(ZoneOffset.UTC).toEpochMilli(),
                document.getParsedAt() == null ? null
                        : document.getParsedAt().toInstant(ZoneOffset.UTC).toEpochMilli());
    }

    private ChunkVO toVo(ChunkMeta chunk) {
        return new ChunkVO(chunk.getChunkId(), chunk.getParentId(), chunk.getLevel(), chunk.getSeq(),
                chunk.getContent(), chunk.getTokenCount() == null ? 0 : chunk.getTokenCount(),
                chunk.getPageStart(), chunk.getPageEnd(), chunk.getHeadingPath(),
                chunk.getEnabled() != null && chunk.getEnabled() == 1);
    }

    private String requireExtension(String fileName) {
        String ext = extensionOf(fileName);
        Set<String> allowed = properties.limits().allowedFileTypes() == null
                ? Set.of()
                : properties.limits().allowedFileTypes().stream()
                        .map(value -> value.toLowerCase(Locale.ROOT))
                        .collect(Collectors.toSet());
        if (!allowed.contains(ext)) {
            throw new BusinessException(ErrorCode.DOC_TYPE_UNSUPPORTED,
                    "文件类型不支持，仅支持 " + String.join("、", allowed));
        }
        return ext;
    }

    private static String extensionOf(String fileName) {
        String name = fileName == null ? "" : fileName.trim();
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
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

    private static String safeName(String original) {
        String name = StringUtils.hasText(original) ? original.trim() : "未命名文件";
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return name.length() > NAME_MAX ? name.substring(name.length() - NAME_MAX) : name;
    }

    private static String resolveMime(String contentType, String ext) {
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
