package com.agenthub.knowledge.service;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.entity.KnowledgeBase;
import com.agenthub.attachment.mapper.DocumentMapper;
import com.agenthub.attachment.mapper.KnowledgeBaseMapper;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.common.lock.DistributedLock;
import com.agenthub.common.util.TokenEstimator;
import com.agenthub.common.util.Ulid;
import com.agenthub.config.AppProperties;
import com.agenthub.knowledge.dto.RebuildRequest;
import com.agenthub.knowledge.agent.AgentRagClient;
import com.agenthub.knowledge.entity.ChunkMeta;
import com.agenthub.knowledge.entity.IngestTask;
import com.agenthub.knowledge.mapper.ChunkMetaMapper;
import com.agenthub.knowledge.mapper.IngestTaskMapper;
import com.agenthub.knowledge.service.TextExtractor.ExtractResult;
import com.agenthub.knowledge.vo.RebuildVO;
import com.agenthub.knowledge.vo.RetryVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 入库流水线：任务创建、Mock 状态推进、切片生成、重建与重试，契约见 05 §12.3。
 *
 * <p>真实入库由 Python 智能面执行并通过内部接口写回状态；未接入前
 * （{@code agenthub.agent.mock-enabled=true}）由定时任务每 2 秒推进一个阶段，
 * 让前端能看到 pending → parsing → chunking → embedding → indexing → ready 的完整流转。</p>
 */
@Service
public class IngestService {

    private static final Logger log = LoggerFactory.getLogger(IngestService.class);

    private static final List<String> ACTIVE_STATUSES = List.of(
            IngestTask.STATUS_PENDING, IngestTask.STATUS_PARSING, IngestTask.STATUS_CHUNKING,
            IngestTask.STATUS_EMBEDDING, IngestTask.STATUS_INDEXING);
    private static final int BATCH_SIZE = 20;
    private static final int MAX_ERROR_MESSAGE = 500;
    private static final Duration PIPELINE_LOCK_TTL = Duration.ofSeconds(10);
    /** 解析阶段并发数：OCR 为 CPU 密集任务，本机小并发即可，避免内存与 CPU 打满 */
    private static final int PARSE_CONCURRENCY = 2;
    /** 解析阶段在整体进度中的区间：15% 起步，最多推进到 44%，交给切片阶段 */
    private static final int PARSE_PROGRESS_START = 15;
    private static final int PARSE_PROGRESS_SPAN = 29;

    private final IngestTaskMapper ingestTaskMapper;
    private final DocumentMapper documentMapper;
    private final KnowledgeBaseMapper knowledgeBaseMapper;
    private final ChunkMetaMapper chunkMetaMapper;
    private final TextExtractor textExtractor;
    private final AppProperties properties;
    private final ObjectProvider<AgentRagClient> ragClientProvider;
    private final DistributedLock distributedLock;

    /** 重建参数只影响本次新版本，按任务保存在内存中；重启后回落到默认参数 */
    private final Map<String, ChunkOptions> rebuildOptions = new ConcurrentHashMap<>();

    /** 解析阶段专用线程池：把耗时的 OCR 从调度线程移出，避免阻塞其它定时任务 */
    private final ExecutorService parseExecutor;
    /** 正在解析中的任务 ID，防止每 2 秒的调度重复提交同一任务 */
    private final Set<String> parsingInFlight = ConcurrentHashMap.newKeySet();
    /** 切片写入使用编程式事务：删除旧版本与写入新切片必须同生共死 */
    private final TransactionTemplate transactionTemplate;

