"""快速与深度路径节点（docs/04 §3.3、§3.4、§3.5、§7）。"""

from __future__ import annotations

import json
import logging
import time
import uuid
from dataclasses import dataclass, field
from typing import Any

from agenthub_ai.llm.deepseek import DeepSeekClient, LLMError
from agenthub_ai.mcp.client import get_mcp_client
from agenthub_ai.mcp.errors import (
    McpError,
    TOOL_ARGS_INVALID,
    TOOL_CALL_LIMIT,
    TOOL_TIMEOUT,
    TOOL_UNAUTHORIZED,
)
from agenthub_ai.mcp.safety import (
    build_summary,
    clip_arguments,
    scan_url_arguments,
    truncate_result,
)
from agenthub_ai.mcp.schema import arguments_size, ensure_arguments
from agenthub_ai.memory.inject import build_memory_block, build_summary_block, build_system_prompt
from agenthub_ai.prompts.cache import get_prompt_cache
from agenthub_ai.rag.pack import pack_context
from agenthub_ai.rag.retrieve.service import RetrievalOptions, retrieve
from agenthub_ai.runtime.events import EventSink
from agenthub_ai.runtime.state import AgentState, estimate_tokens
from agenthub_ai.runtime.workspace_tools import WORKSPACE_TOOL_NAMES, execute as execute_workspace_tool
from agenthub_ai.settings import RetrievalSettings, Settings

logger = logging.getLogger(__name__)

_TOKEN_MAX = 512

_FORMAT_RULES = """
[回复格式]（必须遵守，否则用户无法阅读）
1. 先给结论：第一段用 1-2 句直接回答用户的问题，最重要的结论用加粗标出，不要铺垫。
2. 再给细节：用「## 小标题」+ 无序列表组织。井号后必须有空格，标题独占一行，每个列表项单独一行且以「- 」开头。
3. 禁止过程独白：回复里不要出现「我先查看了…然后我确认了…接着我验证了…」这类工具调用过程描述，用户可在工具面板自行查看。
4. 连续正文不超过 3 行；超过 3 行的内容必须拆成列表或小标题。
5. 文件路径、命令、字段名一律用行内代码包裹（如 `src/main.py`）；目录结构、代码、配置用代码块展示，不要内嵌在句子里。
6. 只有工具真实返回成功后，才能声称文件已创建、写入或删除；未调用工具时不得编造执行结果。
"""

_WORKSPACE_RULES = """
[工作空间]
1. 本会话已绑定工作空间目录。新增或覆盖文件调用 workspace_write，删除文件调用 workspace_delete，操作会立即生效。
2. 写入前先用 workspace_list / workspace_read 确认现状，避免覆盖用户已有内容。
3. 任务完成后按 [收尾总结] 输出总结；不要复述验证过程或整个文件内容，diff 用户可在右侧看板查看。
"""

# 只要本轮真的执行过工具，就必须以结构化总结收尾，避免任务跑完却没有结论
_TASK_SUMMARY_RULES = """
[收尾总结]（本轮调用了工具时必须遵守）
工具执行结束后必须输出最终总结，不得以开场白、计划或过程描述结束。固定使用三个二级标题：
## 已完成
- 逐条列出真实完成的事项，包含关键文件路径
## 注意事项
- 未完成事项、限制、风险或需要用户确认的点；没有则写「- 无」
## 可优化
- 给出 1-3 条可执行的后续优化建议
只总结真实发生的结果，不得编造；总长度不超过 12 行。
""".strip()

# 模型在收尾轮没有产出正文时，用这段指令强制补一次无工具总结
_FINAL_SUMMARY_PROMPT = (
    "现在结束工具调用，基于以上全部工具执行结果输出本次任务的最终总结。"
    "必须严格使用以下三个二级标题，不要输出其它开场白或过程描述：\n"
    "## 已完成\n- 实际完成的事项（含关键文件路径）\n"
    "## 注意事项\n- 未完成事项、限制、风险或需要用户确认的点（没有则写「- 无」）\n"
    "## 可优化\n- 1-3 条可执行的后续优化建议\n"
    "只总结真实发生的结果，不得编造；总长度不超过 12 行。"
)

# 总结轮本身失败时的兜底文案：只陈述事实，不虚构文件变更
_FALLBACK_SUMMARY = (
    "## 已完成\n- 本轮工具调用已结束。\n"
    "## 注意事项\n- 最终总结生成失败，工具执行明细可在工具面板查看。\n"
    "## 可优化\n- 请重试，或补充更具体的需求后再次发起。"
)

# 非工作空间任务（知识问答、检索类）结束工具调用后，要求直接回答原问题
_FINAL_ANSWER_PROMPT = (
    "现在结束工具调用，不要再调用任何工具。请基于以上全部结果，直接、完整地回答用户最初的问题；"
    "不要输出「已完成/注意事项/可优化」任务总结模板，也不要描述工具调用过程。"
)

_KNOWLEDGE_RULES = """
[引用规则]
1. 仅当回答使用了 <context> 中的内容时，才在句末标注 [n]。
2. n 必须是 <context> 中存在的编号，不得虚构或重复编号。
3. 引用应贴近被支持的结论，不堆在段末。
4. 若 <context> 无法支持回答，明确说明"根据现有资料无法确认"。

[回答要求]
1. 先给结论，再给依据；依据必须来自 <context>。
2. 每个关键结论至少一个引用；同一结论最多两个引用。
3. <context> 不足以回答时，直接说明缺少什么信息，并给出可执行的下一步建议。
4. 不得把 <context> 中的示例、假设、反例当作事实结论。""".strip()

