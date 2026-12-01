"""RAG 内部接口：I-03 入库索引与 I-07 召回调试（docs/05 §13.3、§13.4）。"""

from __future__ import annotations

import json
import logging
import queue
import threading
from typing import Any

from fastapi import APIRouter, Depends, File, Form, UploadFile
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field
from starlette.concurrency import run_in_threadpool

from agenthub_ai.api.deps import require_internal_token
from agenthub_ai.api.route import get_llm_client
from agenthub_ai.infra.db import get_database
from agenthub_ai.infra.errors import ApiError, build_envelope
from agenthub_ai.rag.deps import get_bm25, get_embedder, get_qdrant
from agenthub_ai.rag.ingest.service import IngestError, index_document
from agenthub_ai.rag.ocr.service import OcrError, OcrUnavailableError, extract_pdf_text
from agenthub_ai.rag.retrieve.service import RetrievalOptions, retrieve
from agenthub_ai.settings import get_settings

router = APIRouter(
    prefix="/internal/v1",
    tags=["internal"],
    dependencies=[Depends(require_internal_token)],
)
logger = logging.getLogger(__name__)


class IngestIndexRequest(BaseModel):
    traceId: str | None = None
    docId: str = Field(min_length=1)
    kbId: str = Field(min_length=1)
    indexVersion: int = Field(ge=0)


class DebugOptions(BaseModel):
    denseTopK: int | None = None
    sparseTopK: int | None = None
    rerankTopK: int | None = None
    rrfK: int | None = None
    rerankMinScore: float | None = None
    # 查询改写与同义词扩展开关；缺省取 retrieval.rewrite_enabled（docs/04 §7.2）
    rewrite: bool | None = None
    # 查询分解开关；缺省取 retrieval.decompose_enabled（docs/04 §7.13）
    decompose: bool | None = None
    # 图谱增强开关；缺省取 retrieval.graph_enabled（docs/04 §7.14）
    graph: bool | None = None
    # 融合质量增强开关；同时控制自适应权重与近重复抑制（docs/04 §7.15）
    fusion: bool | None = None
    # 分层检索开关；缺省取 retrieval.layer_enabled（docs/04 §7.17）
    layer: bool | None = None
    # 多向量晚期交互近似开关；缺省取 retrieval.multivec_enabled（docs/04 §7.19）
    multivec: bool | None = None


class RetrievalDebugRequest(BaseModel):
    traceId: str | None = None
    userId: str | None = None
    kbIds: list[str] = Field(min_length=1)
    query: str
    topK: int = 5
    # 最近用户轮次，用于指代/短问句改写的上下文补全（docs/04 §7.2）
    history: list[str] | None = None
    options: DebugOptions | None = None


@router.post("/ingest/index")
async def ingest_index(payload: IngestIndexRequest) -> dict[str, Any]:
    try:
        outcome = await index_document(
            payload.docId,
            payload.kbId,
            payload.indexVersion,
            database=get_database(),
            embedder=get_embedder(),
            qdrant=get_qdrant(),
            bm25=get_bm25(),
        )
    except IngestError as exc:
        logger.warning(
            "ingest_failed",
            extra={"event": "ingest_failed", "code": exc.code, "docId": payload.docId},
        )
        raise ApiError(exc.code, exc.message) from exc
    return build_envelope(data=outcome.to_dict())


class _StreamCancelled(Exception):
    """客户端中断 NDJSON 流（用户取消/删除文档）时用于中止 OCR 推理。"""