    public IngestService(IngestTaskMapper ingestTaskMapper,
                         DocumentMapper documentMapper,
                         KnowledgeBaseMapper knowledgeBaseMapper,
                         ChunkMetaMapper chunkMetaMapper,
                         TextExtractor textExtractor,
                         AppProperties properties,
                         ObjectProvider<AgentRagClient> ragClientProvider,
                         DistributedLock distributedLock,
                         PlatformTransactionManager transactionManager) {
        this.ingestTaskMapper = ingestTaskMapper;
        this.documentMapper = documentMapper;
        this.knowledgeBaseMapper = knowledgeBaseMapper;
        this.chunkMetaMapper = chunkMetaMapper;
        this.textExtractor = textExtractor;
        this.properties = properties;
        this.ragClientProvider = ragClientProvider;
        this.distributedLock = distributedLock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        AtomicInteger seq = new AtomicInteger();
        this.parseExecutor = new ThreadPoolExecutor(
                PARSE_CONCURRENCY, PARSE_CONCURRENCY, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(BATCH_SIZE * PARSE_CONCURRENCY),
                runnable -> {
                    Thread thread = new Thread(runnable, "ingest-parse-" + seq.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.CallerRunsPolicy());
    }

    @PreDestroy
    public void shutdownParseExecutor() {
        parseExecutor.shutdownNow();
    }

    /** 切片参数：父块固定 1200 字符，子块与重叠可随重建调整 */
    public record ChunkOptions(int childTarget, int childOverlap) {

        public static ChunkOptions defaults() {
            return new ChunkOptions(ChunkSplitter.DEFAULT_CHILD_TARGET, ChunkSplitter.DEFAULT_CHILD_OVERLAP);
        }
    }

    /**
     * 为文档创建入库任务；调用方负责设置文档状态与计数。
     */
    public IngestTask createTask(Document document, int indexVersion, ChunkOptions options) {
        LocalDateTime now = now();
        IngestTask task = new IngestTask();
        task.setId(Ulid.generate());
        task.setDocId(document.getId());
        task.setKbId(document.getKbId());
        task.setIndexVersion(indexVersion);
        task.setStatus(IngestTask.STATUS_PENDING);
        task.setStage("");
        task.setProgress(0);
        task.setAttempts(0);
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        ingestTaskMapper.insert(task);
        if (options != null && !options.equals(ChunkOptions.defaults())) {
            rebuildOptions.put(task.getId(), options);
        }
        return task;
    }

    /**
     * 重试失败文档：复用最近一次任务，{@code attempts+1}，清空失败信息并回到 pending。
     */
    public RetryVO retry(Document document) {
        IngestTask latest = ingestTaskMapper.selectOne(Wrappers.<IngestTask>lambdaQuery()
                .eq(IngestTask::getDocId, document.getId())
                .orderByDesc(IngestTask::getCreatedAt)
                .last("LIMIT 1"));
        LocalDateTime now = now();
        if (latest == null) {
            latest = createTask(document, value(document.getIndexVersion()), null);
        } else {
            int attempts = latest.getAttempts() == null ? 0 : latest.getAttempts();
            if (attempts >= IngestTask.MAX_ATTEMPTS) {
                throw new BusinessException(ErrorCode.RETRY_LIMIT);
            }
            latest.setStatus(IngestTask.STATUS_PENDING);
            latest.setStage("");
            latest.setProgress(0);
            latest.setAttempts(attempts + 1);
            latest.setStartedAt(now);
            latest.setUpdatedAt(now);
            // updateById 会跳过 null 字段，失败信息与结束时间需要用 UpdateWrapper 显式清空
            ingestTaskMapper.update(null, Wrappers.<IngestTask>lambdaUpdate()
                    .set(IngestTask::getStatus, IngestTask.STATUS_PENDING)
                    .set(IngestTask::getStage, "")
                    .set(IngestTask::getProgress, 0)
                    .set(IngestTask::getAttempts, attempts + 1)
                    .set(IngestTask::getErrorCode, null)
                    .set(IngestTask::getErrorMessage, null)
                    .set(IngestTask::getStartedAt, now)
                    .set(IngestTask::getFinishedAt, null)
                    .set(IngestTask::getUpdatedAt, now)
                    .eq(IngestTask::getId, latest.getId()));
        }

        document.setStatus(Document.STATUS_PENDING);
        document.setUpdatedAt(now);
        documentMapper.update(null, Wrappers.<Document>lambdaUpdate()
                .set(Document::getStatus, Document.STATUS_PENDING)
                .set(Document::getErrorCode, null)
                .set(Document::getErrorMessage, null)
                .set(Document::getUpdatedAt, now)
                .eq(Document::getId, document.getId()));
        log.info("文档重试 docId={} taskId={} attempts={}",
                document.getId(), latest.getId(), latest.getAttempts());
        return new RetryVO(document.getId(), latest.getId(), IngestTask.STATUS_PENDING);
    }

    /**
     * 重建索引：版本号自增，为全部就绪文档创建新版本任务，旧版本切片继续服务直到新任务完成。
     */
    public RebuildVO rebuild(KnowledgeBase kb, RebuildRequest request) {
        if (!KnowledgeBase.STATUS_ACTIVE.equals(kb.getStatus())) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_READY, "知识库当前状态不允许重建");
        }
        int nextVersion = value(kb.getIndexVersion()) + 1;
        ChunkOptions options = request == null || request.chunkOptions() == null
                ? ChunkOptions.defaults()
                : new ChunkOptions(
                        request.chunkOptions().childTarget() == null
                                ? ChunkSplitter.DEFAULT_CHILD_TARGET
                                : request.chunkOptions().childTarget(),
                        request.chunkOptions().childOverlap() == null
                                ? ChunkSplitter.DEFAULT_CHILD_OVERLAP
                                : request.chunkOptions().childOverlap());

        List<Document> documents = documentMapper.selectList(Wrappers.<Document>lambdaQuery()
                .eq(Document::getKbId, kb.getId())
                .eq(Document::getStatus, Document.STATUS_READY));
        LocalDateTime now = now();
        for (Document document : documents) {
            document.setStatus(Document.STATUS_PENDING);
            document.setIndexVersion(nextVersion);
            document.setErrorCode(null);
            document.setErrorMessage(null);
            document.setUpdatedAt(now);
            documentMapper.updateById(document);
            createTask(document, nextVersion, options);
        }

        kb.setIndexVersion(nextVersion);
        kb.setStatus(documents.isEmpty() ? KnowledgeBase.STATUS_ACTIVE : KnowledgeBase.STATUS_REBUILDING);
        kb.setUpdatedAt(now);
        knowledgeBaseMapper.updateById(kb);
        log.info("知识库重建 kbId={} version={} tasks={} target={} overlap={}",
                kb.getId(), nextVersion, documents.size(), options.childTarget(), options.childOverlap());
        return new RebuildVO(nextVersion, kb.getStatus(), documents.size());
    }

