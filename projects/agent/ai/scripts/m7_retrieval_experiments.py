"""M7 检索实验：E2 混合检索、E3 重排开关、E5 分块策略（docs/03 §12）。

用法（在 agenthub_ai 目录下）：
    .\\.venv\\Scripts\\python.exe scripts\\m7_retrieval_experiments.py

实验复用真实嵌入与重排模型，不写业务库；结果写入 data/experiments/。
"""

from __future__ import annotations

import argparse
import asyncio
import json
import statistics
import time
from datetime import datetime
from pathlib import Path
from typing import Any, Sequence

from agenthub_ai.eval.experiment import (
    QueryCase,
    ResolvedCase,
    parent_variant,
    resolve_spans,
    run_config,
    split_fixed,
    split_parent_child,
    stdev,
)
from agenthub_ai.rag.embedding import SiliconFlowClient
from agenthub_ai.settings import get_settings

PROJECT_ROOT = Path(__file__).resolve().parents[1]
REPO_ROOT = PROJECT_ROOT.parent
DEFAULT_CORPORA = (
    REPO_ROOT / "docs" / "03-系统架构设计.md",
    REPO_ROOT / "docs" / "04-Agent与RAG详细设计.md",
)

EVENT_TABLE = """| 事件 | 方向 | 语义 | 关键字段 |
|---|---|---|---|
| start | 服务端 | 流开始 | requestId、messageId、route、model、mode |
| route | 服务端 | 路由结果 | route、reason、confidence |
| token | 服务端 | 增量文本 | delta |
| tool_call | 服务端 | 工具开始调用 | callId、tool、server、arguments、startedAt |
| tool_result | 服务端 | 工具调用结束 | callId、status、durationMs、summary、truncated |
| citation | 服务端 | 引用信息 | index、docId、chunkId、title、page、score、snippet |
| memory | 服务端 | 注入的记忆 | items |
| usage | 服务端 | 用量统计 | inputTokens、outputTokens、cost |
| workflow_node | 服务端 | 工作流节点状态 | runId、nodeId、status、durationMs |
| error | 服务端 | 终止性错误 | code、message、retryable |
| done | 服务端 | 流结束 | finishReason、durationMs、messageId |"""

PERF_BUDGET = """### 11.1 性能预算

| 阶段 | 快速路径预算 | 深度路径预算 | 说明 |
|---|---|---|---|
| 鉴权与限流 | 20ms | 20ms | Redis 操作 |
| 路由判定 | 10ms | 150ms | 深度含分类器 |
| 上下文组装 | 40ms | 60ms | 含摘要与记忆 |
| 查询改写 | - | 80ms | 可跳过 |
| 向量检索 | - | 120ms | Qdrant |
| 稀疏检索 | - | 60ms | 本地 BM25 |
| 融合 | - | 10ms | 内存计算 |
| 重排 | - | 250ms | 外部接口 |
| 提示拼装 | 20ms | 30ms | 模板渲染 |
| 模型首 token | 900ms | 900ms | 主要成本 |
| **合计（首 token）** | **约 990ms** | **约 1680ms** | 目标 P95 分别为 1.2s 与 2.0s |"""

