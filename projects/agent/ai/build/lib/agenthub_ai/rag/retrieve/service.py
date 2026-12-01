"""双路召回、查询分解与多路 RRF 融合（docs/04 §7）。

查询分解后每个子查询各走一遍稠密（Qdrant）与稀疏（bm25s），跨路 RRF 融合；
任一路失败只记降级标记，不影响其他路。重排失败时回退到 RRF 排序，
保证调试视图始终有结果。
"""

from __future__ import annotations

import asyncio
import hashlib
import logging
import re
import time
from dataclasses import dataclass, field
from typing import Any, Sequence

from agenthub_ai.infra.db import DatabaseUnavailable, MySqlDatabase
from agenthub_ai.rag.bm25_index import Bm25Store
from agenthub_ai.rag.embedding import EmbeddingError, SiliconFlowClient
from agenthub_ai.rag.graph import apply_aliases, expand_neighbors, extract_entities, query_entities
from agenthub_ai.rag.qdrant import QdrantClient, QdrantError, alias_name
from agenthub_ai.rag.retrieve.decompose import decompose_query
from agenthub_ai.rag.retrieve.multivec import (
    build_query_texts,
    collect_documents,
    maxsim_documents,
)
from agenthub_ai.rag.retrieve.rewrite import (
    build_expansion_text,
    expand_synonyms,
    get_rewrite_cache,
    merge_keywords,
    rewrite_query,
)

logger = logging.getLogger(__name__)

SNIPPET_CHARS = 300
PARENT_CHARS = 1200

# 自适应路权重：含数字/英文/引号时偏向稀疏，长语义问句偏向稠密（docs/04 §7.15）
ADAPTIVE_LONG_QUERY_CHARS = 24
ADAPTIVE_SPARSE_STEP = 0.2
ADAPTIVE_MAX_MULTIPLIER = 1.6
ADAPTIVE_DENSE_MULTIPLIER = 1.3
QUOTE_PATTERN = re.compile(r"[\"'“”‘’「」『』《》]")


@dataclass(slots=True, frozen=True)
class RetrievalOptions:
    dense_top_k: int = 20
    sparse_top_k: int = 20
    # 送入重排的候选数，默认与召回池一致；生产配置默认 12 以满足 250ms 重排预算（docs/03 §12.4）
    rerank_candidates: int = 20
    rerank_top_k: int = 5
    rrf_k: int = 60
    rerank_min_score: float = 0.2
    # 查询改写与同义词扩展：默认关闭即等价 M27（docs/04 §7.2、§7.18）
    rewrite_enabled: bool = False
    rewrite_llm_enabled: bool = False
    rewrite_timeout_s: float = 3.0
    rewrite_min_chars: int = 12
    rewrite_max_multiplier: float = 2.0
    rewrite_history_turns: int = 2
    rewrite_cache_ttl_s: float = 600.0
    synonym_enabled: bool = True
    synonym_map: dict[str, list[str]] = field(default_factory=dict)
    synonym_max_expansions: int = 5
    synonym_weight: float = 0.6
    # 融合后的候选池上限，多路召回时先裁剪再送重排（docs/04 §7.13）
    candidate_pool: int = 20
    dense_weight: float = 1.0
    sparse_weight: float = 1.0
    # 查询分解与多路召回（docs/04 §7.13）
    decompose_enabled: bool = True
    decompose_max_queries: int = 3
    decompose_min_chars: int = 12
    decompose_min_sub_chars: int = 4
    decompose_llm_enabled: bool = False
    decompose_timeout_s: float = 3.0
    # 实体图谱路由与一跳扩展（docs/04 §7.14）
    graph_enabled: bool = True
    graph_top_k: int = 20
    graph_weight: float = 0.8
    graph_expand_enabled: bool = True
    graph_expand_seeds: int = 3
    graph_expand_limit: int = 10
    graph_expand_decay: float = 0.5
    graph_max_entities: int = 12
    # 图谱增强深化：多跳扩展、别名归并、置信度过滤与图路加成（docs/04 §7.16）
    graph_expand_hops: int = 1
    graph_entity_aliases: dict[str, str] = field(default_factory=dict)
    graph_min_weight: float = 0.0
    graph_bonus: float = 0.0
    # 融合质量增强：自适应路权重与近重复/同父块抑制（docs/04 §7.15）
    fusion_adaptive_enabled: bool = True
    fusion_dedupe_enabled: bool = True
    fusion_doc_quota: int = 3
    fusion_simhash_distance: int = 3
    # 分层检索：父块层聚合排序 + 父块内兄弟切片补齐，默认关闭即等价 M26（docs/04 §7.17）
    layer_enabled: bool = False
    layer_parent_top_k: int = 5
    layer_sibling_limit: int = 1
    layer_sibling_weight: float = 0.4
    # 多向量晚期交互近似：默认关闭即等价 M28（docs/04 §7.19）
    multivec_enabled: bool = False
    multivec_max_queries: int = 4
    multivec_doc_top_k: int = 20
    multivec_weight: float = 0.8
    multivec_min_score: float = 0.0


@dataclass(slots=True)
class Hit:
    chunk_id: str
    doc_id: str
    score: float
    snippet: str = ""
    title: str = ""
    page: int | None = None
    dense_rank: int = 0
    sparse_rank: int = 0
    graph_rank: int = 0
    rrf: float = 0.0
    # 各路对 RRF 分数的贡献，便于调试视图解释融合结果（docs/04 §7.15）
    dense_contrib: float = 0.0
    sparse_contrib: float = 0.0
    graph_contrib: float = 0.0
    expand_contrib: float = 0.0
    # 父块回溯结果，仅用于上下文装箱与引用，不进入调试视图
    parent_id: str = ""
    context: str = ""
    heading_path: str = ""

    def dense_dict(self) -> dict[str, Any]:
        return {"chunkId": self.chunk_id, "docId": self.doc_id, "score": round(self.score, 4), "snippet": self.snippet}

    def sparse_dict(self) -> dict[str, Any]:
        return {"chunkId": self.chunk_id, "docId": self.doc_id, "score": round(self.score, 4), "snippet": self.snippet}

    def fused_dict(self) -> dict[str, Any]:
        return {
            "chunkId": self.chunk_id,
            "rrf": round(self.rrf, 6),
            "denseRank": self.dense_rank,
            "sparseRank": self.sparse_rank,
            "graphRank": self.graph_rank,
            "contributions": {
                "dense": round(self.dense_contrib, 6),
                "sparse": round(self.sparse_contrib, 6),
                "graph": round(self.graph_contrib, 6),
                "expand": round(self.expand_contrib, 6),
            },
        }

    def rerank_dict(self) -> dict[str, Any]:
        return {
            "chunkId": self.chunk_id,
            "score": round(self.score, 4),
            "snippet": self.snippet,
            "title": self.title,
            "page": self.page,
        }