_EMPTY_CONTEXT_RULE = (
    "本轮未检索到知识库片段。若用户已选择知识库，请明确说明未找到相关资料，"
    "不要用通识补充事实性结论；必要时给出可执行的下一步建议。"
)

# ReAct 深度化：仅当 react.enabled 时追加，约束模型的工具自主规划方式（docs/04 §3.14）
_REACT_RULES = """
[工具使用规则]
1. 先判断是否必须调用工具；可直接回答时不要调用。
2. 只调用必要工具，禁止重复相同的工具与参数。
3. 工具失败时先判断能否用其他工具或已有信息回答；连续失败时停止调用并说明限制。
4. 每轮观察后重新判断：信息充分立即给出最终回答，信息不足再选择下一步工具。""".strip()


@dataclass(slots=True)
class RuntimeContext:
    """单轮运行期依赖，避免把不可序列化对象放进状态。"""

    sink: EventSink
    client: DeepSeekClient
    settings: Settings
    model: str
    deadline_at_ms: int
    # 模型档位参数；None 表示沿用 llm.* 全局默认（docs/04 §3.10）
    max_tokens: int | None = None
    temperature: float | None = None
    supports_temperature: bool = True
    answer_parts: list[str] = field(default_factory=list)
    # 深度路径检索依赖；任一缺失时降级为无检索回答
    database: Any = None
    embedder: Any = None
    qdrant: Any = None
    bm25: Any = None
    # ReAct 工具循环依赖；为空时纯文本回答
    tool_registry: Any = None
    tool_definitions: list[dict[str, Any]] | None = None
    tool_name_map: dict[str, str] = field(default_factory=dict)
    allowed_tools: set[str] | None = None
    max_tool_calls: int = 5
    max_steps: int = 6
    # 会话绑定的工作空间目录；非空时启用内置文件工具
    workspace_folder_id: str | None = None
    workspace_user_id: str = ""
    workspace_conversation_id: str = ""
    # ReAct 深度化运行期计数（docs/04 §3.14）；关闭时仅用于日志，不参与判定
    react_seen: dict[str, int] = field(default_factory=dict)
    react_failures: int = 0
    react_disabled: bool = False
    react_stats: dict[str, int] = field(default_factory=dict)


def _split_text(text: str, size: int = _TOKEN_MAX) -> list[str]:
    return [text[offset : offset + size] for offset in range(0, len(text), size)]


async def prepare_node(state: AgentState, ctx: RuntimeContext) -> dict[str, Any]:
    """组装系统提示与历史消息；记忆与摘要按 docs/04 §8.5 的顺序注入。"""

    started = time.perf_counter()
    cfg = ctx.settings.memory
    memory_block, injected = build_memory_block(
        state.get("memory_snippets") or [],
        token_budget=cfg.inject_token_budget,
        item_max_chars=cfg.inject_item_max_chars,
    )
    summary_block = build_summary_block(state.get("summary"))
    # 快速路径用 chat.system，深度路径用 rag.answer；取启用版本，缺失回退配置文案
    prompt_key = "rag.answer" if state.get("route") == "deep" else "chat.system"
    base_prompt = await get_prompt_cache().get_active(prompt_key, ctx.settings.llm.system_prompt)
    system_prompt = build_system_prompt(
        base_prompt,
        memory_block=memory_block,
        summary_block=summary_block,
    )
    # 排版与工具诚实性约束放在系统提示末尾，优先级高于模板正文
    tail = [_FORMAT_RULES]
    if ctx.workspace_folder_id:
        tail.append(_WORKSPACE_RULES)
        # 三段式收尾只用于真正的工作空间/文件任务；知识问答即使调用了检索工具也不套用
        tail.append(_TASK_SUMMARY_RULES)
    system_prompt = "\n\n".join([system_prompt, *tail])

    history_turns = state.get("history_turns", 6)
    messages: list[dict[str, str]] = [{"role": "system", "content": system_prompt}]
    history = (state.get("history") or [])[-(history_turns * 2) :] if history_turns else []
    messages.extend(history)
    messages.append({"role": "user", "content": state["question"]})

    logger.info(
        "runtime_prepare",
        extra={
            "event": "runtime_prepare",
            "nodeName": "prepare",
            "promptKey": prompt_key,
            "messageCount": len(messages),
            "memoryCount": len(injected),
            "historyCount": len(history),
            "durationMs": int((time.perf_counter() - started) * 1000),
        },
    )
    return {"system_prompt": system_prompt, "messages": messages}


async def fast_llm_node(state: AgentState, ctx: RuntimeContext) -> dict[str, Any]:
    """单次流式生成，不挂工具；token 逐段发射。"""

    answer, finish_reason, usage, _ = await _stream_answer(state["messages"], ctx, node_name="fast_llm")
    return {"answer": answer, "finish_reason": finish_reason, "usage": usage}


