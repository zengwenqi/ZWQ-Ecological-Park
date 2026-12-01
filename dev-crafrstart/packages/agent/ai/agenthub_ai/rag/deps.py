"""RAG 依赖单例：嵌入、Qdrant、BM25 均按进程复用。"""

from __future__ import annotations

from functools import lru_cache
from pathlib import Path

from agenthub_ai.rag.bm25_index import Bm25Store
from agenthub_ai.rag.embedding import SiliconFlowClient
from agenthub_ai.rag.qdrant import QdrantClient
from agenthub_ai.settings import PROJECT_ROOT, get_settings


@lru_cache(maxsize=1)
def get_embedder() -> SiliconFlowClient:
    return SiliconFlowClient(get_settings().embedding)


@lru_cache(maxsize=1)
def get_qdrant() -> QdrantClient:
    return QdrantClient(get_settings().qdrant)


@lru_cache(maxsize=1)
def get_bm25() -> Bm25Store:
    root = Path(get_settings().retrieval.bm25_root)
    if not root.is_absolute():
        root = PROJECT_ROOT / root
    return Bm25Store(root)


def reset_rag_clients() -> None:
    """测试或配置热更新时清理单例。"""

    get_embedder.cache_clear()
    get_qdrant.cache_clear()
    get_bm25.cache_clear()