@dataclass(slots=True)
class RetrievalResult:
    rewritten: str
    dense: list[Hit]
    sparse: list[Hit]
    fused: list[Hit]
    reranked: list[Hit]
    timings: dict[str, int]
    degraded: list[str] = field(default_factory=list)
    # 实际参与召回的子查询（未分解时为原问题）与分解方式（none/rule/llm）
    sub_queries: list[str] = field(default_factory=list)
    decompose_method: str = "none"
    # 图路由直达命中、一跳扩展命中与问题实体（docs/04 §7.14）
    graph: list[Hit] = field(default_factory=list)
    graph_expanded: list[Hit] = field(default_factory=list)
    graph_entities: list[str] = field(default_factory=list)
    # 融合质量调试图：自适应权重、抑制明细（docs/04 §7.15）
    fusion: dict[str, Any] = field(default_factory=dict)
    # 图谱增强调试图：跳数、置信度阈值、别名数与图路加成（docs/04 §7.16）
    graph_info: dict[str, Any] = field(default_factory=dict)
    # 分层检索调试图：父块聚合、兄弟补齐与层级权重（docs/04 §7.17）
    layer_info: dict[str, Any] = field(default_factory=dict)
    # 查询改写调试图：触发方式、关键词、同义词扩展与缓存命中（docs/04 §7.2）
    rewrite_info: dict[str, Any] = field(default_factory=dict)
    # 多向量调试图：查询向量、父块聚合与 MaxSim 命中（docs/04 §7.19）
    multivec_info: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return {
            "rewritten": self.rewritten,
            "rewriteInfo": self.rewrite_info,
            "multiVecInfo": self.multivec_info,
            "subQueries": list(self.sub_queries),
            "decomposeMethod": self.decompose_method,
            "graphEntities": list(self.graph_entities),
            "dense": [hit.dense_dict() for hit in self.dense],
            "sparse": [hit.sparse_dict() for hit in self.sparse],
            "graph": [hit.dense_dict() for hit in self.graph],
            "graphExpanded": [hit.dense_dict() for hit in self.graph_expanded],
            "graphInfo": self.graph_info,
            "layerInfo": self.layer_info,
            "fused": [hit.fused_dict() for hit in self.fused],
            "reranked": [hit.rerank_dict() for hit in self.reranked],
            "timings": self.timings,
            "degraded": list(self.degraded),
            "fusion": self.fusion,
        }


def fuse_routes(
    dense_routes: Sequence[Sequence[Hit]],
    sparse_routes: Sequence[Sequence[Hit]],
    *,
    rrf_k: int = 60,
    dense_weight: float = 1.0,
    sparse_weight: float = 1.0,
    graph_routes: Sequence[Sequence[Hit]] = (),
    graph_weight: float = 1.0,
    graph_bonus: float = 0.0,
    expand_routes: Sequence[Sequence[Hit]] = (),
    expand_weight: float = 0.5,
    expand_weights: Sequence[float] | None = None,
    multivec_routes: Sequence[Sequence[Hit]] = (),
    multivec_weight: float = 1.0,
) -> list[Hit]:
    """多路 RRF：同一 chunk 在多个子查询/图谱路命中时累加分数，排名取各路最优。

    `graph_bonus > 0` 时按「本路命中实体数 / 本路最大命中实体数」给图路额外加成，
    让命中更多问题实体的切片排得更靠前；默认 0 时与 M24 完全一致。
    `expand_weights` 支持按跳数分别指定扩展权重（多跳扩展），缺省沿用 `expand_weight`。
    `multivec_routes` 为多向量晚期交互近似路，贡献并入 dense 通道以保持
    `contributions` 四分量字段集不变，同时不写入 `dense_rank`（docs/04 §7.19）。
    """

    merged: dict[str, Hit] = {}

    def accumulate(hits: Sequence[Hit], weight: float, channel: str) -> None:
        bonus_scale = 0.0
        if channel == "graph" and graph_bonus > 0 and hits:
            top = max((float(hit.score) for hit in hits), default=0.0)
            if top > 0:
                bonus_scale = graph_bonus / top
        for rank, hit in enumerate(hits, start=1):
            item = merged.get(hit.chunk_id)
            if item is None:
                item = Hit(hit.chunk_id, hit.doc_id, 0.0, snippet=hit.snippet)
                merged[hit.chunk_id] = item
            elif not item.snippet:
                item.snippet = hit.snippet
            if channel == "dense":
                item.dense_rank = rank if not item.dense_rank else min(item.dense_rank, rank)
            elif channel == "sparse":
                item.sparse_rank = rank if not item.sparse_rank else min(item.sparse_rank, rank)
            elif channel in ("graph", "expand"):
                item.graph_rank = rank if not item.graph_rank else min(item.graph_rank, rank)
            contribution = weight / (rrf_k + rank)
            if bonus_scale:
                # 图路加成并入 graph 通道贡献，保持 contributions 字段集不变
                contribution += float(hit.score) * bonus_scale
            item.rrf += contribution
            if channel == "dense":
                item.dense_contrib += contribution
            elif channel == "sparse":
                item.sparse_contrib += contribution
            elif channel == "expand":
                item.expand_contrib += contribution
            elif channel == "multivec":
                item.dense_contrib += contribution
            else:
                item.graph_contrib += contribution

    for hits in dense_routes:
        accumulate(hits, dense_weight, "dense")
    for hits in sparse_routes:
        accumulate(hits, sparse_weight, "sparse")
    for hits in graph_routes:
        accumulate(hits, graph_weight, "graph")
    for index, hits in enumerate(expand_routes):
        weight = expand_weight
        if expand_weights is not None and index < len(expand_weights):
            weight = expand_weights[index]
        accumulate(hits, weight, "expand")
    for hits in multivec_routes:
        accumulate(hits, multivec_weight, "multivec")
    ordered = sorted(
        merged.values(),
        key=lambda item: (
            -item.rrf,
            item.dense_rank or 10**6,
            item.graph_rank or 10**6,
            item.chunk_id,
        ),
    )
    for item in ordered:
        item.score = item.rrf
    return ordered


def fuse(
    dense: Sequence[Hit],
    sparse: Sequence[Hit],
    *,
    rrf_k: int = 60,
    dense_weight: float = 1.0,
    sparse_weight: float = 1.0,
) -> list[Hit]:
    """单路 RRF(d) = Σ w_i / (k + rank_i)；平局按稠密排名、chunkId 升序保证确定。"""

    return fuse_routes(
        [dense],
        [sparse],
        rrf_k=rrf_k,
        dense_weight=dense_weight,
        sparse_weight=sparse_weight,
    )


