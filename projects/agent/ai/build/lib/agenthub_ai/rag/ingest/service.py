"""入库编排：读取 Java 已生成的切片，向量化后写 Qdrant 与 BM25（docs/04 §6）。

解析与分块仍由 Java 控制面完成（现有 IngestService 已产出 chunk_meta），
智能面负责向量化与索引写入，并通过任务状态回写让前端看到阶段流转。
"""

from __future__ import annotations

import asyncio
import logging
from dataclasses import dataclass

from agenthub_ai.infra.db import DatabaseUnavailable, MySqlDatabase
from agenthub_ai.rag.bm25_index import Bm25Store
from agenthub_ai.rag.embedding import EmbeddingError, SiliconFlowClient
from agenthub_ai.rag.graph import build_document_graph
from agenthub_ai.rag.qdrant import QdrantClient, QdrantError, collection_name, point_id
from agenthub_ai.rag.tables import index_text as table_index_text
from agenthub_ai.settings import get_settings

logger = logging.getLogger(__name__)

CODE_DOC_MISSING = 30017
CODE_EMPTY_CHUNKS = 30011
CODE_EMBED_FAILED = 30013
CODE_QDRANT_FAILED = 30014
CODE_BM25_FAILED = 30015


class IngestError(Exception):
    """入库失败，code 对齐 docs/04 §6.10。"""

    def __init__(self, code: int, message: str) -> None:
        self.code = code
        self.message = message
        super().__init__(message)


@dataclass(slots=True, frozen=True)
class IndexOutcome:
    doc_id: str
    kb_id: str
    index_version: int
    chunk_count: int
    collection: str
    entity_count: int = 0
    link_count: int = 0

    def to_dict(self) -> dict[str, object]:
        return {
            "docId": self.doc_id,
            "kbId": self.kb_id,
            "indexVersion": self.index_version,
            "chunkCount": self.chunk_count,
            "collection": self.collection,
            "entityCount": self.entity_count,
            "linkCount": self.link_count,
        }