# 查询集与原文标注片段；片段必须能在语料中精确命中，否则实验直接失败。
CASES: tuple[QueryCase, ...] = (
    QueryCase("流式连接靠什么机制保持不中断？", ("每 15 秒发送注释行 `: ping`，保持连接。",)),
    QueryCase(
        "服务端与客户端在超时设置上分别是多少？",
        ("服务端流超时 180 秒，客户端首 token 超时 30 秒。",),
    ),
    QueryCase(
        "上下文预算里检索结果能占多少 token？",
        ("| 检索上下文 | 2800 | 去重后按分数排序 |",),
    ),
    QueryCase("历史对话过长时摘要何时触发？", ("当历史 token 超过 2800 或轮次超过 6 时触发滚动摘要。",)),
    QueryCase(
        "MCP 工具调用的超时与单轮次数限制？",
        ("| 单次超时 | 10 秒 | 超时即失败，不阻塞回答 |", "| 单轮上限 | 5 次 | 防止无限循环 |"),
    ),
    QueryCase("工具结果超过多少会被裁剪？", ("| 结果裁剪 | 4KB | 超出截断并标记 |",)),
    QueryCase(
        "父块与子块分别承担什么职责？",
        (
            "| 父块 | 约 1200 token | 作为生成上下文，保证语义完整 |",
            "| 子块 | 约 300 token，重叠 50 | 作为检索单元，保证命中精度 |",
        ),
    ),
    QueryCase(
        "双路召回的候选 TopK 是多少？",
        ("→ 稠密检索 Top20（BGE-M3 + Qdrant）", "→ 稀疏检索 Top20（jieba + bm25s）"),
    ),
    QueryCase("长期记忆的默认开关状态？", ("默认关闭，用户开启后才抽取与注入。",)),
    QueryCase("长期记忆去重使用什么相似度阈值？", ("去重：与已有记忆相似度高于 0.9 时更新原条目而非新增。",)),
    QueryCase("索引重建会阻塞线上检索吗？", ("重建期间旧集合继续服务，切换在秒级完成。",)),
    QueryCase(
        "文档删除后向量残留如何处理？",
        ("删除文档时先标记元数据，再异步清理向量，最终由对账任务兜底。",),
    ),
    QueryCase("统一流式协议定义了哪些事件类型？", (EVENT_TABLE,)),
    QueryCase("性能预算包含哪些阶段与指标？", (PERF_BUDGET,)),
)


def _cases(text: str) -> list[ResolvedCase]:
    return [ResolvedCase(case.query, resolve_spans(text, case.gold)) for case in CASES]


async def _run_once(
    text: str,
    cases: Sequence[ResolvedCase],
    embedder: SiliconFlowClient,
) -> dict[str, dict[str, Any]]:
    fixed = split_fixed(text, doc_id="arch", target=300, overlap=50)
    parent_child = split_parent_child(
        text,
        doc_id="arch",
        parent_target=1200,
        child_target=300,
        child_overlap=50,
    )

    dense = await run_config(
        "E2-纯稠密+重排",
        chunks=fixed,
        cases=cases,
        embedder=embedder,
        mode="dense",
        rerank=True,
    )
    sparse = await run_config(
        "E2-纯稀疏+重排",
        chunks=fixed,
        cases=cases,
        embedder=embedder,
        mode="sparse",
        rerank=True,
    )
    hybrid = await run_config(
        "E2-混合+重排",
        chunks=fixed,
        cases=cases,
        embedder=embedder,
        mode="hybrid",
        rerank=True,
    )
    hybrid_trimmed = await run_config(
        "E3-混合+重排(候选12)",
        chunks=fixed,
        cases=cases,
        embedder=embedder,
        mode="hybrid",
        rerank=True,
        rerank_candidates=12,
    )
    hybrid_narrow = await run_config(
        "E3-混合+重排(候选8)",
        chunks=fixed,
        cases=cases,
        embedder=embedder,
        mode="hybrid",
        rerank=True,
        rerank_candidates=8,
    )
    hybrid_narrowest = await run_config(
        "E3-混合+重排(候选6)",
        chunks=fixed,
        cases=cases,
        embedder=embedder,
        mode="hybrid",
        rerank=True,
        rerank_candidates=6,
    )
    hybrid_no_rerank = await run_config(
        "E3-混合无重排",
        chunks=fixed,
        cases=cases,
        embedder=embedder,
        mode="hybrid",
        rerank=False,
    )
    parent_child_result = await run_config(
        "E5-父子分块",
        chunks=parent_child,
        cases=cases,
        embedder=embedder,
        mode="hybrid",
        rerank=True,
    )
    return {
        "E2-纯稠密+重排": dense,
        "E2-纯稀疏+重排": sparse,
        "E2-混合+重排": hybrid,
        "E3-混合无重排": hybrid_no_rerank,
        "E3-混合+重排": hybrid,
        "E3-混合+重排(候选12)": hybrid_trimmed,
        "E3-混合+重排(候选8)": hybrid_narrow,
        "E3-混合+重排(候选6)": hybrid_narrowest,
        "E5-固定分块": hybrid,
        "E5-父子分块": parent_child_result,
        "E5-父子分块+父块回溯": parent_variant(parent_child_result, parent_child, cases),
    }