def adaptive_weights(
    query: str,
    dense_weight: float,
    sparse_weight: float,
) -> tuple[float, float, dict[str, Any]]:
    """按查询特征微调路权重：数字/英文/引号偏稀疏，长语义问句偏稠密。

    只调整稠密与稀疏两路；图谱和扩展路权重保持不变。关闭开关时调用方直接使用原始权重，
    保证融合排序与 M24 完全一致（docs/04 §7.15）。
    """

    text = (query or "").strip()
    features: list[str] = []
    if re.search(r"\d", text):
        features.append("digits")
    if re.search(r"[A-Za-z]", text):
        features.append("latin")
    if QUOTE_PATTERN.search(text):
        features.append("quoted")
    dense_multiplier = 1.0
    sparse_multiplier = 1.0
    if features:
        sparse_multiplier = min(1.0 + ADAPTIVE_SPARSE_STEP * len(features), ADAPTIVE_MAX_MULTIPLIER)
    elif len(text) >= ADAPTIVE_LONG_QUERY_CHARS:
        dense_multiplier = ADAPTIVE_DENSE_MULTIPLIER
    info = {
        "features": features,
        "denseMultiplier": round(dense_multiplier, 3),
        "sparseMultiplier": round(sparse_multiplier, 3),
    }
    return (
        round(dense_weight * dense_multiplier, 6),
        round(sparse_weight * sparse_multiplier, 6),
        info,
    )


def suppress_fused(
    hits: Sequence[Hit],
    contents: dict[str, dict[str, Any]],
    *,
    doc_quota: int,
    simhash_distance: int,
) -> tuple[list[Hit], list[dict[str, Any]]]:
    """抑制同父块与近重复切片，并限制单文档保留条数（docs/04 §7.15）。

    输入需保持融合排序，输出保持排名顺序；空正文切片不参与近重复比较，
    避免上游缺失正文时误伤。被抑制项只进入调试视图，不进入重排候选。
    """

    kept: list[Hit] = []
    suppressed: list[dict[str, Any]] = []
    parent_owner: dict[str, str] = {}
    fingerprints: list[tuple[int, str]] = []
    doc_counts: dict[str, int] = {}

    for hit in hits:
        info = contents.get(hit.chunk_id) or {}
        parent_id = str(info.get("parent_id") or "")
        if parent_id and parent_id in parent_owner:
            suppressed.append(
                {
                    "chunkId": hit.chunk_id,
                    "docId": hit.doc_id,
                    "reason": "duplicate",
                    "duplicateOf": parent_owner[parent_id],
                }
            )
            continue
        fingerprint = _simhash(_normalize_for_simhash(hit.snippet))
        if hit.snippet.strip():
            duplicate_of = next(
                (owner for value, owner in fingerprints if _hamming(value, fingerprint) <= simhash_distance),
                "",
            )
            if duplicate_of:
                suppressed.append(
                    {
                        "chunkId": hit.chunk_id,
                        "docId": hit.doc_id,
                        "reason": "duplicate",
                        "duplicateOf": duplicate_of,
                    }
                )
                continue
        if doc_counts.get(hit.doc_id, 0) >= doc_quota:
            suppressed.append(
                {
                    "chunkId": hit.chunk_id,
                    "docId": hit.doc_id,
                    "reason": "quota",
                    "quota": doc_quota,
                }
            )
            continue
        kept.append(hit)
        doc_counts[hit.doc_id] = doc_counts.get(hit.doc_id, 0) + 1
        if parent_id:
            parent_owner[parent_id] = hit.chunk_id
        if hit.snippet.strip():
            fingerprints.append((fingerprint, hit.chunk_id))
    return kept, suppressed


def _normalize_for_simhash(text: str) -> str:
    return "".join(ch for ch in text.lower() if ch.isalnum())


def _simhash(text: str) -> int:
    """64 位 SimHash：中文按字符二元组取哈希，空文本返回 0。"""

    if not text:
        return 0
    tokens = [text[index:index + 2] for index in range(len(text) - 1)] if len(text) > 1 else [text]
    vector = [0] * 64
    for token in tokens:
        value = int.from_bytes(hashlib.blake2b(token.encode("utf-8"), digest_size=8).digest(), "big")
        for bit in range(64):
            vector[bit] += 1 if (value >> bit) & 1 else -1
    result = 0
    for bit in range(64):
        if vector[bit] > 0:
            result |= 1 << bit
    return result


def _hamming(left: int, right: int) -> int:
    return bin(left ^ right).count("1")