    /** 删除文档时取消未完成任务 */
    public void cancelForDocument(String docId) {
        LocalDateTime now = now();
        ingestTaskMapper.update(null, Wrappers.<IngestTask>lambdaUpdate()
                .set(IngestTask::getStatus, IngestTask.STATUS_CANCELLED)
                .set(IngestTask::getFinishedAt, now)
                .set(IngestTask::getUpdatedAt, now)
                .eq(IngestTask::getDocId, docId)
                .in(IngestTask::getStatus, ACTIVE_STATUSES));
    }

    /** 删除文档时清理全部切片 */
    public void purgeChunks(String docId) {
        chunkMetaMapper.delete(Wrappers.<ChunkMeta>lambdaQuery().eq(ChunkMeta::getDocId, docId));
    }

    /** 回填知识库统计：就绪文档数与子块数 */
    public void refreshCounts(String kbId) {
        long docCount = documentMapper.selectCount(Wrappers.<Document>lambdaQuery()
                .eq(Document::getKbId, kbId)
                .eq(Document::getStatus, Document.STATUS_READY));
        long chunkCount = chunkMetaMapper.selectCount(Wrappers.<ChunkMeta>lambdaQuery()
                .eq(ChunkMeta::getKbId, kbId)
                .eq(ChunkMeta::getLevel, ChunkMeta.LEVEL_CHILD));
        knowledgeBaseMapper.update(null, Wrappers.<KnowledgeBase>lambdaUpdate()
                .set(KnowledgeBase::getDocCount, (int) docCount)
                .set(KnowledgeBase::getChunkCount, (int) chunkCount)
                .eq(KnowledgeBase::getId, kbId));
    }

    /**
     * 兜底清理已删除文档的残留切片：历史并发或进程中断可能让切片晚于删除动作落库，
     * 启动后与每小时各清理一次，并刷新受影响知识库的统计。
     */
    @Scheduled(initialDelayString = "PT20S", fixedDelayString = "PT1H")
    public void cleanupDeletedDocumentChunks() {
        distributedLock.tryRun("job:ingest:deleted-chunks", Duration.ofMinutes(5), () -> {
            try {
                List<String> kbIds = chunkMetaMapper.findKbIdsWithDeletedDocChunks();
                if (kbIds.isEmpty()) {
                    return;
                }
                int removed = chunkMetaMapper.purgeChunksOfDeletedDocuments();
                kbIds.forEach(this::refreshCounts);
                log.info("清理已删除文档残留切片 removed={} kbCount={}", removed, kbIds.size());
            } catch (RuntimeException ex) {
                log.warn("清理已删除文档残留切片失败", ex);
            }
        });
    }