async def retrieve_node(state: AgentState, ctx: RuntimeContext) -> dict[str, Any]:
    """深度路径检索：双路召回 → 重排 → 父块回溯 → 装箱，并一次性发送引用事件。"""

    kb_ids = list(state.get("kb_ids") or [])
    if not kb_ids:
        logger.info(
            "runtime_retrieve_skipped",
            extra={"event": "runtime_retrieve_skipped", "nodeName": "retrieve", "reason": "no_kb"},
        )
        return {"retrieved": [], "citations": [], "context_block": "", "retrieval_stats": {"skipped": "no_kb"}}

    if any(item is None for item in (ctx.database, ctx.embedder, ctx.qdrant, ctx.bm25)):
        logger.info(
            "runtime_retrieve_skipped",
            extra={"event": "runtime_retrieve_skipped", "nodeName": "retrieve", "reason": "deps_unavailable"},
        )
        return {
            "retrieved": [],
            "citations": [],
            "context_block": "",
            "retrieval_stats": {"skipped": "deps_unavailable"},
        }

    cfg = ctx.settings.retrieval
    options = build_retrieval_options(cfg)
    history = [
        str(item.get("content") or "")
        for item in state.get("history") or []
        if item.get("role") == "user" and str(item.get("content") or "").strip()
    ]
    started = time.perf_counter()
    try:
        result = await retrieve(
            state["question"],
            kb_ids,
            top_k=cfg.rerank_top_k,
            options=options,
            database=ctx.database,
            embedder=ctx.embedder,
            qdrant=ctx.qdrant,
            bm25=ctx.bm25,
            llm=ctx.client if cfg.decompose_llm_enabled or cfg.rewrite_llm_enabled else None,
            history=history,
        )
    except Exception:
        logger.exception(
            "runtime_retrieve_failed",
            extra={"event": "runtime_retrieve_failed", "nodeName": "retrieve", "kbCount": len(kb_ids)},
        )
        return {
            "retrieved": [],
            "citations": [],
            "context_block": "",
            "retrieval_stats": {"skipped": "failed"},
        }

    mm = ctx.settings.multimodal
    packed = pack_context(
        result.reranked,
        table_enabled=mm.table_enabled,
        table_min_rows=mm.table_min_rows,
        table_max_rows=mm.table_max_rows,
        table_cell_max_chars=mm.table_cell_max_chars,
        table_max_chars=mm.table_max_chars,
    )
    for citation in packed.citations:
        await ctx.sink.emit("citation", citation.event_payload())

    stats = {
        "denseCount": len(result.dense),
        "sparseCount": len(result.sparse),
        "subQueryCount": len(result.sub_queries),
        "decomposeMethod": result.decompose_method,
        "rerankedCount": len(result.reranked),
        "citationCount": len(packed.citations),
        "tokenEstimate": packed.token_estimate,
        "skipped": packed.skipped,
        "degraded": list(result.degraded),
        "durationMs": int((time.perf_counter() - started) * 1000),
    }
    logger.info(
        "runtime_retrieve_end",
        extra={"event": "runtime_retrieve_end", "nodeName": "retrieve", "kbCount": len(kb_ids), **stats},
    )
    retrieved = [
        {
            "chunkId": citation.chunk_id,
            "parentId": citation.parent_id,
            "docId": citation.doc_id,
            "score": round(citation.score, 3),
        }
        for citation in packed.citations
    ]
    return {
        "retrieved": retrieved,
        "citations": [citation.event_payload() for citation in packed.citations],
        "context_block": packed.block,
        "retrieval_stats": stats,
    }


def build_retrieval_options(cfg: RetrievalSettings) -> RetrievalOptions:
    """把配置映射为检索参数；深度路径与多智能体子任务共用同一口径。"""

    return RetrievalOptions(
        dense_top_k=cfg.dense_top_k,
        sparse_top_k=cfg.sparse_top_k,
        rerank_candidates=cfg.rerank_candidates,
        rerank_top_k=cfg.rerank_top_k,
        rrf_k=cfg.rrf_k,
        rerank_min_score=cfg.rerank_min_score,
        candidate_pool=cfg.candidate_pool,
        dense_weight=cfg.dense_weight,
        sparse_weight=cfg.sparse_weight,
        decompose_enabled=cfg.decompose_enabled,
        decompose_max_queries=cfg.decompose_max_queries,
        decompose_min_chars=cfg.decompose_min_chars,
        decompose_min_sub_chars=cfg.decompose_min_sub_chars,
        decompose_llm_enabled=cfg.decompose_llm_enabled,
        decompose_timeout_s=cfg.decompose_timeout_s,
        graph_enabled=cfg.graph_enabled,
        graph_top_k=cfg.graph_top_k,
        graph_weight=cfg.graph_weight,
        graph_expand_enabled=cfg.graph_expand_enabled,
        graph_expand_seeds=cfg.graph_expand_seeds,
        graph_expand_limit=cfg.graph_expand_limit,
        graph_expand_decay=cfg.graph_expand_decay,
        graph_max_entities=cfg.graph_max_entities,
        graph_expand_hops=cfg.graph_expand_hops,
        graph_entity_aliases=cfg.graph_entity_aliases,
        graph_min_weight=cfg.graph_min_weight,
        graph_bonus=cfg.graph_bonus,
        fusion_adaptive_enabled=cfg.fusion_adaptive_enabled,
        fusion_dedupe_enabled=cfg.fusion_dedupe_enabled,
        fusion_doc_quota=cfg.fusion_doc_quota,
        fusion_simhash_distance=cfg.fusion_simhash_distance,
        layer_enabled=cfg.layer_enabled,
        layer_parent_top_k=cfg.layer_parent_top_k,
        layer_sibling_limit=cfg.layer_sibling_limit,
        layer_sibling_weight=cfg.layer_sibling_weight,
        rewrite_enabled=cfg.rewrite_enabled,
        rewrite_llm_enabled=cfg.rewrite_llm_enabled,
        rewrite_timeout_s=cfg.rewrite_timeout_s,
        rewrite_min_chars=cfg.rewrite_min_chars,
        rewrite_max_multiplier=cfg.rewrite_max_multiplier,
        rewrite_history_turns=cfg.rewrite_history_turns,
        rewrite_cache_ttl_s=cfg.rewrite_cache_ttl_s,
        synonym_enabled=cfg.synonym_enabled,
        synonym_map=cfg.synonym_map,
        synonym_max_expansions=cfg.synonym_max_expansions,
        synonym_weight=cfg.synonym_weight,
        multivec_enabled=cfg.multivec_enabled,
        multivec_max_queries=cfg.multivec_max_queries,
        multivec_doc_top_k=cfg.multivec_doc_top_k,
        multivec_weight=cfg.multivec_weight,
        multivec_min_score=cfg.multivec_min_score,
    )