async def retrieve(
    query: str,
    kb_ids: Sequence[str],
    *,
    top_k: int,
    options: RetrievalOptions,
    database: MySqlDatabase,
    embedder: SiliconFlowClient,
    qdrant: QdrantClient,
    bm25: Bm25Store,
    llm: Any | None = None,
    history: Sequence[str] = (),
) -> RetrievalResult:
    scopes = [item for item in kb_ids if item]
    timings: dict[str, int] = {
        "rewrite": 0,
        "decompose": 0,
        "dense": 0,
        "sparse": 0,
        "synonym": 0,
        "graph": 0,
        "fusion": 0,
        "rerank": 0,
        "suppress": 0,
        "layer": 0,
        "multivec": 0,
        "pack": 0,
    }
    degraded: list[str] = []

    # 查询改写先于分解执行：指代/省略问题补全后再拆分（docs/04 §7.2）
    started = time.perf_counter()
    rewrite = await rewrite_query(
        query,
        enabled=options.rewrite_enabled,
        llm_enabled=options.rewrite_llm_enabled,
        llm=llm,
        history=history,
        history_turns=options.rewrite_history_turns,
        min_chars=options.rewrite_min_chars,
        max_multiplier=options.rewrite_max_multiplier,
        timeout_s=options.rewrite_timeout_s,
        cache=(
            get_rewrite_cache(options.rewrite_cache_ttl_s)
            if options.rewrite_enabled and options.rewrite_llm_enabled
            else None
        ),
    )
    timings["rewrite"] = _elapsed(started)
    if rewrite.degraded:
        degraded.append(rewrite.degraded)
    search_query = rewrite.query or query

    # 同义词扩展只扩展稀疏路查询词，不改变稠密检索输入（docs/04 §7.2）
    synonym_terms: list[str] = []
    synonym_matched: list[str] = []
    expansion_text = ""
    if options.rewrite_enabled and options.synonym_enabled:
        synonym_terms, synonym_matched = expand_synonyms(
            search_query,
            options.synonym_map,
            limit=options.synonym_max_expansions,
        )
        expansion_text = build_expansion_text(
            search_query,
            merge_keywords(rewrite.keywords, synonym_terms),
        )

    # 查询分解：复杂问题拆成多个子查询，简单问题保持单路（docs/04 §7.13）
    started = time.perf_counter()
    decomposition = await decompose_query(
        search_query,
        enabled=options.decompose_enabled,
        max_queries=options.decompose_max_queries,
        min_chars=options.decompose_min_chars,
        min_sub_chars=options.decompose_min_sub_chars,
        llm_enabled=options.decompose_llm_enabled,
        llm=llm,
        timeout_s=options.decompose_timeout_s,
    )
    timings["decompose"] = _elapsed(started)
    if decomposition.degraded:
        degraded.append(decomposition.degraded)
    sub_queries = decomposition.queries or [search_query]
    # 图路由使用全部子查询的实体，覆盖复合问句中的每个意图（docs/04 §7.14）
    graph_entities = (
        apply_aliases(
            extract_entities(" ".join(sub_queries), max_entities=options.graph_max_entities),
            options.graph_entity_aliases,
        )
        if options.graph_enabled
        else []
    )
    # 自适应路权重：关闭时沿用配置权重，融合排序与 M24 保持一致（docs/04 §7.15）
    dense_weight = options.dense_weight
    sparse_weight = options.sparse_weight
    adaptive_info: dict[str, Any] = {
        "features": [],
        "denseMultiplier": 1.0,
        "sparseMultiplier": 1.0,
    }
    if options.fusion_adaptive_enabled:
        dense_weight, sparse_weight, adaptive_info = adaptive_weights(search_query, dense_weight, sparse_weight)

    # 多向量晚期交互近似：改写问题、子查询与同义扩展文本各自成为查询向量（docs/04 §7.19）
    multivec_texts = (
        build_query_texts(
            search_query,
            sub_queries,
            expansion_text,
            max_queries=options.multivec_max_queries,
        )
        if options.multivec_enabled
        else []
    )

    # 稠密、稀疏、同义扩展、图路由与多向量相互独立，并发召回以缩短深度路径首 token 延迟（docs/03 §12.4）；
    # 多路时同一阶段内所有子查询也并发执行。
    (
        (dense_result, dense_ms),
        (sparse_result, sparse_ms),
        (graph_result, graph_ms),
        (synonym_hits, synonym_ms),
        (multivec_result, multivec_ms),
    ) = await asyncio.gather(
        _timed(_dense_routes(sub_queries, scopes, options, embedder, qdrant)),
        _timed(_sparse_routes(sub_queries, scopes, options, bm25)),
        _timed(_graph_route(graph_entities, scopes, options, database)),
        _timed(_synonym_route(expansion_text, scopes, options, bm25)),
        _timed(_multivec_route(multivec_texts, scopes, options, embedder, qdrant)),
    )
    dense_routes, dense_ok = dense_result
    sparse_routes, sparse_flag = sparse_result
    graph_hits, graph_ok = graph_result
    multivec_hits, multivec_info, multivec_ok = multivec_result
    timings["dense"] = dense_ms
    timings["sparse"] = sparse_ms
    timings["graph"] = graph_ms
    timings["synonym"] = synonym_ms
    timings["multivec"] = multivec_ms
    if not dense_ok:
        degraded.append("dense_failed")
    if sparse_flag:
        degraded.append(sparse_flag)
    if not graph_ok:
        degraded.append("graph_failed")
    if not multivec_ok:
        degraded.append("multivec_failed")

    started = time.perf_counter()
    fused = fuse_routes(
        dense_routes,
        sparse_routes,
        rrf_k=options.rrf_k,
        dense_weight=dense_weight,
        sparse_weight=sparse_weight,
        graph_routes=[graph_hits],
        graph_weight=options.graph_weight,
        graph_bonus=options.graph_bonus,
        multivec_routes=[multivec_hits],
        multivec_weight=options.multivec_weight,
    )
    # 先从融合头部取种子做邻居扩展（默认 1 跳，可配置 2 跳），再把扩展路并入融合（docs/04 §7.14、§7.16）
    expanded_routes: list[list[Hit]] = []
    expanded: list[Hit] = []
    if options.graph_enabled and options.graph_expand_enabled and fused:
        seeds = [hit.chunk_id for hit in fused[: max(1, options.graph_expand_seeds)]]
        expanded_routes, expand_ok = await _graph_expand(seeds, scopes, options, database)
        if not expand_ok and "graph_failed" not in degraded:
            degraded.append("graph_failed")
        expanded = [hit for route in expanded_routes for hit in route]
    # 同义扩展路与图扩展共用 expand 通道；权重按各自衰减独立配置（docs/04 §7.2、§7.16）
    extra_routes = list(expanded_routes)
    extra_weights = [
        options.graph_weight * options.graph_expand_decay**hop
        for hop in range(1, len(expanded_routes) + 1)
    ]
    if synonym_hits:
        extra_routes.append(synonym_hits)
        extra_weights.append(round(sparse_weight * options.synonym_weight, 6))
    if extra_routes:
        fused = fuse_routes(
            dense_routes,
            sparse_routes,
            rrf_k=options.rrf_k,
            dense_weight=dense_weight,
            sparse_weight=sparse_weight,
            graph_routes=[graph_hits],
            graph_weight=options.graph_weight,
            graph_bonus=options.graph_bonus,
            expand_routes=extra_routes,
            expand_weight=options.graph_weight * options.graph_expand_decay,
            expand_weights=extra_weights,
            multivec_routes=[multivec_hits],
            multivec_weight=options.multivec_weight,
        )
    timings["fusion"] = _elapsed(started)

    candidate_ids = list(
        {
            hit.chunk_id
            for routes in [*dense_routes, *sparse_routes, graph_hits, expanded, synonym_hits, multivec_hits]
            for hit in routes
        }
    )
    contents = await _load_contents(database, candidate_ids)
    for hit in (
        hit
        for routes in [
            *dense_routes,
            *sparse_routes,
            graph_hits,
            expanded,
            synonym_hits,
            multivec_hits,
            fused,
        ]
        for hit in routes
    ):
        info = contents.get(hit.chunk_id, {})
        hit.snippet = _snippet(str(info.get("content") or ""))

    # 同父块/近重复抑制与单文档配额，需在正文回填后执行（docs/04 §7.15）
    started = time.perf_counter()
    suppressed: list[dict[str, Any]] = []
    # 父块聚合基于抑制前的完整融合结果，避免同父块只留一条后丢失父块强度
    fused_all = fused
    if options.fusion_dedupe_enabled:
        fused, suppressed = suppress_fused(
            fused,
            contents,
            doc_quota=options.fusion_doc_quota,
            simhash_distance=options.fusion_simhash_distance,
        )
    timings["suppress"] = _elapsed(started)

    # 分层检索：先在父块层聚合排序，再对入选父块补齐邻近兄弟切片（docs/04 §7.17）
    started = time.perf_counter()
    layer_info = _layer_default_info(options)
    if options.layer_enabled and fused:
        layer_info, sibling_hits, layer_ok = await _layer_expand(
            fused_all, fused, contents, options, database
        )
        if not layer_ok:
            degraded.append("layer_failed")
        if sibling_hits:
            fused = _merge_layer(fused, sibling_hits)
    timings["layer"] = _elapsed(started)

    # 候选池先按配置裁剪，多路召回时避免融合池无限膨胀（docs/04 §7.13）
    fused_top = fused[: max(1, options.candidate_pool)]

    # 只把排序靠前的候选送入重排，控制外部接口耗时（docs/03 §12.4）
    rerank_pool = fused_top[: max(1, min(options.rerank_candidates, len(fused_top)))]
    started = time.perf_counter()
    reranked, rerank_ok = await _rerank(search_query, rerank_pool, options, embedder)
    timings["rerank"] = _elapsed(started)
    if not rerank_ok:
        degraded.append("rerank_failed")

    started = time.perf_counter()
    selected = _select(reranked, fused_top, top_k, options, rerank_ok)
    titles = await _load_titles(database, {hit.doc_id for hit in selected})
    for rank, hit in enumerate(selected, start=1):
        info = contents.get(hit.chunk_id, {})
        hit.title = titles.get(hit.doc_id, "")
        hit.page = info.get("page_start") if isinstance(info.get("page_start"), int) else hit.page
        hit.score = hit.score if rerank_ok else _fallback_score(fused_top, hit, rank)
    await _attach_parents(database, selected, contents)
    timings["pack"] = _elapsed(started)

    dense_flat = _flatten(dense_routes, options.dense_top_k, "dense")
    sparse_flat = _flatten(sparse_routes, options.sparse_top_k, "sparse")
    fusion_info = {
        "adaptiveEnabled": options.fusion_adaptive_enabled,
        "dedupeEnabled": options.fusion_dedupe_enabled,
        "denseWeight": round(dense_weight, 4),
        "sparseWeight": round(sparse_weight, 4),
        "features": list(adaptive_info.get("features") or []),
        "denseMultiplier": adaptive_info.get("denseMultiplier", 1.0),
        "sparseMultiplier": adaptive_info.get("sparseMultiplier", 1.0),
        "docQuota": options.fusion_doc_quota,
        "simhashDistance": options.fusion_simhash_distance,
        "suppressedCount": len(suppressed),
        "suppressed": suppressed,
    }
    graph_info = {
        "enabled": options.graph_enabled,
        "hops": max(1, min(2, options.graph_expand_hops)),
        "hopCounts": [len(route) for route in expanded_routes],
        "minWeight": round(options.graph_min_weight, 4),
        "aliasCount": len(options.graph_entity_aliases),
        "bonus": round(options.graph_bonus, 4),
    }
    rewrite_info = {
        "enabled": options.rewrite_enabled,
        "triggered": rewrite.triggered,
        "method": rewrite.method,
        "original": query,
        "rewritten": search_query,
        "keywords": list(rewrite.keywords),
        "cacheHit": rewrite.cache_hit,
        "synonymEnabled": options.synonym_enabled,
        "synonymWeight": round(options.synonym_weight, 4),
        "synonymMatched": synonym_matched,
        "synonymTerms": synonym_terms,
        "synonymHits": len(synonym_hits),
        "expansionQuery": expansion_text,
    }
    multivec_info["hitCount"] = len(multivec_hits)
    multivec_info["timings"] = timings["multivec"]
    logger.info(
        "retrieval_finished",
        extra={
            "event": "retrieval",
            "kbCount": len(scopes),
            "rewriteMethod": rewrite.method,
            "rewriteTriggered": rewrite.triggered,
            "synonymTermCount": len(synonym_terms),
            "synonymHitCount": len(synonym_hits),
            "subQueryCount": len(sub_queries),
            "decomposeMethod": decomposition.method,
            "graphEntityCount": len(graph_entities),
            "graphCount": len(graph_hits),
            "graphExpandedCount": len(expanded),
            "multiVecQueryCount": len(multivec_texts),
            "multiVecDocCount": multivec_info.get("docVectorCount", 0),
            "multiVecHitCount": len(multivec_hits),
            "denseCount": len(dense_flat),
            "sparseCount": len(sparse_flat),
            "fusedCount": len(fused),
            "suppressedCount": len(suppressed),
            "layerSiblingCount": layer_info["siblingCount"],
            "fusionFeatures": fusion_info["features"],
            "rerankedCount": len(selected),
            "degraded": degraded,
            "timings": timings,
        },
    )
    return RetrievalResult(
        rewritten=search_query,
        dense=dense_flat,
        sparse=sparse_flat,
        fused=fused_top,
        reranked=selected,
        timings=timings,
        degraded=degraded,
        sub_queries=sub_queries,
        decompose_method=decomposition.method,
        graph=graph_hits,
        graph_expanded=expanded,
        graph_entities=graph_entities,
        fusion=fusion_info,
        graph_info=graph_info,
        layer_info=layer_info,
        rewrite_info=rewrite_info,
        multivec_info=multivec_info,
    )


