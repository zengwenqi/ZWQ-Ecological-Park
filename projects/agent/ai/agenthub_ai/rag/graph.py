"""轻量实体图谱：实体抽取、图谱构建与图路由查询（docs/04 §7.14）。

图谱不依赖外部图数据库，实体与「切片-实体」边落在 MySQL；构建发生在入库
阶段，检索时用问题实体直达命中，再对融合头部做一跳邻居扩展。任何图谱异常
都只降级该路，不影响稠密/稀疏召回。
"""

from __future__ import annotations

import hashlib
import logging
from dataclasses import dataclass
from typing import Any, Mapping, Sequence

import jieba.posseg as posseg

from agenthub_ai.infra.db import MySqlDatabase

logger = logging.getLogger(__name__)

ENTITY_MIN_CHARS = 2
ENTITY_MAX_CHARS = 32

# 领域概念常被 jieba 标成动词（报销、超标、审批等），因此除名词外也放行 vn/v/eng；
# 通过停用词表压掉泛化动词与疑问词，避免图路由被高频词淹没。
_ALLOWED_FLAGS = frozenset({"vn", "eng", "v"})
_STOPWORDS = frozenset(
    {
        "什么", "多少", "怎么", "怎样", "如何", "哪些", "哪个", "哪里", "是否",
        "可以", "需要", "应该", "能够", "一个", "一下", "这个", "那个", "这些",
        "那些", "我们", "你们", "他们", "以及", "或者", "并且", "但是", "因为",
        "所以", "如果", "那么", "还是", "就是", "已经", "现在", "目前", "时候",
        "问题", "内容", "情况", "相关", "进行", "没有", "不是", "请问", "告诉",
        "说明", "介绍", "要求", "规定", "分别", "另外", "此外", "同时", "还有",
        "顺便", "关于", "对于", "通过", "根据", "按照", "一般", "主要", "包括",
        "属于", "存在", "发生", "实行", "执行", "提供", "完成", "开始", "结束",
        "继续", "保持", "增加", "减少", "提高", "降低", "提交", "支持", "处理",
        "使用", "the", "and", "for", "with", "that", "this", "what", "how",
        "are", "is", "was", "were", "from", "into", "your", "you", "about",
        "can", "could", "should", "would", "please", "tell", "a", "an", "of",
        "to", "in", "on", "by", "or", "be", "as", "at", "it", "its", "if",
        "then", "than", "there", "their", "has", "have", "had", "do", "does",
        "did", "not", "no", "yes",
    }
)


@dataclass(slots=True, frozen=True)
class GraphHit:
    chunk_id: str
    doc_id: str
    score: float


def normalize_entity(text: str) -> str:
    return " ".join((text or "").split()).lower()


def apply_aliases(names: Sequence[str], aliases: Mapping[str, str] | None) -> list[str]:
    """按别名表把同义实体归并到规范名，去重保序（docs/04 §7.16）。

    别名键与规范名都走 `normalize_entity`，因此大小写与空白差异不会漏配；
    未配置别名时原样返回，行为与 M24 一致。
    """

    resolved = [normalize_entity(item) for item in names if normalize_entity(item)]
    if not aliases:
        return resolved
    mapping = {
        normalize_entity(key): normalize_entity(value)
        for key, value in aliases.items()
        if normalize_entity(key) and normalize_entity(value)
    }
    if not mapping:
        return resolved
    output: list[str] = []
    seen: set[str] = set()
    for name in resolved:
        canonical = mapping.get(name, name)
        if canonical in seen:
            continue
        seen.add(canonical)
        output.append(canonical)
    return output


def entity_id(kb_id: str, name: str) -> str:
    """KB 内实体名唯一，用确定性哈希生成 26 位主键，重复入库不会漂移。"""

    digest = hashlib.sha1(f"{kb_id}:{name}".encode("utf-8")).hexdigest()
    return digest[:26]


def extract_entities(text: str, *, max_entities: int = 12) -> list[str]:
    """抽取实体候选：名词与领域动词/英文术语，去停用词、去重保序并截断。"""

    limit = max(0, max_entities)
    if not text or limit == 0:
        return []
    output: list[str] = []
    seen: set[str] = set()
    for word, flag in posseg.cut(text):
        name = normalize_entity(word)
        if not name or name in _STOPWORDS or name in seen:
            continue
        if len(name) < ENTITY_MIN_CHARS or len(name) > ENTITY_MAX_CHARS:
            continue
        if name.isdigit():
            continue
        if not (flag.startswith("n") or flag in _ALLOWED_FLAGS):
            continue
        seen.add(name)
        output.append(name)
        if len(output) >= limit:
            break
    return output