async def deep_agent_node(state: AgentState, ctx: RuntimeContext) -> dict[str, Any]:
    """深度路径生成节点：带工具定义流式生成，解析工具调用后交由 tools 节点执行。"""
    steps = int(state.get("steps") or 0) + 1
    react_on = ctx.settings.react.enabled
    ready = bool(state.get("deep_prompt_ready"))
    messages = _deep_messages(state, ctx, ready, react_on=react_on)

    if steps > ctx.max_steps:
        logger.info(
            "runtime_step_limit",
            extra={"event": "runtime_step_limit", "nodeName": "deep_agent", "steps": steps},
        )
        # 轮次耗尽也要给出收尾：工作空间任务走三段式总结，普通问答直接补回答
        if ctx.workspace_folder_id:
            _, summary_usage = await _stream_final_summary(messages, ctx)
        else:
            _, summary_usage = await _stream_final_answer(messages, ctx)
        return {
            "messages": messages,
            "steps": steps,
            "deep_prompt_ready": True,
            "pending_tool_calls": [],
            "answer": "".join(ctx.answer_parts),
            "usage": _merge_usage(state.get("usage"), summary_usage),
            "finish_reason": "step_limit",
        }
    if ctx.deadline_at_ms and int(time.time() * 1000) >= ctx.deadline_at_ms:
        logger.warning(
            "runtime_deadline_exceeded",
            extra={"event": "runtime_deadline_exceeded", "nodeName": "deep_agent", "steps": steps},
        )
        return {"steps": steps, "pending_tool_calls": [], "finish_reason": "timeout"}

    exhausted = bool(state.get("tool_budget_exhausted"))
    # 循环检测或连续失败后不再向模型提供工具，强制基于已有观察收尾
    disabled = react_on and ctx.react_disabled
    tools = None if (exhausted or disabled) else (ctx.tool_definitions or None)

    before = len(ctx.answer_parts)
    # 允许空正文：收尾轮为空时会自动补一次总结，而不是直接报错
    answer, finish_reason, usage, tool_calls = await _stream_answer(
        messages,
        ctx,
        node_name="deep_agent",
        tools=tools,
        allow_empty=True,
    )
    delta_answer = "".join(ctx.answer_parts[before:])
    merged_usage = _merge_usage(state.get("usage"), usage)

    # 模型函数名（下划线）还原为对外逻辑名（点号），事件与落库保持一致
    if tool_calls and ctx.tool_name_map:
        for call in tool_calls:
            model_name = str(call.get("name") or "")
            public_name = ctx.tool_name_map.get(model_name)
            if public_name:
                call["modelName"] = model_name
                call["name"] = public_name

    if tool_calls and tools:
        messages.append(
            {
                "role": "assistant",
                "content": delta_answer,
                "tool_calls": [
                    {
                        "id": call["callId"],
                        "type": "function",
                        "function": {
                            "name": call.get("modelName") or call["name"],
                            "arguments": call["rawArguments"] or "{}",
                        },
                    }
                    for call in tool_calls
                ],
            }
        )
        logger.info(
            "runtime_tool_calls",
            extra={
                "event": "runtime_tool_calls",
                "nodeName": "deep_agent",
                "steps": steps,
                "toolCount": len(tool_calls),
                "tools": [call["name"] for call in tool_calls],
            },
        )
        return {
            "messages": messages,
            "steps": steps,
            "deep_prompt_ready": True,
            "pending_tool_calls": tool_calls,
            "usage": merged_usage,
            "finish_reason": "",
        }

    # 本轮没有任何正文（模型只发起了工具调用或返回空内容）时必须补一次收尾；
    # 工作空间任务输出三段式总结，普通问答则直接补答用户问题。
    if not delta_answer.strip():
        if ctx.workspace_folder_id:
            _, summary_usage = await _stream_final_summary(messages, ctx)
        else:
            _, summary_usage = await _stream_final_answer(messages, ctx)
        merged_usage = _merge_usage(merged_usage, summary_usage)
        answer = "".join(ctx.answer_parts)

    final_reason = "tool_limit" if exhausted else (finish_reason or "stop")
    return {
        "messages": messages,
        "steps": steps,
        "deep_prompt_ready": True,
        "pending_tool_calls": [],
        "usage": merged_usage,
        "answer": answer,
        "finish_reason": final_reason,
    }