    /**
     * 入库流水线推进：每次只推进一步，按阶段回写文档状态与进度。
     *
     * <p>本地解析、切片与任务调度始终执行；向量化是否走智能面由 {@code agent.rag-enabled} 决定。
     * 不再依赖 {@code agent.mock-enabled}，避免默认配置下任务永久停留在 pending。</p>
     */
    @Scheduled(initialDelayString = "PT5S", fixedDelayString = "PT2S")
    public void advancePipeline() {
        distributedLock.tryRun("job:ingest:mock-pipeline", PIPELINE_LOCK_TTL, () -> {
            List<IngestTask> tasks = ingestTaskMapper.selectList(Wrappers.<IngestTask>lambdaQuery()
                    .in(IngestTask::getStatus, ACTIVE_STATUSES)
                    .orderByAsc(IngestTask::getCreatedAt)
                    .last("LIMIT " + BATCH_SIZE));
            for (IngestTask task : tasks) {
                try {
                    if (IngestTask.STATUS_PARSING.equals(task.getStatus())) {
                        submitParsing(task);
                    } else {
                        advance(task);
                    }
                } catch (RuntimeException ex) {
                    log.error("入库推进异常 taskId={} status={}", task.getId(), task.getStatus(), ex);
                }
            }
        });
    }

    private void advance(IngestTask task) {
        switch (task.getStatus()) {
            case IngestTask.STATUS_PENDING -> transition(task, Document.STATUS_PARSING, 15);
            case IngestTask.STATUS_PARSING -> submitParsing(task);
            case IngestTask.STATUS_CHUNKING -> transition(task, Document.STATUS_EMBEDDING, 65);
            case IngestTask.STATUS_EMBEDDING -> embedAndIndex(task);
            case IngestTask.STATUS_INDEXING -> complete(task);
            default -> {
                // 终态无需推进
            }
        }
    }

    /**
     * 把解析任务提交到专用线程池（最多 {@link #PARSE_CONCURRENCY} 路）。
     *
     * <p>扫描件 OCR 单本可能耗时数分钟，放在调度线程里会拖住所有其它定时任务；
     * 提交后调度线程立即返回。同一任务在解析完成前不会重复提交。</p>
     */
    private void submitParsing(IngestTask task) {
        if (!parsingInFlight.add(task.getId())) {
            return;
        }
        try {
            parseExecutor.execute(() -> {
                try {
                    IngestTask fresh = ingestTaskMapper.selectById(task.getId());
                    if (fresh == null || !IngestTask.STATUS_PARSING.equals(fresh.getStatus())) {
                        return;
                    }
                    parseAndChunk(fresh);
                } catch (RuntimeException ex) {
                    log.error("入库解析异常 taskId={}", task.getId(), ex);
                } finally {
                    parsingInFlight.remove(task.getId());
                }
            });
        } catch (RuntimeException ex) {
            parsingInFlight.remove(task.getId());
            throw ex;
        }
    }

    /** 解析文本并生成父子切片；解析失败（如 PDF 未接入）落到 failed 状态 */
    private void parseAndChunk(IngestTask task) {
        Document document = documentMapper.selectById(task.getDocId());
        if (document == null) {
            cancel(task);
            return;
        }
        ExtractResult extracted;
        try {
            extracted = textExtractor.extract(document,
                    (processed, limit, total) -> updateParseProgress(task, processed, limit));
        } catch (IngestCancelledException ex) {
            log.info("解析阶段任务已取消，停止 OCR docId={} taskId={}", document.getId(), task.getId());
            return;
        } catch (BusinessException ex) {
            fail(task, document, ex.getErrorCode(), ex.getMessage());
            return;
        }
        persistParseMeta(document, extracted);
        generateChunks(document, task, extracted.text());
        transition(task, Document.STATUS_CHUNKING, 45);
    }

