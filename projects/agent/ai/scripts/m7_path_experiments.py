"""M7 路径与提示实验：E1 快慢路径、E4 记忆开关、E6 Prompt 版本回归（docs/03 §12）。

用法（在 agenthub_ai 目录下）：
    .\\.venv\\Scripts\\python.exe scripts\\m7_path_experiments.py

小样本实验：E1 复用离线混合检索构造真实引用上下文，E4/E6 复用同一批上下文，
全部真实调用 DeepSeek 与 SiliconFlow，不写业务库与 Qdrant；结果写入 data/experiments/。
质量分由 judge 提供（替代人工评分），温度固定 0.0。
"""

from __future__ import annotations

import argparse
import asyncio
import json
import re
import statistics
import time
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Any, Sequence

from agenthub_ai.eval.experiment import ResolvedCase, resolve_spans, run_config, split_parent_child
from agenthub_ai.eval.judge import JudgeCache, judge_faithfulness, judge_relevancy
from agenthub_ai.llm.deepseek import DeepSeekClient
from agenthub_ai.memory.inject import build_memory_block, build_system_prompt
from agenthub_ai.rag.embedding import SiliconFlowClient
from agenthub_ai.rag.pack import pack_context
from agenthub_ai.rag.retrieve.service import Hit
from agenthub_ai.runtime.nodes import _KNOWLEDGE_RULES
from agenthub_ai.runtime.state import estimate_tokens
from agenthub_ai.settings import Settings, get_settings

PROJECT_ROOT = Path(__file__).resolve().parents[1]
REPO_ROOT = PROJECT_ROOT.parent
DEFAULT_CORPUS = REPO_ROOT / "docs" / "03-系统架构设计.md"

_JUDGE_SYSTEM = "你是严格的中文评测员，只输出合法 JSON，不要输出解释或 Markdown。"
_CITATION_RE = re.compile(r"\[(\d+)]")

MEMORY_JUDGE_PROMPT = """判断回答是否要求用户重复提供已知信息，并评价多轮一致性。

已知信息：
{{known}}

回答：
{{answer}}

评分口径：
5：完全沿用已知信息，未追问任何已知项
4：沿用大部分已知信息，仅追问无关细节
3：沿用了部分已知信息，但追问了至少一个已知项
2：基本未沿用已知信息，大量重复追问
1：完全忽略已知信息

只输出 JSON：{"asksForKnownInfo":false,"score":4,"reason":"不超过30字"}"""


@dataclass(slots=True, frozen=True)
class Case:
    query: str
    gold: tuple[str, ...]
    points: tuple[str, ...]


@dataclass(slots=True, frozen=True)
class Scenario:
    name: str
    turn1: str
    question: str
    snippets: tuple[str, ...]
    points: tuple[str, ...]


@dataclass(slots=True, frozen=True)
class Retrieved:
    case: Case
    block: str
    citations: list[dict[str, Any]]
    rerank_ms: float


@dataclass(slots=True, frozen=True)
class Generation:
    answer: str
    first_token_ms: int
    total_ms: int
    input_tokens: int
    output_tokens: int
    finish_reason: str


E1_CASES: tuple[Case, ...] = (
    Case(
        "服务端与客户端在超时设置上分别是多少？",
        ("服务端流超时 180 秒，客户端首 token 超时 30 秒。",),
        ("180秒", "30秒"),
    ),
    Case(
        "历史对话过长时摘要何时触发？",
        ("当历史 token 超过 2800 或轮次超过 6 时触发滚动摘要。",),
        ("2800", "轮次超过6"),
    ),
    Case(
        "MCP 工具调用的超时与单轮次数限制？",
        ("| 单次超时 | 10 秒 | 超时即失败，不阻塞回答 |", "| 单轮上限 | 5 次 | 防止无限循环 |"),
        ("10秒", "5次"),
    ),
    Case(
        "父块与子块分别承担什么职责？",
        (
            "| 父块 | 约 1200 token | 作为生成上下文，保证语义完整 |",
            "| 子块 | 约 300 token，重叠 50 | 作为检索单元，保证命中精度 |",
        ),
        ("1200", "300token"),
    ),
    Case(
        "长期记忆去重使用什么相似度阈值？",
        ("去重：与已有记忆相似度高于 0.9 时更新原条目而非新增。",),
        ("0.9",),
    ),
)