@router.post("/rag/ocr/extract")
async def rag_ocr_extract(
    file: UploadFile = File(...),
    dpi: int | None = Form(default=None),
    maxPages: int | None = Form(default=None),
    stream: bool = Form(default=False),
) -> Any:
    """扫描件 PDF 文本提取：文本层优先，过稀页面逐页 OCR。

    ``stream=true`` 时返回 NDJSON：每处理完一页输出一条 progress，最后输出 result 或 error，
    供 Java 控制面实时写入页级进度。
    """

    cfg = get_settings().ocr
    if not cfg.enabled:
        raise ApiError(61001, "OCR 能力未开启")
    content = await file.read()
    if not content:
        raise ApiError(61002, "PDF 内容为空")
    if len(content) > cfg.max_bytes:
        raise ApiError(61002, f"PDF 大小不能超过 {cfg.max_bytes} 字节")

    if not stream:
        try:
            result = await run_in_threadpool(
                extract_pdf_text, content, cfg, dpi=dpi, max_pages=maxPages
            )
        except OcrUnavailableError as exc:
            logger.warning("ocr_unavailable", extra={"event": "ocr_unavailable"})
            raise ApiError(61003, exc.message) from exc
        except OcrError as exc:
            logger.warning("ocr_failed", extra={"event": "ocr_failed"})
            raise ApiError(61002, exc.message) from exc
        _log_ocr_done(result)
        return build_envelope(data=result.to_dict())

    events: queue.Queue[tuple[Any, ...]] = queue.Queue()
    cancel_event = threading.Event()

    def progress(processed: int, limit: int, total: int) -> None:
        if cancel_event.is_set():
            raise _StreamCancelled()
        events.put(("progress", processed, limit, total))

    def worker() -> None:
        try:
            result = extract_pdf_text(
                content, cfg, dpi=dpi, max_pages=maxPages, on_progress=progress
            )
            events.put(("result", result))
        except _StreamCancelled:
            # 调用方已断开，停止后续页的 OCR
            events.put(("cancelled",))
        except OcrUnavailableError as exc:
            events.put(("error", 61003, exc.message))
        except OcrError as exc:
            events.put(("error", 61002, exc.message))
        except Exception as exc:  # 兜底，避免流挂起不返回
            events.put(("error", 61002, f"OCR 处理失败: {exc}"))

    async def gen() -> Any:
        threading.Thread(target=worker, name="ocr-stream", daemon=True).start()
        try:
            while True:
                try:
                    item = await run_in_threadpool(events.get, True, 1.0)
                except queue.Empty:
                    continue
                kind = item[0]
                if kind == "progress":
                    yield json.dumps(
                        {"type": "progress", "page": item[1], "pages": item[2], "total": item[3]},
                        ensure_ascii=False,
                    ) + "\n"
                elif kind == "result":
                    _log_ocr_done(item[1])
                    yield json.dumps(
                        {"type": "result", "data": item[1].to_dict()}, ensure_ascii=False
                    ) + "\n"
                    return
                elif kind == "cancelled":
                    logger.info("ocr_stream_cancelled", extra={"event": "ocr_stream_cancelled"})
                    return
                else:
                    logger.warning(
                        "ocr_failed", extra={"event": "ocr_failed", "code": item[1]}
                    )
                    yield json.dumps(
                        {"type": "error", "code": item[1], "message": item[2]},
                        ensure_ascii=False,
                    ) + "\n"
                    return
        finally:
            # 客户端断开（CancelledError）或流结束时，通知工作线程停止 OCR
            cancel_event.set()

    return StreamingResponse(gen(), media_type="application/x-ndjson")


def _log_ocr_done(result: Any) -> None:
    logger.info(
        "ocr_extract_done",
        extra={
            "event": "ocr_extract_done",
            "pageCount": result.page_count,
            "processedPages": result.processed_pages,
            "ocrPages": result.ocr_pages,
            "chars": result.text_chars,
            "truncated": result.truncated,
        },
    )