    /**
     * 页级解析进度：把已处理页数映射到 15%~44%，只前进不回退，减少无效写库。
     */
    private void updateParseProgress(IngestTask task, int processed, int limit) {
        // 每页都核对任务是否仍处于执行态：用户删除文档/取消任务后立即中止 OCR 流
        ensureTaskActive(task.getId());
        int pages = Math.max(1, limit);
        int progress = PARSE_PROGRESS_START
                + (int) Math.round(PARSE_PROGRESS_SPAN * (double) Math.min(processed, pages) / pages);
        progress = Math.min(progress, PARSE_PROGRESS_START + PARSE_PROGRESS_SPAN);
        if (progress <= value(task.getProgress())) {
            return;
        }
        task.setProgress(progress);
        try {
            ingestTaskMapper.update(null, Wrappers.<IngestTask>lambdaUpdate()
                    .set(IngestTask::getProgress, progress)
                    .set(IngestTask::getHeartbeatAt, now())
                    .set(IngestTask::getUpdatedAt, now())
                    .eq(IngestTask::getId, task.getId()));
        } catch (RuntimeException ex) {
            log.warn("写入解析进度失败 taskId={} progress={}", task.getId(), progress, ex);
        }
    }

    /** 回写扫描件 OCR 元信息：总页数、实际处理页数与是否被页数上限截断 */
    private void persistParseMeta(Document document, ExtractResult extracted) {
        if (!extracted.ocrUsed() || extracted.pageCount() <= 0) {
            return;
        }
        document.setPageCount(extracted.pageCount());
        document.setOcrTruncated(extracted.truncated() ? 1 : 0);
        document.setOcrProcessedPages(extracted.processedPages());
        document.setUpdatedAt(now());
        documentMapper.update(null, Wrappers.<Document>lambdaUpdate()
                .set(Document::getPageCount, extracted.pageCount())
                .set(Document::getOcrTruncated, extracted.truncated() ? 1 : 0)
                .set(Document::getOcrProcessedPages, extracted.processedPages())
                .eq(Document::getId, document.getId()));
    }

    private void generateChunks(Document document, IngestTask task, String text) {
        ChunkOptions options = rebuildOptions.remove(task.getId());
        if (options == null) {
            options = ChunkOptions.defaults();
        }
        final ChunkOptions chunkOptions = options;
        List<ChunkSplitter.Piece> pieces = ChunkSplitter.split(text,
                chunkOptions.childTarget(), chunkOptions.childOverlap());
        String headingPath = textExtractor.headingPath(document, text);
        LocalDateTime now = now();

        // 删除旧切片 + 写入新切片必须同一事务：中途取消/服务器中断时整体回滚，绝不残留半份切片
        transactionTemplate.executeWithoutResult(status -> {
            String lockedStatus = ingestTaskMapper.selectStatusForUpdate(task.getId());
            if (lockedStatus == null || !ACTIVE_STATUSES.contains(lockedStatus)) {
                throw new IngestCancelledException(task.getId());
            }
            if (documentMapper.selectById(document.getId()) == null) {
                throw new IngestCancelledException(task.getId());
            }
            chunkMetaMapper.delete(Wrappers.<ChunkMeta>lambdaQuery()
                    .eq(ChunkMeta::getDocId, document.getId())
                    .le(ChunkMeta::getIndexVersion, task.getIndexVersion()));

            Map<Integer, String> parentIds = new HashMap<>();
            for (ChunkSplitter.Piece piece : pieces) {
                ChunkMeta chunk = new ChunkMeta();
                chunk.setChunkId(Ulid.generate());
                chunk.setDocId(document.getId());
                chunk.setKbId(document.getKbId());
                chunk.setLevel(piece.level());
                chunk.setSeq(piece.seq());
                chunk.setParentSeq(piece.parentSeq());
                chunk.setContent(piece.content());
                chunk.setTokenCount(TokenEstimator.estimate(piece.content()));
                chunk.setCharStart(piece.charStart());
                chunk.setCharEnd(piece.charEnd());
                chunk.setHeadingPath(headingPath);
                chunk.setEnabled(1);
                chunk.setIndexVersion(task.getIndexVersion());
                chunk.setCreatedAt(now);
                chunk.setUpdatedAt(now);
                if (piece.level() == ChunkMeta.LEVEL_PARENT) {
                    chunk.setParentId(chunk.getChunkId());
                    parentIds.put(piece.seq(), chunk.getChunkId());
                } else {
                    chunk.setParentId(parentIds.getOrDefault(piece.parentSeq(), chunk.getChunkId()));
                }
                chunkMetaMapper.insert(chunk);
            }
        });
        log.info("切片生成 docId={} version={} pieces={}",
                document.getId(), task.getIndexVersion(), pieces.size());
    }

