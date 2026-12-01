"""评测指标计算（docs/04 §10.4、docs/05 §12.6）。

检索类指标不依赖模型，生成类指标由 judge 提供；这里只做纯函数计算，
便于单元测试与不同数据源复用。
"""

from __future__ import annotations

import re
from typing import Any, Iterable, Sequence

_CITATION_RE = re.compile(r"\[(\d+)]")


def recall_at_k(retrieved_ids: Sequence[str], relevant_ids: Sequence[str]) -> float | None:
    """Recall@K；无答案用例（无相关切片）返回 None，不计入均值。"""

    relevant = {item for item in relevant_ids if item}
    if not relevant:
        return None
    hit = sum(1 for item in retrieved_ids if item in relevant)
    return round(hit / len(relevant), 4)


def reciprocal_rank(retrieved_ids: Sequence[str], relevant_ids: Sequence[str]) -> float | None:
    """首个相关切片的排名倒数；未命中记 0，无答案用例返回 None。"""

    relevant = {item for item in relevant_ids if item}
    if not relevant:
        return None
    for rank, item in enumerate(retrieved_ids, start=1):
        if item in relevant:
            return round(1 / rank, 4)
    return 0.0


def mean(values: Iterable[float | None]) -> float | None:
    """过滤 None 后求均值并保留 4 位小数。"""

    cleaned = [float(value) for value in values if value is not None]
    if not cleaned:
        return None
    return round(sum(cleaned) / len(cleaned), 4)


def clamp01(value: float) -> float:
    return round(min(1.0, max(0.0, value)), 4)


def percentile(values: Iterable[float], ratio: float) -> float | None:
    """最近秩法分位数；空集合返回 None，ratio 取值 0~1。

    仅用于运行级延迟展示与回归门禁，不追求插值精度，避免引入额外依赖。
    """

    cleaned = sorted(float(value) for value in values if value is not None)
    if not cleaned:
        return None
    if ratio <= 0:
        return round(cleaned[0], 1)
    if ratio >= 1:
        return round(cleaned[-1], 1)
    index = max(0, min(len(cleaned) - 1, int(round(ratio * len(cleaned))) - 1))
    return round(cleaned[index], 1)


def extract_citations(answer: str, chunks: Sequence[str]) -> list[dict[str, Any]]:
    """从回答中解析 `[n]` 引用并映射到实际切片。"""

    seen: set[int] = set()
    citations: list[dict[str, Any]] = []
    for raw in _CITATION_RE.findall(answer or ""):
        index = int(raw)
        if index in seen or not (1 <= index <= len(chunks)):
            continue
        seen.add(index)
        citations.append({"index": index, "chunkId": chunks[index - 1]})
    return citations


def aggregate_metrics(results: Sequence[dict[str, Any]], total_cost_per_token: float) -> dict[str, Any]:
    """聚合单例结果为运行级指标（docs/05 §12.6）。

    每条 result 需包含 recall/mrr/faithfulness/relevancy/contextPrecision、
    retrievedCount、answer、citations、firstTokenMs、tokensIn、tokensOut。
    """

    total_results = len(results)
    recall = mean(item.get("recall") for item in results)
    mrr = mean(item.get("mrr") for item in results)
    faithfulness = mean(item.get("faithfulness") for item in results)
    relevancy = mean(item.get("relevancy") for item in results)
    context_precision = mean(item.get("contextPrecision") for item in results)

    empty_count = sum(1 for item in results if not item.get("retrievedCount"))
    empty_rate = round(empty_count / total_results, 4) if total_results else 0.0

    answered = [item for item in results if item.get("answer")]
    cited = [item for item in answered if item.get("citations")]
    citation_coverage = round(len(cited) / len(answered), 4) if answered else 0.0

    first_tokens = [item["firstTokenMs"] for item in results if item.get("firstTokenMs", 0) > 0]
    avg_first_token = round(sum(first_tokens) / len(first_tokens), 1) if first_tokens else 0.0

    # 延迟分位数：仅统计成功单例，供回归门禁判断 P95 是否超预算（docs/04 §10.10）
    latencies = [item.get("latencyMs") or 0 for item in results if item.get("latencyMs")]
    rerank_latencies = [item.get("rerankMs") or 0 for item in results if item.get("rerankMs")]

    tokens_in = sum(int(item.get("tokensIn") or 0) for item in results)
    tokens_out = sum(int(item.get("tokensOut") or 0) for item in results)
    total_cost = round((tokens_in + tokens_out) * total_cost_per_token, 4)

    return {
        "recall": recall,
        "mrr": mrr,
        "faithfulness": faithfulness,
        "relevancy": relevancy,
        "contextPrecision": context_precision,
        "emptyRate": empty_rate,
        "citationCoverage": citation_coverage,
        "avgFirstTokenMs": avg_first_token,
        "latencyP50": percentile(latencies, 0.5) or 0.0,
        "latencyP95": percentile(latencies, 0.95) or 0.0,
        "rerankP95": percentile(rerank_latencies, 0.95) or 0.0,
        "totalCost": total_cost,
    }