async def tools_node(state: AgentState, ctx: RuntimeContext) -> dict[str, Any]:
    """顺序执行本轮工具调用；单工具失败只写 failed 结果，不终止整轮。

    ReAct 深度化开启时额外做三件事：相同工具+参数重复调用判定、连续失败熔断、
    执行后注入观察摘要驱动下一轮再规划（docs/04 §3.14）。关闭时行为与既有链路一致。
    """

    pending = [item for item in (state.get("pending_tool_calls") or []) if item]
    messages = list(state.get("messages") or [])
    results: list[dict[str, Any]] = []
    tool_steps = int(state.get("tool_steps") or 0)
    react = ctx.settings.react
    react_on = react.enabled
    stop_reason = ""
    for call in pending:
        if tool_steps >= ctx.max_tool_calls:
            break
        if react_on and ctx.react_disabled:
            break
        if react_on:
            signature = _tool_signature(call)
            seen = ctx.react_seen.get(signature, 0)
            if seen > react.max_duplicate_calls:
                stop_reason = "loop"
                ctx.react_disabled = True
                ctx.react_stats["duplicateSkipped"] = ctx.react_stats.get("duplicateSkipped", 0) + 1
                record, content = await _skip_duplicate(call, ctx)
                messages.append(
                    {
                        "role": "tool",
                        "tool_call_id": call.get("callId") or "",
                        "content": content,
                    }
                )
                results.append(record)
                logger.info(
                    "react_loop_detected",
                    extra={
                        "event": "react_loop_detected",
                        "nodeName": "tools",
                        "tool": call.get("name"),
                        "seen": seen,
                        "maxDuplicateCalls": react.max_duplicate_calls,
                    },
                )
                break
            ctx.react_seen[signature] = seen + 1
        tool_steps += 1
        record, content = await _execute_tool(call, ctx)
        messages.append(
            {
                "role": "tool",
                "tool_call_id": call.get("callId") or "",
                "content": content,
            }
        )
        results.append(record)
        if react_on:
            if record.get("status") == "success":
                ctx.react_failures = 0
            else:
                ctx.react_failures += 1
                if ctx.react_failures >= react.max_consecutive_failures:
                    stop_reason = stop_reason or "failure"
                    ctx.react_disabled = True
                    ctx.react_stats["failureStops"] = ctx.react_stats.get("failureStops", 0) + 1
                    logger.warning(
                        "react_tool_failure_stop",
                        extra={
                            "event": "react_tool_failure_stop",
                            "nodeName": "tools",
                            "failures": ctx.react_failures,
                            "maxConsecutiveFailures": react.max_consecutive_failures,
                        },
                    )
                    break

    if react_on and react.replan_hint and results:
        messages.append(
            {
                "role": "system",
                "content": _build_observation(results, react, stop_reason=stop_reason),
            }
        )

    exhausted = tool_steps >= ctx.max_tool_calls
    logger.info(
        "runtime_tools_end",
        extra={
            "event": "runtime_tools_end",
            "nodeName": "tools",
            "executed": len(results),
            "toolSteps": tool_steps,
            "exhausted": exhausted,
            "statuses": [item["status"] for item in results],
            "reactEnabled": react_on,
            "reactStop": stop_reason,
            "reactFailures": ctx.react_failures,
        },
    )
    return {
        "messages": messages,
        "pending_tool_calls": [],
        "tool_steps": tool_steps,
        "tool_results": list(state.get("tool_results") or []) + results,
        "tool_budget_exhausted": exhausted,
    }


def _tool_signature(call: dict[str, Any]) -> str:
    """工具名 + 规范化参数，用于识别重复调用。"""

    arguments = call.get("arguments") if isinstance(call.get("arguments"), dict) else {}
    try:
        raw = json.dumps(arguments, sort_keys=True, ensure_ascii=False, separators=(",", ":"))
    except (TypeError, ValueError):
        raw = str(arguments)
    return f"{call.get('name') or ''}|{raw}"


async def _skip_duplicate(call: dict[str, Any], ctx: RuntimeContext) -> tuple[dict[str, Any], str]:
    """重复调用不触达 MCP，仅回填失败结果并保持事件顺序完整。"""

    tool_name = str(call.get("name") or "")
    call_id = str(call.get("callId") or "")
    summary = "重复调用已跳过（疑似循环）"
    server_id = ""
    if ctx.tool_registry is not None:
        try:
            server, _ = await ctx.tool_registry.resolve(tool_name, enabled_only=True)
            server_id = server.id
        except McpError:
            server_id = ""
    await ctx.sink.emit(
        "tool_call",
        {
            "callId": call_id,
            "tool": tool_name,
            "server": server_id,
            "arguments": clip_arguments(call.get("arguments") if isinstance(call.get("arguments"), dict) else {}),
            "startedAt": int(time.time() * 1000),
        },
    )
    await ctx.sink.emit(
        "tool_result",
        {
            "callId": call_id,
            "tool": tool_name,
            "status": "failed",
            "durationMs": 0,
            "summary": summary,
            "truncated": False,
            "errorCode": TOOL_CALL_LIMIT,
        },
    )
    envelope = {
        "tool": tool_name,
        "status": "failed",
        "truncated": False,
        "error": {"code": TOOL_CALL_LIMIT, "message": summary},
    }
    content = json.dumps(envelope, ensure_ascii=False, separators=(",", ":"))
    record = {
        "callId": call_id,
        "tool": tool_name,
        "status": "failed",
        "durationMs": 0,
        "truncated": False,
        "errorCode": TOOL_CALL_LIMIT,
        "summary": summary,
        "attempts": 0,
    }
    return record, content