    /** 事务外快速核对任务是否仍在执行，任务被取消/删除时抛出以中止耗时流程 */
    private void ensureTaskActive(String taskId) {
        IngestTask latest = ingestTaskMapper.selectById(taskId);
        if (latest == null || !ACTIVE_STATUSES.contains(latest.getStatus())) {
            throw new IngestCancelledException(taskId);
        }
    }

    /**
     * 真实链路：把切片交给智能面向量化并写入 Qdrant / BM25；未启用时保持 Mock 推进。
     */
    private void embedAndIndex(IngestTask task) {
        AgentRagClient ragClient = properties.agent().ragEnabled() ? ragClientProvider.getIfAvailable() : null;
        if (ragClient == null) {
            transition(task, Document.STATUS_INDEXING, 85);
            return;
        }
        Document document = documentMapper.selectById(task.getDocId());
        if (document == null) {
            cancel(task);
            return;
        }
        transition(task, Document.STATUS_EMBEDDING, 65);
        try {
            AgentRagClient.IndexResult result = ragClient.index(
                    task.getDocId(), task.getKbId(), task.getIndexVersion(), null);
            log.info("智能面向量入库完成 docId={} taskId={} chunks={} collection={}",
                    task.getDocId(), task.getId(), result.chunkCount(), result.collection());
            transition(task, Document.STATUS_INDEXING, 85);
        } catch (RuntimeException ex) {
            log.warn("智能面向量入库失败 docId={} taskId={}: {}",
                    task.getDocId(), task.getId(), ex.getMessage());
            fail(task, document, ErrorCode.EMBEDDING_FAILED, "智能面入库失败: " + ex.getMessage());
        }
    }

    /**
     * 推进任务与文档状态；以当前任务状态做 CAS，已被取消/删除的任务不会被晚到的线程“复活”。
     *
     * @return 是否推进成功
     */
    private boolean transition(IngestTask task, String documentStatus, int progress) {
        Document document = documentMapper.selectById(task.getDocId());
        if (document == null) {
            cancel(task);
            return false;
        }
        String expected = task.getStatus();
        LocalDateTime now = now();
        LocalDateTime startedAt = task.getStartedAt() == null ? now : task.getStartedAt();
        int updated = ingestTaskMapper.update(null, Wrappers.<IngestTask>lambdaUpdate()
                .set(IngestTask::getStatus, documentStatus)
                .set(IngestTask::getStage, documentStatus)
                .set(IngestTask::getProgress, progress)
                .set(IngestTask::getStartedAt, startedAt)
                .set(IngestTask::getHeartbeatAt, now)
                .set(IngestTask::getUpdatedAt, now)
                .eq(IngestTask::getId, task.getId())
                .eq(IngestTask::getStatus, expected));
        if (updated == 0) {
            log.info("入库任务状态已变化，跳过推进 taskId={} expected={}", task.getId(), expected);
            return false;
        }
        task.setStatus(documentStatus);
        task.setStage(documentStatus);
        task.setProgress(progress);
        task.setStartedAt(startedAt);
        task.setHeartbeatAt(now);
        task.setUpdatedAt(now);

        document.setStatus(documentStatus);
        document.setUpdatedAt(now);
        documentMapper.updateById(document);
        return true;
    }