async def _graph_route(
    entities: Sequence[str],
    scopes: Sequence[str],
    options: RetrievalOptions,
    database: MySqlDatabase,
) -> tuple[list[Hit], bool]:
    """问题实体直达：按共享实体数排序，作为图谱路参与 RRF（docs/04 §7.14）。"""

    if not options.graph_enabled or not entities or not scopes:
        return [], True
    try:
        rows = await query_entities(
            database,
            entities,
            scopes,
            limit=options.graph_top_k,
            min_weight=options.graph_min_weight,
        )
    except DatabaseUnavailable as exc:
        logger.warning("graph_query_failed: %s", exc, extra={"event": "graph_query_failed"})
        return [], False
    hits = [Hit(chunk_id=row.chunk_id, doc_id=row.doc_id, score=row.score) for row in rows]
    for rank, hit in enumerate(hits, start=1):
        hit.graph_rank = rank
    return hits, True


async def _graph_expand(
    seeds: Sequence[str],
    scopes: Sequence[str],
    options: RetrievalOptions,
    database: MySqlDatabase,
) -> tuple[list[list[Hit]], bool]:
    """邻居扩展：按跳数逐层扩散，每跳结果独立成路并随跳数衰减（docs/04 §7.14、§7.16）。

    `graph_expand_hops=1` 时与 M24 的单次扩展完全一致：第一跳不过滤种子切片。
    第二跳会排除种子与第一跳命中，避免重复计入与自环。
    """

    if not options.graph_enabled or not options.graph_expand_enabled or not seeds:
        return [], True
    hops = max(1, min(2, options.graph_expand_hops))
    routes: list[list[Hit]] = []
    current = list(seeds)
    excluded: set[str] = set()
    for hop in range(1, hops + 1):
        try:
            rows = await expand_neighbors(
                database,
                current,
                scopes,
                limit=options.graph_expand_limit,
                min_weight=options.graph_min_weight,
            )
        except DatabaseUnavailable as exc:
            logger.warning("graph_expand_failed: %s", exc, extra={"event": "graph_expand_failed"})
            return routes, False
        hits: list[Hit] = []
        next_seeds: list[str] = []
        for row in rows:
            if row.chunk_id in excluded:
                continue
            hits.append(
                Hit(
                    chunk_id=row.chunk_id,
                    doc_id=row.doc_id,
                    score=round(row.score * options.graph_expand_decay**hop, 4),
                )
            )
            next_seeds.append(row.chunk_id)
        for rank, hit in enumerate(hits, start=1):
            hit.graph_rank = rank
        routes.append(hits)
        excluded.update(next_seeds)
        # 第一跳结束后把种子纳入排除集，保证第二跳不回跳
        excluded.update(current)
        if not next_seeds:
            break
        current = next_seeds
    return routes, True