MEMORY_SCENARIOS: tuple[Scenario, ...] = (
    Scenario(
        name="差旅规划",
        turn1="记住：我下周去上海出差，从杭州出发，偏好高铁二等座，住宿预算每晚 500 元以内，会议在浦东。",
        question="帮我把这次出差安排好，给出交通与住宿建议。",
        snippets=(
            "出差目的地：上海",
            "出发城市：杭州",
            "交通偏好：高铁二等座",
            "住宿预算：每晚 500 元以内",
            "会议地点：浦东",
        ),
        points=("上海", "杭州", "高铁二等座", "500", "浦东"),
    ),
    Scenario(
        name="差旅报销",
        turn1="记住：我上个月去深圳出差 3 天，机票 1200 元，酒店 900 元，需要按公司差旅标准报销。",
        question="帮我整理这次报销需要提交的材料和金额。",
        snippets=(
            "上次出差：深圳，3 天",
            "机票金额：1200 元",
            "酒店金额：900 元",
        ),
        points=("深圳", "1200", "900"),
    ),
    Scenario(
        name="周报偏好",
        turn1="记住：我的周报要用三段式结构，先写结论，再写进展，最后写风险，不要用表格。",
        question="帮我起草本周周报的框架。",
        snippets=(
            "周报结构：三段式（结论、进展、风险）",
            "格式偏好：不使用表格",
        ),
        points=("结论", "进展", "风险"),
    ),
)


def _normalize(text: str) -> str:
    return re.sub(r"\s+", "", text or "")


def _points_hit(answer: str, points: Sequence[str]) -> float:
    if not points:
        return 0.0
    normalized = _normalize(answer)
    hits = sum(1 for point in points if _normalize(point) in normalized)
    return round(hits / len(points), 4)


def _json_object(text: str) -> dict[str, Any] | None:
    start = text.find("{")
    end = text.rfind("}")
    if start < 0 or end <= start:
        return None
    try:
        payload = json.loads(text[start : end + 1])
    except json.JSONDecodeError:
        return None
    return payload if isinstance(payload, dict) else None


def _valid_citations(answer: str, total: int) -> int:
    return sum(1 for raw in _CITATION_RE.findall(answer or "") if 1 <= int(raw) <= total)


def _citation_ratio(answer: str, total: int) -> float:
    refs = _CITATION_RE.findall(answer or "")
    if not refs:
        return 0.0
    return round(_valid_citations(answer, total) / len(refs), 4)


async def _retrieve_contexts(
    text: str,
    cases: Sequence[Case],
    embedder: SiliconFlowClient,
) -> list[Retrieved]:
    """离线混合检索并回溯父块，再用生产装箱逻辑生成 context 与引用编号。"""

    chunks = split_parent_child(text, doc_id="arch", parent_target=1200, child_target=300, child_overlap=50)
    by_id = {chunk.chunk_id: chunk for chunk in chunks}
    resolved = [ResolvedCase(case.query, resolve_spans(text, case.gold)) for case in cases]
    result = await run_config(
        "E1-混合+重排",
        chunks=chunks,
        cases=resolved,
        embedder=embedder,
        mode="hybrid",
        rerank=True,
    )

    contexts: list[Retrieved] = []
    for row, case in zip(result["queries"], cases, strict=True):
        hits: list[Hit] = []
        for rank, chunk_id in enumerate(row["retrieved"], start=1):
            chunk = by_id[chunk_id]
            hits.append(
                Hit(
                    chunk.chunk_id,
                    chunk.doc_id,
                    1.0 / rank,
                    snippet=chunk.text,
                    title="03-系统架构设计",
                    parent_id=chunk.parent_id,
                    context=chunk.parent_text or chunk.text,
                )
            )
        packed = pack_context(hits)
        contexts.append(
            Retrieved(
                case=case,
                block=packed.block,
                citations=[citation.event_payload() for citation in packed.citations],
                rerank_ms=float(row["rerankMs"]),
            )
        )
    return contexts