def _build_observation(
    results: list[dict[str, Any]],
    react: Any,
    *,
    stop_reason: str = "",
) -> str:
    """把本轮工具结果压缩成观察摘要，推动模型进入下一轮再规划。"""

    lines = ["[观察摘要]"]
    for item in results:
        summary = " ".join(str(item.get("summary") or "").split())
        lines.append(
            f"- {item.get('tool')}: {item.get('status')} ({item.get('durationMs', 0)}ms) {summary}".strip()
        )
    if stop_reason == "loop":
        lines.append("检测到重复的工具调用，已停止继续调用。请基于以上观察直接给出最终回答。")
    elif stop_reason == "failure":
        lines.append("工具连续失败，已停止继续调用。请基于以上观察说明限制并给出可执行的下一步建议。")
    else:
        lines.append("请基于以上观察重新判断：信息充分时直接给出最终回答；如需继续调用，避免重复相同工具与参数。")
    return "\n".join(lines)[: react.observation_max_chars]


async def _execute_tool(call: dict[str, Any], ctx: RuntimeContext) -> tuple[dict[str, Any], str]:
    """校验白名单与 Schema 后执行；返回落状态记录与回填模型的 JSON 文本。"""

    tool_name = str(call.get("name") or "")
    call_id = str(call.get("callId") or "")
    arguments = call.get("arguments") if isinstance(call.get("arguments"), dict) else {}
    # 工作空间内置工具不经过 MCP，写/删内部走审批流程
    if tool_name.lower() in WORKSPACE_TOOL_NAMES:
        return await execute_workspace_tool(call, ctx)
    cfg = ctx.settings.mcp
    react = ctx.settings.react
    started = time.perf_counter()

    server = None
    spec = None
    resolve_error: McpError | None = None
    if ctx.tool_registry is not None:
        try:
            server, spec = await ctx.tool_registry.resolve(tool_name, enabled_only=True)
        except McpError as exc:
            resolve_error = exc

    await ctx.sink.emit(
        "tool_call",
        {
            "callId": call_id,
            "tool": tool_name,
            "server": server.id if server else "",
            "arguments": clip_arguments(arguments),
            "startedAt": int(time.time() * 1000),
        },
    )

    status = "success"
    error_code: int | None = None
    truncated = False
    summary = ""
    result: Any = None
    attempts = 0
    try:
        lowered = tool_name.lower()
        if ctx.allowed_tools is not None and lowered not in ctx.allowed_tools:
            raise McpError(TOOL_UNAUTHORIZED, f"工具未授权: {tool_name}")
        if not call.get("argumentsValid", True):
            raise McpError(TOOL_ARGS_INVALID, "工具参数不是合法 JSON")
        if resolve_error is not None:
            raise resolve_error
        if server is None or spec is None:
            raise McpError(TOOL_UNAUTHORIZED, f"工具不可用: {tool_name}")
        if arguments_size(arguments) > cfg.args_max_bytes:
            raise McpError(TOOL_ARGS_INVALID, "工具参数超过大小限制")
        ensure_arguments(spec.input_schema, arguments)
        scan_url_arguments(arguments, allow_loopback=cfg.allow_loopback)
        # ReAct 深度化：失败重试只发生在真实调用层，参数/授权校验失败不重试
        max_attempts = 1 + (react.retry_failed_tools if react.enabled else 0)
        while True:
            attempts += 1
            try:
                raw = await get_mcp_client(cfg).call_tool(
                    server,
                    spec.name,
                    arguments,
                    timeout_ms=server.timeout_ms,
                )
                break
            except Exception:
                if attempts >= max_attempts:
                    raise
                ctx.react_stats["retries"] = ctx.react_stats.get("retries", 0) + 1
                logger.warning(
                    "react_tool_retry",
                    extra={
                        "event": "react_tool_retry",
                        "nodeName": "tools",
                        "tool": tool_name,
                        "callId": call_id,
                        "attempt": attempts,
                    },
                )
        result, truncated = truncate_result(raw, cfg.result_max_bytes)
        summary = build_summary(raw) or "工具执行成功"
    except McpError as exc:
        status = "timeout" if exc.code == TOOL_TIMEOUT else "failed"
        error_code = exc.code
        summary = exc.message[:500]
    except Exception:
        logger.exception(
            "runtime_tool_failed",
            extra={"event": "runtime_tool_failed", "tool": tool_name, "callId": call_id},
        )
        status = "failed"
        error_code = 40008
        summary = "工具执行失败"

    duration_ms = int((time.perf_counter() - started) * 1000)
    await ctx.sink.emit(
        "tool_result",
        {
            "callId": call_id,
            "tool": tool_name,
            "status": status,
            "durationMs": duration_ms,
            "summary": summary[:500],
            "truncated": truncated,
            "errorCode": error_code,
        },
    )

    envelope: dict[str, Any] = {
        "tool": tool_name,
        "status": status,
        "truncated": truncated,
    }
    if status == "success":
        envelope["data"] = result
    else:
        envelope["error"] = {"code": error_code, "message": summary[:200]}
    clipped, _ = truncate_result(envelope, cfg.result_max_bytes)
    content = json.dumps(clipped, ensure_ascii=False, separators=(",", ":"), default=str)
    record = {
        "callId": call_id,
        "tool": tool_name,
        "status": status,
        "durationMs": duration_ms,
        "truncated": truncated,
        "errorCode": error_code,
    }
    # 观察摘要需要简短结果文本；仅在 ReAct 深度化开启时扩展状态记录
    if react.enabled:
        record["summary"] = summary[:500]
        record["attempts"] = attempts
    return record, content