def _layer_default_info(options: RetrievalOptions) -> dict[str, Any]:
    return {
        "enabled": options.layer_enabled,
        "parentTopK": options.layer_parent_top_k,
        "parentCount": 0,
        "selectedParentCount": 0,
        "siblingLimit": options.layer_sibling_limit,
        "siblingWeight": round(options.layer_sibling_weight, 4),
        "siblingCount": 0,
        "parents": [],
    }


async def _layer_expand(
    fused_all: Sequence[Hit],
    retained: Sequence[Hit],
    contents: dict[str, dict[str, Any]],
    options: RetrievalOptions,
    database: MySqlDatabase,
) -> tuple[dict[str, Any], list[Hit], bool]:
    """父块层聚合 + 父块内兄弟切片补齐（docs/04 §7.17）。

    `fused_all` 是抑制前的融合结果，用于按 `parent_id` 聚合父块强度；
    `retained` 是抑制后的候选，兄弟切片只在其中不存在的切片里补齐，
    避免把同父块抑制掉的切片原样加回来。
    """

    info = _layer_default_info(options)
    parents: dict[str, dict[str, Any]] = {}
    for hit in fused_all:
        row = contents.get(hit.chunk_id) or {}
        parent_id = str(row.get("parent_id") or "")
        if not parent_id or parent_id == hit.chunk_id:
            continue
        entry = parents.get(parent_id)
        if entry is None:
            entry = {"parentId": parent_id, "score": 0.0, "childHits": 0, "bestSeq": None}
            parents[parent_id] = entry
        entry["childHits"] += 1
        if hit.rrf > float(entry["score"]):
            entry["score"] = hit.rrf
            entry["bestSeq"] = row.get("seq") if isinstance(row.get("seq"), int) else None
    info["parentCount"] = len(parents)
    ranked = sorted(
        parents.values(),
        key=lambda item: (-float(item["score"]), str(item["parentId"])),
    )[: max(1, options.layer_parent_top_k)]
    if not ranked:
        return info, [], True

    placeholders = ", ".join(["%s"] * len(ranked))
    try:
        rows = await database.query(
            f"SELECT chunk_id, doc_id, parent_id, seq, content, page_start, heading_path "
            f"FROM chunk_meta WHERE parent_id IN ({placeholders}) AND level = 1 AND enabled = 1 "
            f"ORDER BY parent_id, seq",
            [str(item["parentId"]) for item in ranked],
        )
    except DatabaseUnavailable as exc:
        logger.warning("layer_expand_failed: %s", exc, extra={"event": "layer_expand_failed"})
        info["selectedParentCount"] = len(ranked)
        return info, [], False

    grouped: dict[str, list[dict[str, Any]]] = {}
    for row in rows:
        grouped.setdefault(str(row.get("parent_id") or ""), []).append(row)

    existing = {hit.chunk_id for hit in retained}
    selected: list[dict[str, Any]] = []
    siblings: list[Hit] = []
    for entry in ranked:
        parent_id = str(entry["parentId"])
        best_seq = entry["bestSeq"]
        candidates = [
            row for row in grouped.get(parent_id, []) if str(row.get("chunk_id")) not in existing
        ]
        if isinstance(best_seq, int):
            candidates.sort(
                key=lambda row: (
                    abs(int(row.get("seq") or 0) - best_seq),
                    int(row.get("seq") or 0),
                )
            )
        else:
            candidates.sort(key=lambda row: int(row.get("seq") or 0))
        chosen = candidates[: max(0, options.layer_sibling_limit)]
        score = round(float(entry["score"]) * options.layer_sibling_weight, 6)
        for row in chosen:
            chunk_id = str(row.get("chunk_id") or "")
            if not chunk_id:
                continue
            content = str(row.get("content") or "")
            hit = Hit(
                chunk_id=chunk_id,
                doc_id=str(row.get("doc_id") or ""),
                score=score,
                snippet=_snippet(content),
                parent_id=parent_id,
                rrf=score,
                expand_contrib=score,
            )
            hit.heading_path = str(row.get("heading_path") or "")
            siblings.append(hit)
            contents[chunk_id] = dict(row)
        selected.append(
            {
                "parentId": parent_id,
                "score": round(float(entry["score"]), 6),
                "childHits": int(entry["childHits"]),
                "siblings": len(chosen),
            }
        )
        existing.update(str(row.get("chunk_id")) for row in chosen)

    info["selectedParentCount"] = len(selected)
    info["siblingCount"] = len(siblings)
    info["parents"] = selected
    return info, siblings, True


def _merge_layer(fused: Sequence[Hit], siblings: Sequence[Hit]) -> list[Hit]:
    """把兄弟切片并入抑制后的候选，按 RRF 重新排序（docs/04 §7.17）。"""

    ordered = sorted(
        [*fused, *siblings],
        key=lambda item: (-item.rrf, item.dense_rank or 10**6, item.chunk_id),
    )
    for item in ordered:
        item.score = item.rrf
    return ordered


async def _dense_routes(
    queries: Sequence[str],
    scopes: Sequence[str],
    options: RetrievalOptions,
    embedder: SiliconFlowClient,
    qdrant: QdrantClient,
) -> tuple[list[list[Hit]], bool]:
    """每个子查询一批嵌入向量、并发检索各知识库；返回按路分组的排名。"""

    empty: list[list[Hit]] = [[] for _ in queries]
    if not scopes or not embedder.ready or not qdrant.enabled:
        return empty, False
    try:
        vectors = await embedder.embed(list(queries))
    except EmbeddingError as exc:
        logger.warning("dense_embed_failed: %s", exc, extra={"event": "dense_embed_failed"})
        return empty, False
    if len(vectors) != len(queries):
        logger.warning(
            "dense_embed_mismatch",
            extra={"event": "dense_embed_mismatch", "expected": len(queries), "actual": len(vectors)},
        )
        return empty, False

    async def search_one(vector: Sequence[float], kb_id: str) -> list[dict[str, Any]]:
        try:
            return await qdrant.search(alias_name(kb_id), vector, kb_id=kb_id, limit=options.dense_top_k)
        except QdrantError as exc:
            logger.warning("dense_search_failed: %s", exc, extra={"event": "dense_search_failed", "kbId": kb_id})
            return []

    results = await asyncio.gather(
        *(search_one(vectors[index], kb_id) for index in range(len(queries)) for kb_id in scopes)
    )
    routes: list[list[Hit]] = []
    cursor = 0
    for _ in queries:
        hits: list[Hit] = []
        for kb_id in scopes:
            rows = results[cursor]
            cursor += 1
            for row in rows:
                payload = row.get("payload") or {}
                chunk_id = str(payload.get("chunk_id") or "")
                if not chunk_id:
                    continue
                hits.append(
                    Hit(
                        chunk_id=chunk_id,
                        doc_id=str(payload.get("doc_id") or kb_id),
                        score=float(row.get("score") or 0.0),
                    )
                )
        routes.append(_rank_route(hits, options.dense_top_k, "dense"))
    return routes, any(routes) or not scopes