async def index_document(
    doc_id: str,
    kb_id: str,
    index_version: int,
    *,
    database: MySqlDatabase,
    embedder: SiliconFlowClient,
    qdrant: QdrantClient,
    bm25: Bm25Store,
) -> IndexOutcome:
    document = await _load_document(database, doc_id)
    if document is None:
        raise IngestError(CODE_DOC_MISSING, "文档不存在或已删除")
    title = str(document.get("name") or "")
    chunks = await _load_chunks(database, doc_id, index_version)
    if not chunks:
        raise IngestError(CODE_EMPTY_CHUNKS, "文档没有可索引的切片")

    settings = get_settings()
    # 表格理解：仅增强 BM25 索引文本，向量与落库内容保持原样（docs/04 §7.20）
    table_count = 0
    bm25_chunks: list[dict[str, object]] = chunks
    if settings.multimodal.table_enabled:
        table_cfg = settings.multimodal
        bm25_chunks = []
        for chunk in chunks:
            original = str(chunk.get("content") or "")
            augmented = table_index_text(
                original,
                min_rows=table_cfg.table_min_rows,
                max_rows=table_cfg.table_max_rows,
                cell_max_chars=table_cfg.table_cell_max_chars,
                max_chars=table_cfg.table_max_chars,
            )
            if augmented != original:
                table_count += 1
            bm25_chunks.append({**chunk, "content": augmented})

    if not embedder.ready:
        raise IngestError(CODE_EMBED_FAILED, "嵌入服务未配置 API Key")
    try:
        vectors = await embedder.embed([str(chunk["content"]) for chunk in chunks])
    except EmbeddingError as exc:
        raise IngestError(CODE_EMBED_FAILED, str(exc)) from exc

    collection = collection_name(kb_id, index_version)
    points = [
        {
            "id": point_id(str(chunk["chunk_id"]), index_version),
            "vector": vector,
            "payload": {
                "kb_id": kb_id,
                "doc_id": doc_id,
                "parent_id": str(chunk.get("parent_id") or chunk["chunk_id"]),
                "chunk_id": str(chunk["chunk_id"]),
                "title": title,
                "page": chunk.get("page_start"),
                "heading_path": str(chunk.get("heading_path") or ""),
                "enabled": True,
                "index_version": index_version,
            },
        }
        for chunk, vector in zip(chunks, vectors, strict=True)
    ]
    try:
        await qdrant.ensure_collection(collection, len(vectors[0]))
        # 重试场景先按 doc_id 清旧点，保证幂等
        await qdrant.delete_by_doc(collection, kb_id, doc_id, index_version)
        written = await qdrant.upsert(collection, points)
    except QdrantError as exc:
        raise IngestError(CODE_QDRANT_FAILED, str(exc)) from exc

    try:
        await asyncio.to_thread(bm25.build_shard, kb_id, index_version, doc_id, bm25_chunks)
    except Exception as exc:  # noqa: BLE001 - bm25s 异常类型不稳定，统一映射为 30008
        raise IngestError(CODE_BM25_FAILED, f"BM25 分片构建失败: {exc}") from exc

    # 实体图谱是增强能力，构建失败只降级图路由，不影响本次入库成功（docs/04 §7.14）
    entity_count = 0
    link_count = 0
    if get_settings().retrieval.graph_enabled:
        try:
            entity_count, link_count = await build_document_graph(
                database,
                kb_id=kb_id,
                doc_id=doc_id,
                index_version=index_version,
                chunks=chunks,
                max_entities=get_settings().retrieval.graph_max_entities,
                aliases=get_settings().retrieval.graph_entity_aliases,
            )
        except DatabaseUnavailable as exc:
            logger.warning(
                "graph_build_failed: %s",
                exc,
                extra={"event": "graph_build_failed", "docId": doc_id, "kbId": kb_id},
            )

    try:
        await qdrant.point_alias(kb_id, collection)
    except QdrantError as exc:
        # 别名失败不影响本次向量写入，但需暴露给调用方排查
        logger.warning(
            "qdrant_alias_failed: %s",
            exc,
            extra={"event": "qdrant_alias_failed", "kbId": kb_id, "collection": collection},
        )

    logger.info(
        "ingest_indexed",
        extra={
            "event": "ingest_indexed",
            "docId": doc_id,
            "kbId": kb_id,
            "indexVersion": index_version,
            "chunkCount": written,
            "collection": collection,
            "entityCount": entity_count,
            "linkCount": link_count,
            "tableCount": table_count,
            "tableEnabled": settings.multimodal.table_enabled,
        },
    )
    return IndexOutcome(
        doc_id=doc_id,
        kb_id=kb_id,
        index_version=index_version,
        chunk_count=written,
        collection=collection,
        entity_count=entity_count,
        link_count=link_count,
    )


async def _load_document(database: MySqlDatabase, doc_id: str) -> dict[str, object] | None:
    try:
        rows = await database.query(
            "SELECT id, kb_id, name FROM document WHERE id = %s AND deleted = 0",
            (doc_id,),
        )
    except DatabaseUnavailable as exc:
        raise IngestError(CODE_DOC_MISSING, f"数据库不可用: {exc}") from exc
    return rows[0] if rows else None


async def _load_chunks(
    database: MySqlDatabase,
    doc_id: str,
    index_version: int,
) -> list[dict[str, object]]:
    try:
        return await database.query(
            "SELECT chunk_id, parent_id, doc_id, kb_id, content, page_start, heading_path "
            "FROM chunk_meta "
            "WHERE doc_id = %s AND index_version = %s AND level = 1 AND enabled = 1 "
            "ORDER BY seq ASC",
            (doc_id, index_version),
        )
    except DatabaseUnavailable as exc:
        raise IngestError(CODE_EMPTY_CHUNKS, f"读取切片失败: {exc}") from exc