def _combine(runs: Sequence[dict[str, Any]]) -> dict[str, Any]:
    """跨轮次聚合指标均值与标准差，保留首轮的逐查询明细。"""

    keys = tuple(runs[0]["summary"].keys())
    summary = {
        key: {
            "mean": round(statistics.mean(float(run["summary"][key]) for run in runs), 4),
            "std": stdev([float(run["summary"][key]) for run in runs]),
        }
        for key in keys
    }
    return {
        "mode": runs[0]["mode"],
        "rerank": runs[0]["rerank"],
        "topK": runs[0]["topK"],
        "summary": summary,
        "queries": runs[0]["queries"],
    }


def _print_table(configs: dict[str, dict[str, Any]]) -> None:
    print("\n| 配置 | Recall@5 | MRR | Precision@5 | SpanHit@5 | 上下文完整度 | 完全覆盖 | 重排均值(ms) | 重排P95(ms) |")
    print("|---|---|---|---|---|---|---|---|---|")
    for name, config in configs.items():
        summary = config["summary"]

        def cell(key: str) -> str:
            item = summary[key]
            std = item["std"]
            return f"{item['mean']:.4f}" if std is None else f"{item['mean']:.4f} ± {std:.4f}"

        print(
            f"| {name} | {cell('recall@5')} | {cell('mrr')} | {cell('precision@5')} | "
            f"{cell('spanHit@5')} | {cell('contextCompleteness')} | {cell('fullContainment')} | "
            f"{cell('avgRerankMs')} | {cell('p95RerankMs')} |"
        )


async def main() -> None:
    parser = argparse.ArgumentParser(description="M7 检索实验（E2/E3/E5）")
    parser.add_argument("--corpus", type=Path, nargs="+", default=list(DEFAULT_CORPORA))
    parser.add_argument("--repetitions", type=int, default=2)
    parser.add_argument("--output-dir", type=Path, default=PROJECT_ROOT / "data" / "experiments")
    args = parser.parse_args()

    corpora = [path for path in args.corpus if path.exists()]
    if not corpora:
        raise SystemExit("没有可用的语料文件")
    text = "\n\n".join(path.read_text(encoding="utf-8") for path in corpora)
    cases = _cases(text)
    settings = get_settings()
    embedder = SiliconFlowClient(settings.embedding)
    if not embedder.ready or not embedder.rerank_ready:
        raise SystemExit("嵌入或重排未配置，无法执行实验")

    started = time.time()
    runs: dict[str, list[dict[str, Any]]] = {}
    for index in range(max(1, args.repetitions)):
        names = " + ".join(path.name for path in corpora)
        print(f"[run {index + 1}/{args.repetitions}] 语料 {names}，查询 {len(cases)} 条")
        result = await _run_once(text, cases, embedder)
        for name, payload in result.items():
            runs.setdefault(name, []).append(payload)
    await embedder.aclose()

    configs = {name: _combine(items) for name, items in runs.items()}
    _print_table(configs)

    args.output_dir.mkdir(parents=True, exist_ok=True)
    output = args.output_dir / f"m7-retrieval-{datetime.now().strftime('%Y%m%d-%H%M%S')}.json"
    payload = {
        "generatedAt": datetime.now().isoformat(timespec="seconds"),
        "corpora": [str(path) for path in corpora],
        "corpusChars": len(text),
        "repetitions": max(1, args.repetitions),
        "durationSeconds": round(time.time() - started, 1),
        "configs": configs,
    }
    output.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"\n结果已写入 {output}")


if __name__ == "__main__":
    asyncio.run(main())
