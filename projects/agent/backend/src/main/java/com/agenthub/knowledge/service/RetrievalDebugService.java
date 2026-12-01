package com.agenthub.knowledge.service;

import com.agenthub.attachment.entity.Document;
import com.agenthub.attachment.mapper.DocumentMapper;
import com.agenthub.common.error.BusinessException;
import com.agenthub.common.error.ErrorCode;
import com.agenthub.knowledge.agent.AgentRagClient;
import com.agenthub.knowledge.agent.RetrievalQuery;
import com.agenthub.knowledge.dto.RetrievalDebugRequest;
import com.agenthub.knowledge.entity.ChunkMeta;
import com.agenthub.knowledge.mapper.ChunkMetaMapper;
import com.agenthub.knowledge.vo.RetrievalDebugVO;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 召回调试，契约见 05 §12.3 K-15。
 *
 * <p>未接入 Python 智能面时用关键词重叠打分模拟 dense / sparse 两路召回，
 * 再按 RRF 融合与加权重排，返回结构与真实链路一致，便于前端调试视图联调。</p>
 */
@Service
public class RetrievalDebugService {

    private static final Logger log = LoggerFactory.getLogger(RetrievalDebugService.class);

    private static final int MAX_CANDIDATES = 500;
    private static final int SNIPPET_LENGTH = 120;
    private static final int RRF_K = 60;

    private final ChunkMetaMapper chunkMetaMapper;
    private final DocumentMapper documentMapper;
    private final KnowledgeBaseService knowledgeBaseService;
    private final DebugRateLimiter debugRateLimiter;
    private final ObjectProvider<AgentRagClient> ragClientProvider;

    public RetrievalDebugService(ChunkMetaMapper chunkMetaMapper,
                                 DocumentMapper documentMapper,
                                 KnowledgeBaseService knowledgeBaseService,
                                 DebugRateLimiter debugRateLimiter,
                                 ObjectProvider<AgentRagClient> ragClientProvider) {
        this.chunkMetaMapper = chunkMetaMapper;
        this.documentMapper = documentMapper;
        this.knowledgeBaseService = knowledgeBaseService;
        this.debugRateLimiter = debugRateLimiter;
        this.ragClientProvider = ragClientProvider;
    }