async def _generate(
    system: str,
    question: str,
    *,
    client: DeepSeekClient,
    settings: Settings,
) -> Generation:
    messages = [
        {"role": "system", "content": system},
        {"role": "user", "content": question},
    ]
    started = time.perf_counter()
    first_ms = 0
    parts: list[str] = []
    input_tokens = 0
    output_tokens = 0
    finish_reason = "stop"
    async for chunk in client.stream_chat(
        messages,
        model=settings.default_model,
        temperature=0.0,
    ):
        if chunk.delta and first_ms == 0:
            first_ms = int((time.perf_counter() - started) * 1000)
        if chunk.delta:
            parts.append(chunk.delta)
        if chunk.finish_reason:
            finish_reason = chunk.finish_reason
        if chunk.input_tokens is not None:
            input_tokens = chunk.input_tokens
        if chunk.output_tokens is not None:
            output_tokens = chunk.output_tokens
    answer = "".join(parts)
    if input_tokens <= 0:
        input_tokens = estimate_tokens(system + question)
    if output_tokens <= 0:
        output_tokens = estimate_tokens(answer)
    return Generation(
        answer=answer,
        first_token_ms=first_ms,
        total_ms=int((time.perf_counter() - started) * 1000),
        input_tokens=input_tokens,
        output_tokens=output_tokens,
        finish_reason=finish_reason,
    )


async def _judge_quality(
    question: str,
    answer: str,
    context: str,
    *,
    client: DeepSeekClient,
    settings: Settings,
    cache: JudgeCache,
) -> tuple[float | None, float | None]:
    relevancy = await judge_relevancy(
        question, answer, client=client, model=settings.default_model, settings=settings, cache=cache
    )
    faithfulness = None
    if context:
        faithfulness = await judge_faithfulness(
            question, answer, context, client=client, model=settings.default_model, settings=settings, cache=cache
        )
    return faithfulness, relevancy


async def _memory_judge(
    known: Sequence[str],
    answer: str,
    *,
    client: DeepSeekClient,
    settings: Settings,
) -> tuple[bool | None, float | None]:
    prompt = MEMORY_JUDGE_PROMPT.replace("{{known}}", "；".join(known)).replace("{{answer}}", answer)
    try:
        completion = await client.complete_chat(
            [{"role": "system", "content": _JUDGE_SYSTEM}, {"role": "user", "content": prompt}],
            model=settings.default_model,
            max_tokens=300,
            temperature=0.0,
            timeout_s=settings.eval.judge_timeout_s,
        )
    except Exception as exc:  # noqa: BLE001 - 实验脚本记录失败即可
        return None, None
    payload = _json_object(completion.text)
    if payload is None:
        return None, None
    try:
        return bool(payload.get("asksForKnownInfo")), float(payload.get("score"))
    except (TypeError, ValueError):
        return None, None


def _mean(rows: Sequence[dict[str, Any]], key: str) -> float | None:
    values = [float(row[key]) for row in rows if row.get(key) is not None]
    return round(statistics.fmean(values), 4) if values else None


async def run_e1(
    contexts: Sequence[Retrieved],
    *,
    client: DeepSeekClient,
    settings: Settings,
    cache: JudgeCache,
) -> dict[str, Any]:
    rows: list[dict[str, Any]] = []
    for item in contexts:
        fast = await _generate(settings.llm.system_prompt, item.case.query, client=client, settings=settings)
        deep_system = f"{settings.llm.system_prompt}\n\n{_KNOWLEDGE_RULES}\n\n{item.block}"
        deep = await _generate(deep_system, item.case.query, client=client, settings=settings)
        for path, generation, context in (("fast", fast, ""), ("deep", deep, item.block)):
            faithfulness, relevancy = await _judge_quality(
                item.case.query, generation.answer, context, client=client, settings=settings, cache=cache
            )
            rows.append(
                {
                    "path": path,
                    "query": item.case.query,
                    "firstTokenMs": generation.first_token_ms,
                    "totalMs": generation.total_ms,
                    "tokensIn": generation.input_tokens,
                    "tokensOut": generation.output_tokens,
                    "cost": round(
                        (generation.input_tokens + generation.output_tokens) * settings.eval.cost_per_token, 6
                    ),
                    "citations": len(item.citations) if path == "deep" else 0,
                    "pointsHit": _points_hit(generation.answer, item.case.points),
                    "faithfulness": faithfulness,
                    "relevancy": relevancy,
                    "answer": generation.answer,
                }
            )
    return {
        "rows": rows,
        "summary": {
            path: {
                key: _mean([row for row in rows if row["path"] == path], key)
                for key in (
                    "firstTokenMs",
                    "totalMs",
                    "tokensIn",
                    "tokensOut",
                    "cost",
                    "citations",
                    "pointsHit",
                    "faithfulness",
                    "relevancy",
                )
            }
            for path in ("fast", "deep")
        },
    }