def _deep_messages(
    state: AgentState, ctx: RuntimeContext, ready: bool, *, react_on: bool = False
) -> list[dict[str, Any]]:
    """首轮追加知识规则与 <context>；后续轮次复用已带规则的消息体。"""

    block = state.get("context_block") or ""
    if block:
        extra = f"{_KNOWLEDGE_RULES}\n\n{block}"
    elif state.get("kb_ids") and not ctx.workspace_folder_id:
        # 纯问答场景才提示“未检索到资料”；工作空间任务是执行类请求，不能用该限制挡住正常作答
        extra = _EMPTY_CONTEXT_RULE
    else:
        extra = ""
    # ReAct 深度化仅追加提示词，不改变消息结构；关闭时与既有链路逐字一致
    if react_on:
        extra = f"{extra}\n\n{_REACT_RULES}"
    messages: list[dict[str, Any]] = [dict(item) for item in (state.get("messages") or [])]
    if not messages:
        return [{"role": "system", "content": extra}]
    if not ready:
        messages[0] = {
            "role": messages[0].get("role", "system"),
            "content": messages[0].get("content", "") + "\n\n" + extra,
        }
    return messages


def _merge_usage(previous: dict[str, Any] | None, current: dict[str, Any] | None) -> dict[str, int]:
    previous = previous or {}
    current = current or {}
    return {
        "inputTokens": int(previous.get("inputTokens") or 0) + int(current.get("inputTokens") or 0),
        "outputTokens": int(previous.get("outputTokens") or 0) + int(current.get("outputTokens") or 0),
        "cost": 0,
    }


async def _stream_final_summary(
    messages: list[dict[str, Any]], ctx: RuntimeContext
) -> tuple[str, dict[str, int]]:
    """收尾轮没有正文时，强制补一次无工具总结并流式下发。

    模型有时在工具调用结束后返回空内容，此时仅凭 answer_parts 累积的
    开场白会让任务看起来“没有做完”。这里追加一条明确的总结指令，
    保证用户一定看到已完成/注意事项/可优化三段结论。
    """

    empty_usage = {"inputTokens": 0, "outputTokens": 0, "cost": 0}
    if ctx.deadline_at_ms and int(time.time() * 1000) >= ctx.deadline_at_ms:
        return "", empty_usage

    summary_messages = [*messages, {"role": "user", "content": _FINAL_SUMMARY_PROMPT}]
    before = len(ctx.answer_parts)
    usage = empty_usage
    try:
        _, _, usage, _ = await _stream_answer(
            summary_messages,
            ctx,
            node_name="final_summary",
            tools=None,
        )
    except LLMError as exc:
        logger.warning(
            "runtime_final_summary_failed",
            extra={
                "event": "runtime_final_summary_failed",
                "nodeName": "final_summary",
                "code": exc.code,
            },
        )
    text = "".join(ctx.answer_parts[before:])
    if not text.strip():
        # 总结轮失败时也要给出可读结尾，不能让任务静默结束
        text = _FALLBACK_SUMMARY
        ctx.answer_parts.append(text)
        for piece in _split_text(text):
            await ctx.sink.emit("token", {"delta": piece})
        usage = usage | {"outputTokens": estimate_tokens(text)}
    return text, usage


async def _stream_final_answer(
    messages: list[dict[str, Any]], ctx: RuntimeContext
) -> tuple[str, dict[str, int]]:
    """非工作空间问答在工具调用结束后仍无正文时，强制补一次直接回答。

    知识问答不应套用任务总结模板，这里用普通回答指令收尾，
    避免用户只看到「已完成/注意事项/可优化」而拿不到问题答案。
    """

    empty_usage = {"inputTokens": 0, "outputTokens": 0, "cost": 0}
    if ctx.deadline_at_ms and int(time.time() * 1000) >= ctx.deadline_at_ms:
        return "", empty_usage

    answer_messages = [*messages, {"role": "user", "content": _FINAL_ANSWER_PROMPT}]
    before = len(ctx.answer_parts)
    usage = empty_usage
    try:
        _, _, usage, _ = await _stream_answer(
            answer_messages,
            ctx,
            node_name="final_answer",
            tools=None,
        )
    except LLMError as exc:
        logger.warning(
            "runtime_final_answer_failed",
            extra={
                "event": "runtime_final_answer_failed",
                "nodeName": "final_answer",
                "code": exc.code,
            },
        )
    text = "".join(ctx.answer_parts[before:])
    if not text.strip():
        text = "抱歉，本轮没有生成有效回答，请重试或补充更具体的信息。"
        ctx.answer_parts.append(text)
        for piece in _split_text(text):
            await ctx.sink.emit("token", {"delta": piece})
        usage = usage | {"outputTokens": estimate_tokens(text)}
    return text, usage