    private void complete(IngestTask task) {
        Document document = documentMapper.selectById(task.getDocId());
        if (document == null) {
            cancel(task);
            return;
        }
        String expected = task.getStatus();
        LocalDateTime now = now();
        int updated = ingestTaskMapper.update(null, Wrappers.<IngestTask>lambdaUpdate()
                .set(IngestTask::getStatus, IngestTask.STATUS_READY)
                .set(IngestTask::getStage, "ready")
                .set(IngestTask::getProgress, 100)
                .set(IngestTask::getFinishedAt, now)
                .set(IngestTask::getHeartbeatAt, now)
                .set(IngestTask::getUpdatedAt, now)
                .eq(IngestTask::getId, task.getId())
                .eq(IngestTask::getStatus, expected));
        if (updated == 0) {
            log.info("入库任务已完成态变化，跳过完成 taskId={} expected={}", task.getId(), expected);
            return;
        }
        task.setStatus(IngestTask.STATUS_READY);
        task.setStage("ready");
        task.setProgress(100);
        task.setFinishedAt(now);
        task.setHeartbeatAt(now);
        task.setUpdatedAt(now);

        document.setStatus(Document.STATUS_READY);
        document.setUpdatedAt(now);
        documentMapper.update(null, Wrappers.<Document>lambdaUpdate()
                .set(Document::getStatus, Document.STATUS_READY)
                .set(Document::getIndexVersion, task.getIndexVersion())
                .set(Document::getParsedAt, now)
                .set(Document::getErrorCode, null)
                .set(Document::getErrorMessage, null)
                .set(Document::getUpdatedAt, now)
                .eq(Document::getId, document.getId()));

        refreshCounts(document.getKbId());
        finishRebuildIfIdle(document.getKbId());
    }

    private void fail(IngestTask task, Document document, ErrorCode errorCode, String message) {
        LocalDateTime now = now();
        String detail = truncate(message == null ? errorCode.getMessage() : message);
        int updated = ingestTaskMapper.update(null, Wrappers.<IngestTask>lambdaUpdate()
                .set(IngestTask::getStatus, IngestTask.STATUS_FAILED)
                .set(IngestTask::getErrorCode, String.valueOf(errorCode.getCode()))
                .set(IngestTask::getErrorMessage, detail)
                .set(IngestTask::getFinishedAt, now)
                .set(IngestTask::getUpdatedAt, now)
                .eq(IngestTask::getId, task.getId())
                .in(IngestTask::getStatus, ACTIVE_STATUSES));
        if (updated == 0) {
            // 已被取消或删除，不能被失败状态覆盖
            log.info("入库任务已取消，跳过失败标记 taskId={}", task.getId());
            return;
        }
        task.setStatus(IngestTask.STATUS_FAILED);
        task.setErrorCode(String.valueOf(errorCode.getCode()));
        task.setErrorMessage(detail);
        task.setFinishedAt(now);
        task.setUpdatedAt(now);

        document.setStatus(Document.STATUS_FAILED);
        document.setErrorCode(String.valueOf(errorCode.getCode()));
        document.setErrorMessage(detail);
        document.setUpdatedAt(now);
        documentMapper.updateById(document);

        log.info("文档入库失败 docId={} taskId={} code={} message={}",
                document.getId(), task.getId(), errorCode.getCode(), detail);
        finishRebuildIfIdle(document.getKbId());
    }

    private void cancel(IngestTask task) {
        LocalDateTime now = now();
        int updated = ingestTaskMapper.update(null, Wrappers.<IngestTask>lambdaUpdate()
                .set(IngestTask::getStatus, IngestTask.STATUS_CANCELLED)
                .set(IngestTask::getFinishedAt, now)
                .set(IngestTask::getUpdatedAt, now)
                .eq(IngestTask::getId, task.getId())
                .in(IngestTask::getStatus, ACTIVE_STATUSES));
        if (updated > 0) {
            task.setStatus(IngestTask.STATUS_CANCELLED);
            task.setFinishedAt(now);
            task.setUpdatedAt(now);
        }
    }

    /** 重建期间所有任务结束后恢复 active，避免知识库永远停在 rebuilding */
    private void finishRebuildIfIdle(String kbId) {
        KnowledgeBase kb = knowledgeBaseMapper.selectById(kbId);
        if (kb == null || !KnowledgeBase.STATUS_REBUILDING.equals(kb.getStatus())) {
            return;
        }
        long active = ingestTaskMapper.selectCount(Wrappers.<IngestTask>lambdaQuery()
                .eq(IngestTask::getKbId, kbId)
                .in(IngestTask::getStatus, ACTIVE_STATUSES));
        if (active == 0) {
            kb.setStatus(KnowledgeBase.STATUS_ACTIVE);
            kb.setUpdatedAt(now());
            knowledgeBaseMapper.updateById(kb);
            log.info("知识库重建完成 kbId={} version={}", kbId, kb.getIndexVersion());
        }
    }

    private static int value(Integer number) {
        return number == null ? 0 : number;
    }

    private static String truncate(String message) {
        return message.length() > MAX_ERROR_MESSAGE ? message.substring(0, MAX_ERROR_MESSAGE) : message;
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