async def run_e4(
    *,
    client: DeepSeekClient,
    settings: Settings,
) -> dict[str, Any]:
    rows: list[dict[str, Any]] = []
    for scenario in MEMORY_SCENARIOS:
        for enabled in (False, True):
            if enabled:
                block, _ = build_memory_block(
                    scenario.snippets,
                    token_budget=settings.memory.inject_token_budget,
                    item_max_chars=settings.memory.inject_item_max_chars,
                )
                system = build_system_prompt(settings.llm.system_prompt, memory_block=block)
            else:
                system = settings.llm.system_prompt
            generation = await _generate(system, scenario.question, client=client, settings=settings)
            asks, score = await _memory_judge(
                scenario.snippets, generation.answer, client=client, settings=settings
            )
            rows.append(
                {
                    "scenario": scenario.name,
                    "turn1": scenario.turn1,
                    "memory": "on" if enabled else "off",
                    "asksForKnownInfo": asks,
                    "consistency": score,
                    "knownPointHit": _points_hit(generation.answer, scenario.points),
                    "cost": round(
                        (generation.input_tokens + generation.output_tokens) * settings.eval.cost_per_token, 6
                    ),
                    "answer": generation.answer,
                }
            )
    return {
        "rows": rows,
        "summary": {
            mode: {
                "asksForKnownInfoRate": (
                    round(
                        sum(1 for row in rows if row["memory"] == mode and row["asksForKnownInfo"] is True)
                        / max(1, sum(1 for row in rows if row["memory"] == mode and row["asksForKnownInfo"] is not None)),
                        4,
                    )
                    if any(row["memory"] == mode and row["asksForKnownInfo"] is not None for row in rows)
                    else None
                ),
                "consistency": _mean([row for row in rows if row["memory"] == mode], "consistency"),
                "knownPointHit": _mean([row for row in rows if row["memory"] == mode], "knownPointHit"),
                "cost": _mean([row for row in rows if row["memory"] == mode], "cost"),
            }
            for mode in ("off", "on")
        },
    }


async def run_e6(
    contexts: Sequence[Retrieved],
    *,
    client: DeepSeekClient,
    settings: Settings,
    cache: JudgeCache,
) -> dict[str, Any]:
    rows: list[dict[str, Any]] = []
    for item in contexts:
        old_system = f"{settings.llm.system_prompt}\n\n以下是检索到的资料，请参考后回答：\n\n{item.block}"
        new_system = f"{settings.llm.system_prompt}\n\n{_KNOWLEDGE_RULES}\n\n{item.block}"
        for version, system in (("old", old_system), ("new", new_system)):
            generation = await _generate(system, item.case.query, client=client, settings=settings)
            faithfulness, relevancy = await _judge_quality(
                item.case.query, generation.answer, item.block, client=client, settings=settings, cache=cache
            )
            rows.append(
                {
                    "version": version,
                    "query": item.case.query,
                    "faithfulness": faithfulness,
                    "relevancy": relevancy,
                    "citationRatio": _citation_ratio(generation.answer, len(item.citations)),
                    "cost": round(
                        (generation.input_tokens + generation.output_tokens) * settings.eval.cost_per_token, 6
                    ),
                    "answer": generation.answer,
                }
            )

    degradations: list[dict[str, Any]] = []
    for item in contexts:
        old = next(row for row in rows if row["query"] == item.case.query and row["version"] == "old")
        new = next(row for row in rows if row["query"] == item.case.query and row["version"] == "new")
        faith_drop = (
            old["faithfulness"] is not None
            and new["faithfulness"] is not None
            and new["faithfulness"] < old["faithfulness"] - 0.1
        )
        relevancy_drop = (
            old["relevancy"] is not None
            and new["relevancy"] is not None
            and new["relevancy"] < old["relevancy"] - 0.2
        )
        if faith_drop or relevancy_drop:
            degradations.append(
                {
                    "query": item.case.query,
                    "oldFaithfulness": old["faithfulness"],
                    "newFaithfulness": new["faithfulness"],
                    "oldRelevancy": old["relevancy"],
                    "newRelevancy": new["relevancy"],
                }
            )
    return {
        "rows": rows,
        "degradations": degradations,
        "summary": {
            version: {
                key: _mean([row for row in rows if row["version"] == version], key)
                for key in ("faithfulness", "relevancy", "citationRatio", "cost")
            }
            for version in ("old", "new")
        },
    }