    public RetrievalDebugVO debug(String userId, String role, String kbId, RetrievalDebugRequest request) {
        String query = request == null || request.query() == null ? "" : request.query().trim();
        if (!StringUtils.hasText(query)) {
            throw new BusinessException(ErrorCode.RETRIEVAL_INVALID);
        }
        if (query.length() > 500) {
            throw new BusinessException(ErrorCode.RETRIEVAL_PARAM_INVALID, "查询内容不能超过 500");
        }
        int topK = request.topK() == null ? 5 : request.topK();
        if (topK < 1 || topK > 20) {
            throw new BusinessException(ErrorCode.RETRIEVAL_PARAM_INVALID);
        }
        debugRateLimiter.acquire(userId);

        List<String> kbIds = visibleKbIds(userId, kbId, request.kbIds());

        // 真实链路优先：智能面调用 Qdrant + bm25s；失败时降级到本地关键词打分
        AgentRagClient ragClient = ragClientProvider.getIfAvailable();
        if (ragClient != null) {
            try {
                RetrievalDebugVO real = ragClient.debug(new RetrievalQuery(null, userId, kbIds, query, topK));
                if (real != null) {
                    return real;
                }
            } catch (RuntimeException ex) {
                log.warn("智能面召回失败，降级为本地关键词打分: {}", ex.getMessage());
            }
        }

        long start = System.nanoTime();
        String rewritten = query;
        long rewriteDone = System.nanoTime();

        List<ChunkMeta> candidates = loadCandidates(kbIds);
        long denseStart = System.nanoTime();
        List<Scored> scored = score(query, candidates);
        List<Scored> dense = scored.stream().limit(topK).toList();
        long denseDone = System.nanoTime();

        // Mock 的稀疏路复用同一份关键词打分，仅做量纲放大以贴近 BM25 值域
        List<Scored> sparse = scored.stream()
                .sorted(Comparator.comparingDouble(Scored::score).reversed())
                .limit(topK)
                .toList();
        long sparseDone = System.nanoTime();

        Map<String, Fused> fused = fuse(dense, sparse);
        List<Fused> fusedList = fused.values().stream()
                .sorted(Comparator.comparingDouble(Fused::rrf).reversed())
                .limit(topK)
                .toList();
        long fusionDone = System.nanoTime();

        Map<String, ChunkMeta> byId = new LinkedHashMap<>();
        candidates.forEach(chunk -> byId.put(chunk.getChunkId(), chunk));
        List<ChunkMeta> rerankedChunks = fusedList.stream()
                .map(fusedHit -> byId.get(fusedHit.chunkId()))
                .filter(java.util.Objects::nonNull)
                .toList();
        Map<String, String> titles = documentNames(rerankedChunks);
        long rerankDone = System.nanoTime();
        long packDone = System.nanoTime();

        return new RetrievalDebugVO(
                rewritten,
                dense.stream().map(hit -> new RetrievalDebugVO.DenseHit(
                        hit.chunkId(), hit.chunk().getDocId(), round(hit.score() * 0.9), snippet(hit.chunk()))).toList(),
                sparse.stream().map(hit -> new RetrievalDebugVO.SparseHit(
                        hit.chunkId(), hit.chunk().getDocId(), round(hit.score() * 15), snippet(hit.chunk()))).toList(),
                fusedList.stream().map(hit -> new RetrievalDebugVO.FusedHit(
                        hit.chunkId(), round(hit.rrf()), hit.denseRank(), hit.sparseRank())).toList(),
                rerankedChunks.stream()
                        .map(chunk -> new RetrievalDebugVO.RerankHit(
                                chunk.getChunkId(),
                                round(0.5 + 0.5 * fusedScore(fused, chunk.getChunkId())),
                                snippet(chunk),
                                titles.getOrDefault(chunk.getDocId(), ""),
                                chunk.getPageStart()))
                        .toList(),
                new RetrievalDebugVO.Timings(
                        millis(start, rewriteDone), millis(rewriteDone, denseDone),
                        millis(denseDone, sparseDone), millis(sparseDone, fusionDone),
                        millis(fusionDone, rerankDone), millis(rerankDone, packDone)),
                List.of());
    }

    private List<String> visibleKbIds(String userId, String pathKbId, List<String> requestKbIds) {
        Set<String> ids = new LinkedHashSet<>();
        ids.add(pathKbId);
        if (requestKbIds != null) {
            requestKbIds.stream()
                    .filter(StringUtils::hasText)
                    .map(String::trim)
                    .forEach(ids::add);
        }
        ids.forEach(id -> knowledgeBaseService.requireVisible(userId, id));
        return new ArrayList<>(ids);
    }

    private List<ChunkMeta> loadCandidates(List<String> kbIds) {
        return chunkMetaMapper.selectList(Wrappers.<ChunkMeta>lambdaQuery()
                .in(ChunkMeta::getKbId, kbIds)
                .eq(ChunkMeta::getLevel, ChunkMeta.LEVEL_CHILD)
                .eq(ChunkMeta::getEnabled, 1)
                .orderByAsc(ChunkMeta::getSeq)
                .last("LIMIT " + MAX_CANDIDATES));
    }