@router.post("/retrieval/debug")
async def retrieval_debug(payload: RetrievalDebugRequest) -> dict[str, Any]:
    settings = get_settings()
    query = (payload.query or "").strip()
    if not query:
        raise ApiError(30028)
    if len(query) > settings.retrieval.query_max_chars:
        raise ApiError(30028, f"查询内容不能超过 {settings.retrieval.query_max_chars} 字")
    if payload.topK < 1 or payload.topK > 20:
        raise ApiError(30026)
    kb_ids = [item for item in payload.kbIds if item and item.strip()]
    if not kb_ids:
        raise ApiError(30028, "知识库范围不能为空")

    defaults = settings.retrieval
    options = RetrievalOptions(
        dense_top_k=_bound(payload.options.denseTopK if payload.options else None, defaults.dense_top_k, 1, 100),
        sparse_top_k=_bound(payload.options.sparseTopK if payload.options else None, defaults.sparse_top_k, 1, 100),
        rerank_candidates=defaults.rerank_candidates,
        rerank_top_k=_bound(payload.options.rerankTopK if payload.options else None, defaults.rerank_top_k, 1, 50),
        rrf_k=_bound(payload.options.rrfK if payload.options else None, defaults.rrf_k, 1, 200),
        rerank_min_score=(
            payload.options.rerankMinScore
            if payload.options and payload.options.rerankMinScore is not None
            else defaults.rerank_min_score
        ),
        rewrite_enabled=(
            defaults.rewrite_enabled
            if payload.options is None or payload.options.rewrite is None
            else payload.options.rewrite
        ),
        rewrite_llm_enabled=defaults.rewrite_llm_enabled,
        rewrite_timeout_s=defaults.rewrite_timeout_s,
        rewrite_min_chars=defaults.rewrite_min_chars,
        rewrite_max_multiplier=defaults.rewrite_max_multiplier,
        rewrite_history_turns=defaults.rewrite_history_turns,
        rewrite_cache_ttl_s=defaults.rewrite_cache_ttl_s,
        synonym_enabled=defaults.synonym_enabled,
        synonym_map=defaults.synonym_map,
        synonym_max_expansions=defaults.synonym_max_expansions,
        synonym_weight=defaults.synonym_weight,
        candidate_pool=defaults.candidate_pool,
        dense_weight=defaults.dense_weight,
        sparse_weight=defaults.sparse_weight,
        decompose_enabled=(
            defaults.decompose_enabled
            if payload.options is None or payload.options.decompose is None
            else payload.options.decompose
        ),
        decompose_max_queries=defaults.decompose_max_queries,
        decompose_min_chars=defaults.decompose_min_chars,
        decompose_min_sub_chars=defaults.decompose_min_sub_chars,
        decompose_llm_enabled=defaults.decompose_llm_enabled,
        decompose_timeout_s=defaults.decompose_timeout_s,
        graph_enabled=(
            defaults.graph_enabled
            if payload.options is None or payload.options.graph is None
            else payload.options.graph
        ),
        graph_top_k=defaults.graph_top_k,
        graph_weight=defaults.graph_weight,
        graph_expand_enabled=defaults.graph_expand_enabled,
        graph_expand_seeds=defaults.graph_expand_seeds,
        graph_expand_limit=defaults.graph_expand_limit,
        graph_expand_decay=defaults.graph_expand_decay,
        graph_max_entities=defaults.graph_max_entities,
        graph_expand_hops=defaults.graph_expand_hops,
        graph_entity_aliases=defaults.graph_entity_aliases,
        graph_min_weight=defaults.graph_min_weight,
        graph_bonus=defaults.graph_bonus,
        fusion_adaptive_enabled=(
            defaults.fusion_adaptive_enabled
            if payload.options is None or payload.options.fusion is None
            else payload.options.fusion
        ),
        fusion_dedupe_enabled=(
            defaults.fusion_dedupe_enabled
            if payload.options is None or payload.options.fusion is None
            else payload.options.fusion
        ),
        fusion_doc_quota=defaults.fusion_doc_quota,
        fusion_simhash_distance=defaults.fusion_simhash_distance,
        layer_enabled=(
            defaults.layer_enabled
            if payload.options is None or payload.options.layer is None
            else payload.options.layer
        ),
        layer_parent_top_k=defaults.layer_parent_top_k,
        layer_sibling_limit=defaults.layer_sibling_limit,
        layer_sibling_weight=defaults.layer_sibling_weight,
        multivec_enabled=(
            defaults.multivec_enabled
            if payload.options is None or payload.options.multivec is None
            else payload.options.multivec
        ),
        multivec_max_queries=defaults.multivec_max_queries,
        multivec_doc_top_k=defaults.multivec_doc_top_k,
        multivec_weight=defaults.multivec_weight,
        multivec_min_score=defaults.multivec_min_score,
    )
    result = await retrieve(
        query,
        kb_ids,
        top_k=payload.topK,
        options=options,
        database=get_database(),
        embedder=get_embedder(),
        qdrant=get_qdrant(),
        bm25=get_bm25(),
        llm=(
            get_llm_client()
            if defaults.decompose_llm_enabled or defaults.rewrite_llm_enabled
            else None
        ),
        history=payload.history or [],
    )
    return build_envelope(data=result.to_dict())


def _bound(value: int | None, default: int, minimum: int, maximum: int) -> int:
    if value is None:
        return default
    if value < minimum or value > maximum:
        raise ApiError(30026)
    return value