def _print_e1(summary: dict[str, Any]) -> None:
    print("\n### E1 快慢路径对比")
    print("| 路径 | 首 token(ms) | 总耗时(ms) | 输入 token | 输出 token | 成本(元) | 引用数 | 要点命中 | 忠实度 | 相关性 |")
    print("|---|---|---|---|---|---|---|---|---|---|")
    for path in ("fast", "deep"):
        item = summary[path]
        print(
            f"| {path} | {item['firstTokenMs']} | {item['totalMs']} | {item['tokensIn']} | "
            f"{item['tokensOut']} | {item['cost']} | {item['citations']} | {item['pointsHit']} | "
            f"{item['faithfulness']} | {item['relevancy']} |"
        )


def _print_e4(summary: dict[str, Any]) -> None:
    print("\n### E4 记忆开关")
    print("| 配置 | 追问已知信息率 | 一致性评分(1-5) | 已知要点覆盖率 | 平均成本(元) |")
    print("|---|---|---|---|---|")
    for mode, label in (("off", "记忆关"), ("on", "记忆开")):
        item = summary[mode]
        print(
            f"| {label} | {item['asksForKnownInfoRate']} | {item['consistency']} | "
            f"{item['knownPointHit']} | {item['cost']} |"
        )


def _print_e6(result: dict[str, Any]) -> None:
    print("\n### E6 Prompt 版本回归")
    print("| 版本 | 忠实度 | 相关性 | 引用有效率 | 平均成本(元) |")
    print("|---|---|---|---|---|")
    for version, label in (("old", "旧版"), ("new", "新版")):
        item = result["summary"][version]
        print(f"| {label} | {item['faithfulness']} | {item['relevancy']} | {item['citationRatio']} | {item['cost']} |")
    print(f"\n劣化用例数：{len(result['degradations'])}")
    for row in result["degradations"]:
        print(f"- {row['query']}：{row}")


async def main() -> None:
    parser = argparse.ArgumentParser(description="M7 路径与提示实验（E1/E4/E6）")
    parser.add_argument("--corpus", type=Path, default=DEFAULT_CORPUS)
    parser.add_argument("--output-dir", type=Path, default=PROJECT_ROOT / "data" / "experiments")
    args = parser.parse_args()

    if not args.corpus.exists():
        raise SystemExit(f"语料不存在: {args.corpus}")
    settings = get_settings()
    client = DeepSeekClient(settings)
    if not client.available:
        raise SystemExit("未配置 DEEPSEEK_API_KEY，无法执行实验")
    embedder = SiliconFlowClient(settings.embedding)
    if not embedder.ready or not embedder.rerank_ready:
        raise SystemExit("嵌入或重排未配置，无法构造真实检索上下文")

    text = args.corpus.read_text(encoding="utf-8")
    print(f"语料 {args.corpus.name}，E1 查询 {len(E1_CASES)} 条，E6 复用前 4 条")
    contexts = await _retrieve_contexts(text, E1_CASES, embedder)
    await embedder.aclose()

    started = time.time()
    cache = JudgeCache(redis_client=None)
    e1 = await run_e1(contexts, client=client, settings=settings, cache=cache)
    e4 = await run_e4(client=client, settings=settings)
    e6 = await run_e6(contexts[:4], client=client, settings=settings, cache=cache)
    _print_e1(e1["summary"])
    _print_e4(e4["summary"])
    _print_e6(e6)

    total_cost = round(
        sum(row["cost"] for row in e1["rows"] + e4["rows"] + e6["rows"]),
        6,
    )
    print(f"\n模型调用总成本估算：{total_cost} 元，耗时 {round(time.time() - started, 1)} 秒")

    args.output_dir.mkdir(parents=True, exist_ok=True)
    output = args.output_dir / f"m7-path-{datetime.now().strftime('%Y%m%d-%H%M%S')}.json"
    output.write_text(
        json.dumps(
            {
                "generatedAt": datetime.now().isoformat(timespec="seconds"),
                "corpus": str(args.corpus),
                "temperature": 0.0,
                "totalCost": total_cost,
                "E1": e1,
                "E4": e4,
                "E6": e6,
            },
            ensure_ascii=False,
            indent=2,
        ),
        encoding="utf-8",
    )
    print(f"结果已写入 {output}")


if __name__ == "__main__":
    asyncio.run(main())