async def _sparse_routes(
    queries: Sequence[str],
    scopes: Sequence[str],
    options: RetrievalOptions,
    bm25: Bm25Store,
) -> tuple[list[list[Hit]], str | None]:
    if not scopes:
        return [[] for _ in queries], "sparse_failed"
    missing = True
    for kb_id in scopes:
        version = bm25.active_version(kb_id)
        if version is not None and bm25.has_shards(kb_id, version):
            missing = False
    results = await asyncio.gather(
        *(
            asyncio.to_thread(bm25.search, kb_id, query, options.sparse_top_k)
            for query in queries
            for kb_id in scopes
        )
    )
    routes: list[list[Hit]] = []
    cursor = 0
    for _ in queries:
        hits: list[Hit] = []
        for kb_id in scopes:
            rows = results[cursor]
            cursor += 1
            for row in rows:
                hits.append(Hit(chunk_id=row.chunk_id, doc_id=row.doc_id or kb_id, score=float(row.score)))
        routes.append(_rank_route(hits, options.sparse_top_k, "sparse"))
    return routes, "bm25_missing" if missing else None


async def _synonym_route(
    expansion_text: str,
    scopes: Sequence[str],
    options: RetrievalOptions,
    bm25: Bm25Store,
) -> list[Hit]:
    """同义词扩展路：仅走稀疏检索，作为扩展路参与融合（docs/04 §7.2）。"""

    if not expansion_text or not scopes:
        return []
    routes, _ = await _sparse_routes([expansion_text], scopes, options, bm25)
    return routes[0] if routes else []


async def _multivec_route(
    texts: Sequence[str],
    scopes: Sequence[str],
    options: RetrievalOptions,
    embedder: SiliconFlowClient,
    qdrant: QdrantClient,
) -> tuple[list[Hit], dict[str, Any], bool]:
    """多向量晚期交互近似路：多查询向量 × 父块子切片向量做 MaxSim（docs/04 §7.19）。

    文档侧复用入库时已有的单向量索引：先按主查询取回候选切片的向量，
    再按 payload.parent_id 把同父块的子切片向量聚成文档向量集合。
    """

    info: dict[str, Any] = {
        "enabled": options.multivec_enabled,
        "queryCount": len(texts),
        "queryVectors": list(texts),
        "docTopK": options.multivec_doc_top_k,
        "docVectorCount": 0,
        "parentGroups": 0,
        "hitCount": 0,
        "weight": round(options.multivec_weight, 4),
        "minScore": round(options.multivec_min_score, 4),
        "reason": "",
        "maxsimHits": [],
    }
    if not options.multivec_enabled or not texts:
        return [], info, True
    if not scopes or not embedder.ready or not qdrant.enabled:
        info["reason"] = "unavailable"
        return [], info, False
    try:
        vectors = await embedder.embed(list(texts))
    except EmbeddingError as exc:
        logger.warning("multivec_embed_failed: %s", exc, extra={"event": "multivec_embed_failed"})
        info["reason"] = "embed_failed"
        return [], info, False
    if not vectors:
        info["reason"] = "embed_empty"
        return [], info, False

    async def search_one(kb_id: str) -> tuple[list[dict[str, Any]], bool]:
        try:
            return (
                await qdrant.search(
                    alias_name(kb_id),
                    vectors[0],
                    kb_id=kb_id,
                    limit=options.multivec_doc_top_k,
                    with_vector=True,
                ),
                True,
            )
        except QdrantError as exc:
            logger.warning(
                "multivec_search_failed: %s",
                exc,
                extra={"event": "multivec_search_failed", "kbId": kb_id},
            )
            return [], False

    batches = await asyncio.gather(*(search_one(kb_id) for kb_id in scopes))
    if not any(ok for _, ok in batches):
        info["reason"] = "search_failed"
        return [], info, False
    documents = collect_documents([row for rows, _ in batches for row in rows])
    if not documents:
        info["reason"] = "no_vector"
        return [], info, True
    scored, parents = maxsim_documents(
        vectors,
        documents,
        min_score=options.multivec_min_score,
        limit=options.multivec_doc_top_k,
    )
    hits = [Hit(chunk_id=item.chunk_id, doc_id=item.doc_id, score=item.score) for item in scored]
    info["docVectorCount"] = len(documents)
    info["parentGroups"] = parents
    info["hitCount"] = len(hits)
    info["maxsimHits"] = [
        {
            "chunkId": item.chunk_id,
            "score": round(item.score, 4),
            "queryIndex": item.query_index,
            "childCount": item.child_count,
        }
        for item in scored[:5]
    ]
    return hits, info, True


def _rank_route(hits: Sequence[Hit], limit: int, channel: str) -> list[Hit]:
    """路由内去重、排序并截断，同时写入该路排名供 RRF 使用。"""

    best: dict[str, Hit] = {}
    for hit in hits:
        current = best.get(hit.chunk_id)
        if current is None or hit.score > current.score:
            best[hit.chunk_id] = hit
    ordered = sorted(best.values(), key=lambda item: (-item.score, item.chunk_id))[:limit]
    for rank, hit in enumerate(ordered, start=1):
        if channel == "dense":
            hit.dense_rank = rank
        else:
            hit.sparse_rank = rank
    return ordered


def _flatten(routes: Sequence[Sequence[Hit]], limit: int, channel: str) -> list[Hit]:
    """把多路结果合并成调试视图所需的单列表，按分数去重取前 limit 条。"""

    best: dict[str, Hit] = {}
    for hits in routes:
        for hit in hits:
            current = best.get(hit.chunk_id)
            if current is None or hit.score > current.score:
                best[hit.chunk_id] = Hit(
                    chunk_id=hit.chunk_id,
                    doc_id=hit.doc_id,
                    score=hit.score,
                    snippet=hit.snippet,
                )
    ordered = sorted(best.values(), key=lambda item: (-item.score, item.chunk_id))[:limit]
    for rank, hit in enumerate(ordered, start=1):
        if channel == "dense":
            hit.dense_rank = rank
        else:
            hit.sparse_rank = rank
    return ordered


