package com.agenthub.knowledge.service;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.entity.KnowledgeBase;
import com.agenthub.attachment.mapper.DocumentMapper;
import com.agenthub.attachment.mapper.KnowledgeBaseMapper;
import com.agenthub.common.api.PageResult;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.knowledge.dto.CreateKbRequest;
import com.agenthub.knowledge.dto.UpdateKbRequest;
import com.agenthub.knowledge.entity.ChunkMeta;
import com.agenthub.knowledge.mapper.ChunkMetaMapper;
import com.agenthub.knowledge.mapper.IngestTaskMapper;
import com.agenthub.knowledge.entity.IngestTask;
import com.agenthub.knowledge.vo.KbVO;
import com.agenthub.user.entity.User;
import com.agenthub.user.mapper.UserMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 知识库管理，接口见 05 §12.3 K-01~K-05。
 *
 * <p>可见性：私有库仅创建者可见，公共库所有已登录用户只读；{@code kind=temp} 的临时库
 * 不进入列表，也不允许通过本服务操作。</p>
 */
@Service
public class KnowledgeBaseService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseService.class);

    /** 单用户知识库上限，契约错误码 30009 */
    public static final int MAX_PER_USER = 50;
    private static final String DEFAULT_EMBEDDING_MODEL = "BAAI/bge-m3";
    private static final int PAGE_SIZE_MAX = 100;

    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final DocumentMapper documentMapper;
    private final ChunkMetaMapper chunkMetaMapper;
    private final IngestTaskMapper ingestTaskMapper;
    private final UserMapper userMapper;
    private final AppProperties properties;

    public KnowledgeBaseService(KnowledgeBaseMapper knowledgeBaseMapper,
                                DocumentMapper documentMapper,
                                ChunkMetaMapper chunkMetaMapper,
                                IngestTaskMapper ingestTaskMapper,
                                UserMapper userMapper,
                                AppProperties properties) {
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.documentMapper = documentMapper;
        this.chunkMetaMapper = chunkMetaMapper;
        this.ingestTaskMapper = ingestTaskMapper;
        this.userMapper = userMapper;
        this.properties = properties;
    }

    public PageResult<KbVO> list(String userId, String visibility, String keyword, int page, int size) {
        int currentPage = Math.max(1, page);
        int pageSize = Math.min(Math.max(1, size), PAGE_SIZE_MAX);

        var query = Wrappers.<KnowledgeBase>lambdaQuery()
                .eq(KnowledgeBase::getKind, KnowledgeBase.KIND_NORMAL)
                .and(w -> w.and(inner -> inner.eq(KnowledgeBase::getOwnerId, userId)
                                .eq(KnowledgeBase::getVisibility, KnowledgeBase.VISIBILITY_PRIVATE))
                        .or()
                        .eq(KnowledgeBase::getVisibility, KnowledgeBase.VISIBILITY_PUBLIC))
                .eq(StringUtils.hasText(visibility), KnowledgeBase::getVisibility, visibility)
                .likeRight(StringUtils.hasText(keyword), KnowledgeBase::getName, keyword);
        long total = knowledgeBaseMapper.selectCount(query);
        List<KnowledgeBase> rows = knowledgeBaseMapper.selectList(query
                .orderByDesc(KnowledgeBase::getUpdatedAt)
                .last("LIMIT " + pageSize + " OFFSET " + (long) (currentPage - 1) * pageSize));
        return new PageResult<>(toVos(rows), total, currentPage, pageSize);
    }

    public KbVO create(String userId, CreateKbRequest request) {
        String name = request.name().trim();
        long owned = knowledgeBaseMapper.selectCount(Wrappers.<KnowledgeBase>lambdaQuery()
                .eq(KnowledgeBase::getOwnerId, userId)
                .eq(KnowledgeBase::getKind, KnowledgeBase.KIND_NORMAL));
        if (owned >= MAX_PER_USER) {
            throw new BusinessException(ErrorCode.KB_LIMIT);
        }
        requireNameAvailable(userId, name, null);

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(Ulid.generate());
        kb.setOwnerId(userId);
        kb.setName(name);
        kb.setDescription(request.description() == null ? "" : request.description().trim());
        kb.setVisibility(StringUtils.hasText(request.visibility())
                ? request.visibility()
                : KnowledgeBase.VISIBILITY_PRIVATE);
        kb.setKind(KnowledgeBase.KIND_NORMAL);
        kb.setEmbeddingModel(DEFAULT_EMBEDDING_MODEL);
        kb.setIndexVersion(0);
        kb.setStatus(KnowledgeBase.STATUS_ACTIVE);
        kb.setDocCount(0);
        kb.setChunkCount(0);
        kb.setVersion(0);
        kb.setCreatedAt(now);
        kb.setUpdatedAt(now);
        kb.setDeleted(0);
        knowledgeBaseMapper.insert(kb);
        log.info("知识库创建 userId={} kbId={} name={}", userId, kb.getId(), name);
        return toVo(kb, nicknameOf(kb.getOwnerId()));
    }

    public KbVO detail(String userId, String kbId) {
        KnowledgeBase kb = requireVisible(userId, kbId);
        return toVo(kb, nicknameOf(kb.getOwnerId()));
    }

    public KbVO update(String userId, String role, String kbId, UpdateKbRequest request) {
        KnowledgeBase kb = requireWritable(userId, role, kbId);
        if (request.visibility() != null
                && !request.visibility().equals(kb.getVisibility())
                && !isAdmin(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅管理员可调整知识库可见性");
        }
        if (request.name() != null) {
            String name = request.name().trim();
            if (!name.equals(kb.getName())) {
                requireNameAvailable(kb.getOwnerId(), name, kb.getId());
                kb.setName(name);
            }
        }
        if (request.description() != null) {
            kb.setDescription(request.description().trim());
        }
        if (request.visibility() != null) {
            kb.setVisibility(request.visibility());
        }
        kb.setUpdatedAt(LocalDateTime.now(ZoneOffset.UTC));
        knowledgeBaseMapper.updateById(kb);
        return toVo(kb, nicknameOf(kb.getOwnerId()));
    }

    /**
     * 删除知识库：置 {@code deleted/status=deleted}，级联软删文档并清理切片与未完成任务。
     * 向量库清理由内部接口异步触发，未接入智能面时本地记录即为事实来源。
     */
    public void delete(String userId, String role, String kbId) {
        requireWritable(userId, role, kbId);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        // deleted 是 @TableLogic 字段，updateById 会忽略它，必须用 UpdateWrapper 显式写入
        knowledgeBaseMapper.update(null, Wrappers.<KnowledgeBase>lambdaUpdate()
                .set(KnowledgeBase::getDeleted, 1)
                .set(KnowledgeBase::getDeletedAt, now)
                .set(KnowledgeBase::getStatus, KnowledgeBase.STATUS_DELETED)
                .set(KnowledgeBase::getUpdatedAt, now)
                .eq(KnowledgeBase::getId, kbId));

        List<String> docIds = documentMapper.selectList(Wrappers.<Document>lambdaQuery()
                        .eq(Document::getKbId, kbId))
                .stream().map(Document::getId).toList();
        if (!docIds.isEmpty()) {
            documentMapper.update(null, Wrappers.<Document>lambdaUpdate()
                    .set(Document::getDeleted, 1)
                    .set(Document::getDeletedAt, now)
                    .set(Document::getStatus, Document.STATUS_DELETED)
                    .in(Document::getId, docIds));
            chunkMetaMapper.delete(Wrappers.<ChunkMeta>lambdaQuery()
                    .eq(ChunkMeta::getKbId, kbId));
            ingestTaskMapper.update(null, Wrappers.<IngestTask>lambdaUpdate()
                    .set(IngestTask::getStatus, IngestTask.STATUS_CANCELLED)
                    .set(IngestTask::getFinishedAt, now)
                    .in(IngestTask::getDocId, docIds)
                    .in(IngestTask::getStatus, List.of(IngestTask.STATUS_PENDING, IngestTask.STATUS_PARSING,
                            IngestTask.STATUS_CHUNKING, IngestTask.STATUS_EMBEDDING, IngestTask.STATUS_INDEXING)));
        }
        log.info("知识库删除 userId={} kbId={} docs={}", userId, kbId, docIds.size());
    }

    /**
     * 校验知识库对当前用户可见（私有仅创建者，公共只读开放）。
     */
    public KnowledgeBase requireVisible(String userId, String kbId) {
        KnowledgeBase kb = knowledgeBaseMapper.selectById(kbId);
        if (kb == null
                || !KnowledgeBase.KIND_NORMAL.equals(kb.getKind())
                || KnowledgeBase.STATUS_DELETED.equals(kb.getStatus())) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        boolean owner = userId.equals(kb.getOwnerId());
        boolean isPublic = KnowledgeBase.VISIBILITY_PUBLIC.equals(kb.getVisibility());
        if (!owner && !isPublic) {
            throw new BusinessException(ErrorCode.KB_NOT_FOUND);
        }
        return kb;
    }

    /**
     * 校验写权限：创建者或管理员；公共库写操作同样限制为管理员。
     */
    public KnowledgeBase requireWritable(String userId, String role, String kbId) {
        KnowledgeBase kb = requireVisible(userId, kbId);
        boolean owner = userId.equals(kb.getOwnerId());
        if (!owner && !isAdmin(role)) {
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return kb;
    }

    public boolean isAdmin(String role) {
        return "admin".equalsIgnoreCase(role);
    }

    public List<KbVO> toVos(List<KnowledgeBase> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        List<String> ownerIds = rows.stream().map(KnowledgeBase::getOwnerId).distinct().toList();
        Map<String, String> nicknames = userMapper.selectBatchIds(ownerIds).stream()
                .collect(Collectors.toMap(User::getId, User::getNickname, (a, b) -> a));
        return rows.stream().map(kb -> toVo(kb, nicknames.get(kb.getOwnerId()))).toList();
    }

    public KbVO toVo(KnowledgeBase kb, String ownerName) {
        return new KbVO(kb.getId(), kb.getName(), kb.getDescription(), kb.getVisibility(), kb.getKind(),
                kb.getOwnerId(), ownerName == null ? "" : ownerName,
                value(kb.getIndexVersion()), kb.getStatus(), value(kb.getDocCount()), value(kb.getChunkCount()),
                toMillis(kb.getCreatedAt()), toMillis(kb.getUpdatedAt()));
    }

    private void requireNameAvailable(String ownerId, String name, String excludeId) {
        Long count = knowledgeBaseMapper.selectCount(Wrappers.<KnowledgeBase>lambdaQuery()
                .eq(KnowledgeBase::getOwnerId, ownerId)
                .eq(KnowledgeBase::getName, name)
                .ne(excludeId != null, KnowledgeBase::getId, excludeId));
        if (count != null && count > 0) {
            throw new BusinessException(ErrorCode.KB_NAME_DUPLICATE);
        }
    }

    private String nicknameOf(String userId) {
        User user = userMapper.selectById(userId);
        return user == null ? "" : user.getNickname();
    }

    private static int value(Integer number) {
        return number == null ? 0 : number;
    }

    private static long toMillis(LocalDateTime time) {
        return time == null ? 0L : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