async def build_document_graph(
    database: MySqlDatabase,
    *,
    kb_id: str,
    doc_id: str,
    index_version: int,
    chunks: Sequence[dict[str, Any]],
    max_entities: int = 12,
    aliases: Mapping[str, str] | None = None,
) -> tuple[int, int]:
    """重建单文档图谱：先清旧边，再写实体与边，返回（实体数、边数）。

    边权重按实体在本文档切片中的出现频次计算（`min(1.0, 0.6 + 0.1×次数)`），
    供检索时按 `graph_min_weight` 过滤低置信关系（docs/04 §7.16）。
    """

    # 重试或重新索引时先清理旧边，避免同一 doc/version 下残留已删除切片
    await database.execute(
        "DELETE FROM rag_chunk_entity WHERE kb_id = %s AND doc_id = %s AND index_version = %s",
        (kb_id, doc_id, index_version),
    )

    # 先按切片收集实体，统计频次后才能给出边权重
    per_chunk: list[tuple[str, list[str]]] = []
    frequencies: dict[str, int] = {}
    for chunk in chunks:
        chunk_id = str(chunk.get("chunk_id") or "")
        if not chunk_id:
            continue
        names = apply_aliases(
            extract_entities(str(chunk.get("content") or ""), max_entities=max_entities),
            aliases,
        )
        per_chunk.append((chunk_id, names))
        for name in names:
            frequencies[name] = frequencies.get(name, 0) + 1

    entities: dict[str, str] = {}
    links: list[tuple[Any, ...]] = []
    for chunk_id, names in per_chunk:
        for name in names:
            identifier = entity_id(kb_id, name)
            entities[name] = identifier
            weight = min(1.0, 0.6 + 0.1 * frequencies.get(name, 1))
            links.append((chunk_id, identifier, kb_id, doc_id, index_version, weight))
    if not links:
        return 0, 0

    await database.execute_many(
        "INSERT INTO rag_entity (id, kb_id, name) VALUES (%s, %s, %s) "
        "ON DUPLICATE KEY UPDATE name = VALUES(name)",
        [(identifier, kb_id, name) for name, identifier in entities.items()],
    )
    await database.execute_many(
        "INSERT INTO rag_chunk_entity "
        "(chunk_id, entity_id, kb_id, doc_id, index_version, weight) "
        "VALUES (%s, %s, %s, %s, %s, %s) "
        "ON DUPLICATE KEY UPDATE weight = VALUES(weight), index_version = VALUES(index_version)",
        links,
    )
    return len(entities), len(links)


async def query_entities(
    database: MySqlDatabase,
    names: Sequence[str],
    kb_ids: Sequence[str],
    *,
    limit: int,
    min_weight: float = 0.0,
) -> list[GraphHit]:
    """问题实体直达：按命中实体数排序，返回与查询实体共享最多的切片。

    `min_weight > 0` 时过滤低置信边；默认 0 不追加条件，SQL 与 M24 完全一致。
    """

    normalized = [normalize_entity(item) for item in names if normalize_entity(item)]
    scopes = [item for item in kb_ids if item]
    if not normalized or not scopes:
        return []
    name_ph = ", ".join(["%s"] * len(normalized))
    kb_ph = ", ".join(["%s"] * len(scopes))
    weight_clause = "AND ce.weight >= %s " if min_weight > 0 else ""
    sql = (
        "SELECT ce.chunk_id, ce.doc_id, COUNT(DISTINCT ce.entity_id) AS matched "
        "FROM rag_chunk_entity ce "
        "JOIN rag_entity e ON e.id = ce.entity_id "
        "JOIN chunk_meta cm ON cm.chunk_id = ce.chunk_id AND cm.enabled = 1 "
        "AND cm.index_version = ce.index_version "
        f"WHERE e.kb_id IN ({kb_ph}) AND e.name IN ({name_ph}) AND ce.kb_id IN ({kb_ph}) "
        f"{weight_clause}"
        "GROUP BY ce.chunk_id, ce.doc_id "
        "ORDER BY matched DESC, ce.chunk_id ASC LIMIT %s"
    )
    params = [*scopes, *normalized, *scopes]
    if min_weight > 0:
        params.append(min_weight)
    params.append(max(1, limit))
    rows = await database.query(sql, params)
    return [
        GraphHit(str(row["chunk_id"]), str(row.get("doc_id") or ""), float(row.get("matched") or 0.0))
        for row in rows
        if row.get("chunk_id")
    ]


async def expand_neighbors(
    database: MySqlDatabase,
    seed_chunk_ids: Sequence[str],
    kb_ids: Sequence[str],
    *,
    limit: int,
    min_shared: int = 1,
    min_weight: float = 0.0,
) -> list[GraphHit]:
    """一跳扩展：从融合头部切片出发，取共享实体最多的邻居切片。

    `min_weight > 0` 时按邻居边权重过滤低置信关系；默认 0 不追加条件。
    """

    seeds = [item for item in seed_chunk_ids if item]
    scopes = [item for item in kb_ids if item]
    if not seeds or not scopes:
        return []
    seed_ph = ", ".join(["%s"] * len(seeds))
    kb_ph = ", ".join(["%s"] * len(scopes))
    weight_clause = "AND ce2.weight >= %s " if min_weight > 0 else ""
    sql = (
        "SELECT ce2.chunk_id, ce2.doc_id, COUNT(DISTINCT ce2.entity_id) AS shared "
        "FROM rag_chunk_entity ce1 "
        "JOIN rag_chunk_entity ce2 ON ce2.entity_id = ce1.entity_id "
        "AND ce2.chunk_id <> ce1.chunk_id "
        "JOIN chunk_meta cm ON cm.chunk_id = ce2.chunk_id AND cm.enabled = 1 "
        "AND cm.index_version = ce2.index_version "
        f"WHERE ce1.chunk_id IN ({seed_ph}) AND ce2.kb_id IN ({kb_ph}) "
        f"{weight_clause}"
        "GROUP BY ce2.chunk_id, ce2.doc_id "
        "HAVING shared >= %s "
        "ORDER BY shared DESC, ce2.chunk_id ASC LIMIT %s"
    )
    params = [*seeds, *scopes]
    if min_weight > 0:
        params.append(min_weight)
    params.extend([max(1, min_shared), max(1, limit)])
    rows = await database.query(sql, params)
    return [
        GraphHit(str(row["chunk_id"]), str(row.get("doc_id") or ""), float(row.get("shared") or 0.0))
        for row in rows
        if row.get("chunk_id")
    ]