def _merge_tool_delta(accumulated: dict[int, dict[str, Any]], delta: dict[str, Any]) -> None:
    try:
        index = int(delta.get("index") or 0)
    except (TypeError, ValueError):
        index = 0
    slot = accumulated.setdefault(index, {"callId": "", "name": "", "arguments": ""})
    if delta.get("id"):
        slot["callId"] = str(delta["id"])
    function = delta.get("function")
    if isinstance(function, dict):
        if function.get("name"):
            slot["name"] += str(function["name"])
        if function.get("arguments"):
            slot["arguments"] += str(function["arguments"])


def _collect_tool_calls(accumulated: dict[int, dict[str, Any]]) -> list[dict[str, Any]]:
    calls: list[dict[str, Any]] = []
    for index in sorted(accumulated):
        slot = accumulated[index]
        name = str(slot.get("name") or "").strip()
        if not name:
            continue
        raw = str(slot.get("arguments") or "").strip() or "{}"
        try:
            parsed = json.loads(raw)
            valid = isinstance(parsed, dict)
        except json.JSONDecodeError:
            parsed = {}
            valid = False
        calls.append(
            {
                "callId": slot.get("callId") or f"call_{uuid.uuid4().hex[:16]}",
                "name": name[:96],
                "arguments": parsed if isinstance(parsed, dict) else {},
                "rawArguments": raw,
                "argumentsValid": valid,
            }
        )
    return calls


async def _stream_answer(
    messages: list[dict[str, Any]],
    ctx: RuntimeContext,
    *,
    node_name: str,
    tools: list[dict[str, Any]] | None = None,
    max_tokens: int | None = None,
    allow_empty: bool = False,
) -> tuple[str, str, dict[str, int], list[dict[str, Any]]]:
    started = time.perf_counter()
    usage = {"inputTokens": 0, "outputTokens": 0, "cost": 0}
    finish_reason = "stop"
    accumulated: dict[int, dict[str, Any]] = {}

    logger.info(
        "runtime_llm_start",
        extra={
            "event": "runtime_llm_start",
            "nodeName": node_name,
            "model": ctx.model,
            "messageCount": len(messages),
            "toolCount": len(tools or []),
        },
    )

    async for chunk in ctx.client.stream_chat(
        messages,
        model=ctx.model,
        max_tokens=max_tokens if max_tokens is not None else ctx.max_tokens,
        temperature=ctx.temperature,
        supports_temperature=ctx.supports_temperature,
        tools=tools,
    ):
        if chunk.finish_reason:
            finish_reason = chunk.finish_reason
        if chunk.input_tokens is not None:
            usage["inputTokens"] = chunk.input_tokens
        if chunk.output_tokens is not None:
            usage["outputTokens"] = chunk.output_tokens
        for delta_call in chunk.tool_calls:
            _merge_tool_delta(accumulated, delta_call)
        # 思考内容只作为过程展示，单独标记下发，不进入最终回答正文
        if chunk.reasoning:
            for piece in _split_text(chunk.reasoning):
                await ctx.sink.emit("token", {"delta": piece, "reasoning": True})
        if not chunk.delta:
            continue
        ctx.answer_parts.append(chunk.delta)
        for piece in _split_text(chunk.delta):
            await ctx.sink.emit("token", {"delta": piece})

    answer = "".join(ctx.answer_parts)
    tool_calls = _collect_tool_calls(accumulated)
    if not answer and not tool_calls and not allow_empty:
        raise LLMError("模型未返回任何内容", code=90001, retryable=True)

    prompt_text = "".join(str(message.get("content", "")) for message in messages)
    if usage["inputTokens"] <= 0:
        usage["inputTokens"] = estimate_tokens(prompt_text)
    if usage["outputTokens"] <= 0 and answer:
        usage["outputTokens"] = estimate_tokens(answer)

    logger.info(
        "runtime_llm_end",
        extra={
            "event": "runtime_llm_end",
            "nodeName": node_name,
            "model": ctx.model,
            "finishReason": finish_reason,
            "inputTokens": usage["inputTokens"],
            "outputTokens": usage["outputTokens"],
            "answerLength": len(answer),
            "toolCallCount": len(tool_calls),
            "durationMs": int((time.perf_counter() - started) * 1000),
        },
    )
    return answer, finish_reason, usage, tool_calls


async def finalize_node(state: AgentState, ctx: RuntimeContext) -> dict[str, Any]:
    """兜底用量，保证 usage 事件字段完整；引用校验在 M3 接入。"""

    usage = state.get("usage") or {}
    answer = state.get("answer") or ""
    if usage.get("outputTokens", 0) <= 0 and answer:
        usage = usage | {"outputTokens": estimate_tokens(answer)}
    if usage.get("inputTokens", 0) <= 0:
        usage = usage | {"inputTokens": estimate_tokens(state.get("question", ""))}
    logger.info(
        "runtime_finalize",
        extra={
            "event": "runtime_finalize",
            "nodeName": "finalize",
            "finishReason": state.get("finish_reason", "stop"),
            "answerLength": len(answer),
            "reactEnabled": ctx.settings.react.enabled,
            "reactStats": dict(ctx.react_stats),
            "reactDisabled": ctx.react_disabled,
        },
    )
    return {"usage": usage}