    /** 关键词覆盖度打分，返回值 0 到 1 */
    private List<Scored> score(String query, List<ChunkMeta> candidates) {
        List<String> terms = terms(query);
        List<Scored> scored = new ArrayList<>();
        for (ChunkMeta chunk : candidates) {
            double score = coverage(terms, chunk.getContent() == null ? "" : chunk.getContent());
            if (score > 0) {
                scored.add(new Scored(chunk.getChunkId(), chunk, score));
            }
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        return scored;
    }

    private double coverage(List<String> terms, String content) {
        if (terms.isEmpty()) {
            return 0;
        }
        String normalized = content.toLowerCase(Locale.ROOT);
        double hits = 0;
        for (String term : terms) {
            int index = 0;
            int count = 0;
            while ((index = normalized.indexOf(term, index)) >= 0 && count < 5) {
                count++;
                index += term.length();
            }
            hits += count * term.length();
        }
        return hits / (hits + 30.0);
    }

    /** 中文按 2-gram、西文按空格分词，去重后限制 32 个词项 */
    private List<String> terms(String query) {
        String cleaned = query.toLowerCase(Locale.ROOT).replaceAll("[\\p{Punct}\\s]+", " ").trim();
        Set<String> terms = new LinkedHashSet<>();
        for (String part : cleaned.split(" ")) {
            if (part.isEmpty()) {
                continue;
            }
            boolean han = part.codePoints().allMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN);
            if (han) {
                if (part.length() <= 2) {
                    terms.add(part);
                } else {
                    for (int i = 0; i + 2 <= part.length(); i++) {
                        terms.add(part.substring(i, i + 2));
                    }
                }
            } else if (part.length() >= 2) {
                terms.add(part);
            }
            if (terms.size() >= 32) {
                break;
            }
        }
        return new ArrayList<>(terms);
    }

    private Map<String, Fused> fuse(List<Scored> dense, List<Scored> sparse) {
        Map<String, Fused> fused = new LinkedHashMap<>();
        for (int i = 0; i < dense.size(); i++) {
            fused.computeIfAbsent(dense.get(i).chunkId(), id -> new Fused(id))
                    .denseRank = i + 1;
        }
        for (int i = 0; i < sparse.size(); i++) {
            fused.computeIfAbsent(sparse.get(i).chunkId(), id -> new Fused(id))
                    .sparseRank = i + 1;
        }
        fused.values().forEach(hit -> hit.rrf = rrf(hit.denseRank) + rrf(hit.sparseRank));
        return fused;
    }

    private double rrf(int rank) {
        return rank == 0 ? 0 : 1.0 / (RRF_K + rank);
    }

    private double fusedScore(Map<String, Fused> fused, String chunkId) {
        Fused hit = fused.get(chunkId);
        if (hit == null) {
            return 0;
        }
        return Math.min(1, hit.rrf * RRF_K);
    }

    private Map<String, String> documentNames(List<ChunkMeta> chunks) {
        List<String> docIds = chunks.stream().map(ChunkMeta::getDocId).distinct().toList();
        if (docIds.isEmpty()) {
            return Map.of();
        }
        Map<String, String> names = new LinkedHashMap<>();
        documentMapper.selectBatchIds(docIds).forEach((Document document) ->
                names.put(document.getId(), document.getName()));
        return names;
    }

    private static String snippet(ChunkMeta chunk) {
        String content = chunk.getContent() == null ? "" : chunk.getContent().replaceAll("\\s+", " ").trim();
        return content.length() <= SNIPPET_LENGTH ? content : content.substring(0, SNIPPET_LENGTH) + "…";
    }

    private static double round(double value) {
        return Math.round(value * 10000d) / 10000d;
    }

    private static long millis(long from, long to) {
        return Math.max(0, (to - from) / 1_000_000);
    }

    private record Scored(String chunkId, ChunkMeta chunk, double score) {
    }

    private static final class Fused {
        private final String chunkId;
        private int denseRank;
        private int sparseRank;
        private double rrf;

        private Fused(String chunkId) {
            this.chunkId = chunkId;
        }

        private String chunkId() {
            return chunkId;
        }

        private int denseRank() {
            return denseRank;
        }

        private int sparseRank() {
            return sparseRank;
        }

        private double rrf() {
            return rrf;
        }
    }
}