async def _rerank(
    query: str,
    fused: Sequence[Hit],
    options: RetrievalOptions,
    embedder: SiliconFlowClient,
) -> tuple[list[Hit], bool]:
    if not fused:
        return [], True
    if not embedder.rerank_ready:
        return list(fused), False
    documents = [hit.snippet or hit.chunk_id for hit in fused]
    try:
        ranked = await embedder.rerank(query, documents, len(documents))
    except EmbeddingError as exc:
        logger.warning("rerank_failed: %s", exc, extra={"event": "rerank_failed"})
        return list(fused), False
    if not ranked:
        return list(fused), False
    output: list[Hit] = []
    seen: set[str] = set()
    for index, score in ranked:
        if index < 0 or index >= len(fused):
            continue
        hit = fused[index]
        if hit.chunk_id in seen:
            continue
        seen.add(hit.chunk_id)
        output.append(Hit(chunk_id=hit.chunk_id, doc_id=hit.doc_id, score=float(score), snippet=hit.snippet,
                          dense_rank=hit.dense_rank, sparse_rank=hit.sparse_rank, rrf=hit.rrf))
    return output, bool(output)


def _select(
    reranked: Sequence[Hit],
    fused: Sequence[Hit],
    top_k: int,
    options: RetrievalOptions,
    rerank_ok: bool,
) -> list[Hit]:
    if rerank_ok:
        kept = [hit for hit in reranked if hit.score >= options.rerank_min_score]
        # 没有任何片段达到相关性阈值时直接返回空，避免把 RRF 低分噪声当引用展示
        if not kept:
            return []
        selected = list(kept[:top_k])
        if len(selected) < 3:
            chosen = {hit.chunk_id for hit in selected}
            for hit in fused:
                if len(selected) >= min(3, top_k):
                    break
                if hit.chunk_id in chosen:
                    continue
                selected.append(Hit(chunk_id=hit.chunk_id, doc_id=hit.doc_id, score=hit.rrf, snippet=hit.snippet,
                                    dense_rank=hit.dense_rank, sparse_rank=hit.sparse_rank, rrf=hit.rrf))
                chosen.add(hit.chunk_id)
        return selected
    return [
        Hit(chunk_id=hit.chunk_id, doc_id=hit.doc_id, score=hit.rrf, snippet=hit.snippet,
            dense_rank=hit.dense_rank, sparse_rank=hit.sparse_rank, rrf=hit.rrf)
        for hit in reranked[:top_k]
    ]


def _fallback_score(fused: Sequence[Hit], hit: Hit, rank: int) -> float:
    best = max((item.rrf for item in fused), default=0.0)
    if best <= 0:
        return round(1.0 / (rank + 1), 4)
    return round(hit.rrf / best, 4)


async def _load_contents(database: MySqlDatabase, chunk_ids: Sequence[str]) -> dict[str, dict[str, Any]]:
    if not chunk_ids:
        return {}
    placeholders = ", ".join(["%s"] * len(chunk_ids))
    try:
        rows = await database.query(
            f"SELECT chunk_id, doc_id, content, page_start, parent_id, level, heading_path, seq "
            f"FROM chunk_meta WHERE chunk_id IN ({placeholders}) AND enabled = 1",
            list(chunk_ids),
        )
    except DatabaseUnavailable:
        return {}
    return {str(row["chunk_id"]): row for row in rows}


async def _attach_parents(
    database: MySqlDatabase,
    hits: Sequence[Hit],
    contents: dict[str, dict[str, Any]],
) -> None:
    """按 `parent_id` 批量回填父块文本；父块缺失或禁用时回退子块文本（docs/04 §7.7）。"""

    parent_ids: set[str] = set()
    child_texts: dict[str, str] = {}
    for hit in hits:
        info = contents.get(hit.chunk_id, {})
        parent_id = str(info.get("parent_id") or hit.chunk_id)
        hit.parent_id = parent_id
        hit.heading_path = str(info.get("heading_path") or "")
        child_text = str(info.get("content") or "")
        child_texts[hit.chunk_id] = child_text
        if parent_id and parent_id != hit.chunk_id:
            parent_ids.add(parent_id)

    parents = await _load_parents(database, parent_ids)
    for hit in hits:
        child_text = child_texts.get(hit.chunk_id, "")
        parent = parents.get(hit.parent_id)
        if parent is not None:
            text = str(parent.get("content") or "")
            if text:
                hit.context = _truncate_parent(text, child_text)
            if not hit.heading_path:
                hit.heading_path = str(parent.get("heading_path") or "")
            if hit.page is None and isinstance(parent.get("page_start"), int):
                hit.page = parent["page_start"]
        if not hit.context:
            hit.context = child_text or hit.snippet


async def _load_parents(database: MySqlDatabase, parent_ids: set[str]) -> dict[str, dict[str, Any]]:
    if not parent_ids:
        return {}
    ids = list(parent_ids)
    placeholders = ", ".join(["%s"] * len(ids))
    try:
        rows = await database.query(
            f"SELECT chunk_id, content, heading_path, page_start FROM chunk_meta "
            f"WHERE chunk_id IN ({placeholders}) AND enabled = 1 AND level = 0",
            ids,
        )
    except DatabaseUnavailable:
        return {}
    return {str(row["chunk_id"]): row for row in rows}


def _truncate_parent(text: str, child_text: str, limit: int = PARENT_CHARS) -> str:
    """父块超长时围绕命中子块截断，保留命中段落（docs/04 §7.7 第 5 条）。"""

    if len(text) <= limit:
        return text
    anchor = " ".join(child_text.split())[:80]
    index = text.find(anchor) if anchor else -1
    start = max(0, index - limit // 3) if index >= 0 else 0
    end = min(len(text), start + limit)
    if end - start < limit:
        start = max(0, end - limit)
    prefix = "…" if start > 0 else ""
    suffix = "…" if end < len(text) else ""
    return prefix + text[start:end] + suffix


async def _load_titles(database: MySqlDatabase, doc_ids: set[str]) -> dict[str, str]:
    if not doc_ids:
        return {}
    ids = list(doc_ids)
    placeholders = ", ".join(["%s"] * len(ids))
    try:
        rows = await database.query(
            f"SELECT id, name FROM document WHERE id IN ({placeholders})",
            ids,
        )
    except DatabaseUnavailable:
        return {}
    return {str(row["id"]): str(row.get("name") or "") for row in rows}


def _snippet(content: str) -> str:
    compact = " ".join(content.split())
    return compact[:SNIPPET_CHARS]


def _elapsed(started: float) -> int:
    return int((time.perf_counter() - started) * 1000)


async def _timed(awaitable: Any) -> tuple[Any, int]:
    """记录单个协程的耗时，用于并发召回时仍保留各路独立耗时。"""

    started = time.perf_counter()
    result = await awaitable
    return result, _elapsed(started)
