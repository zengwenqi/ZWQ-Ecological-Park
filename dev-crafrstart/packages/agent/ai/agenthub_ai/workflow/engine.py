"""工作流执行引擎：拓扑调度（fan-out 并发 + 汇聚屏障）、节点事件、用量统计与快照（docs/04 §11.4~§11.6）。"""

from __future__ import annotations

import asyncio
import logging
import time
from contextlib import nullcontext
from dataclasses import dataclass
from typing import Any

from agenthub_ai.infra.db import get_database
from agenthub_ai.infra.errors import RETRYABLE, ApiError
from agenthub_ai.infra.ids import ulid
from agenthub_ai.llm.deepseek import DeepSeekClient, LLMError
from agenthub_ai.mcp.client import get_mcp_client
from agenthub_ai.mcp.errors import McpError
from agenthub_ai.mcp.registry import get_registry
from agenthub_ai.mcp.safety import scan_url_arguments, truncate_result
from agenthub_ai.mcp.schema import arguments_size, ensure_arguments
from agenthub_ai.rag.deps import get_bm25, get_embedder, get_qdrant
from agenthub_ai.rag.retrieve.service import RetrievalOptions, retrieve
from agenthub_ai.runtime.events import EventSink
from agenthub_ai.settings import Settings
from agenthub_ai.workflow.dag import (
    DagDefinition,
    DagNode,
    NODE_CONDITION,
    NODE_LLM,
    NODE_RETRIEVER,
    NODE_TOOL,
    RenderContext,
    compare,
    digest,
    incoming_edges,
    is_active,
    payload,
    render,
    render_input,
    topo_order,
)
from agenthub_ai.workflow.snapshot import RunSnapshot, SnapshotStore
from agenthub_ai.workflow.store import (
    STATUS_CANCELLED,
    STATUS_FAILED,
    STATUS_SKIPPED,
    STATUS_SUCCESS,
    TERMINAL_STATUSES,
    WorkflowStore,
    utc_now,
)

logger = logging.getLogger(__name__)

_TOKEN_MAX = 512
_MOCK_TOKEN_SIZE = 64
_MAX_ITEMS = 200
_SNIPPET_LENGTH = 120


@dataclass(slots=True)
class NodeResult:
    output: Any
    tokens_in: int = 0
    tokens_out: int = 0


class WorkflowEngine:
    """单次运行的执行上下文；实例只服务一个 runId。"""

    def __init__(
        self,
        *,
        sink: EventSink,
        settings: Settings,
        store: WorkflowStore,
        snapshots: SnapshotStore,
        client: DeepSeekClient,
        run_id: str,
        workflow_id: str,
        workflow_version: int,
        trace_id: str | None = None,
        inputs: dict[str, Any] | None = None,
        attempt: int = 1,
        start_index: int = -1,
        reuse_outputs: dict[str, Any] | None = None,
        reuse_statuses: dict[str, str] | None = None,
    ) -> None:
        self.sink = sink
        self.settings = settings
        self.store = store
        self.snapshots = snapshots
        self.client = client
        self.run_id = run_id
        self.workflow_id = workflow_id
        self.workflow_version = workflow_version
        self.trace_id = trace_id
        self.inputs = dict(inputs or {})
        self.attempt = attempt
        self.start_index = start_index
        self.reuse_outputs = dict(reuse_outputs or {})
        self.reuse_statuses = dict(reuse_statuses or {})
        self._event_lock = asyncio.Lock()
        self._running_nodes: dict[str, str] = {}
        self._pending: set[str] = set()
        self._tokens_in = 0
        self._tokens_out = 0
        self._order: list[str] = []
        self._nodes: dict[str, DagNode] = {}
        self._failed_node_ids: list[str] = []
        self._node_tokens_emitted = False

    async def execute(self, dag: DagDefinition) -> None:
        cfg = self.settings.workflow
        started_ms = int(time.time() * 1000)
        outputs = dict(self.reuse_outputs)
        statuses = dict(self.reuse_statuses)
        self._tokens_in = 0
        self._tokens_out = 0
        variables = {**dag.variables, **self.inputs}
        self._order = topo_order(dag)
        self._nodes = dag.node_map
        self._pending = {key for index, key in enumerate(self._order) if index >= self.start_index}
        incoming = incoming_edges(dag)
        predecessors = {key: [edge.source for edge in incoming.get(key, [])] for key in self._pending}
        running: dict[str, asyncio.Task[None]] = {}
        remaining = list(self._pending)

        def ready(node_key: str) -> bool:
            """汇聚语义：全部入边来源终态（或不在本次范围）才可调度（docs/04 §11.4）。"""

            return all(
                source not in self._pending or statuses.get(source) in TERMINAL_STATUSES
                for source in predecessors[node_key]
            )

        try:
            await self.store.mark_running(self.run_id)
            await self.sink.emit(
                "start",
                {
                    "requestId": self.trace_id or self.run_id,
                    "messageId": None,
                    "conversationId": None,
                    "runId": self.run_id,
                    "route": "workflow",
                    "mode": "workflow",
                    "model": self.settings.default_model,
                    "startedAt": started_ms,
                },
            )

            try:
                while True:
                    while remaining and len(running) < cfg.max_fanout:
                        if int(time.time() * 1000) - started_ms > cfg.total_timeout_s * 1000:
                            raise ApiError(70012, "工作流运行超时")
                        node_key = next((key for key in remaining if ready(key)), None)
                        if node_key is None:
                            break
                        remaining.remove(node_key)
                        node = self._nodes[node_key]
                        if not is_active(node_key, incoming, statuses, outputs):
                            await self._persist_node_run(node, STATUS_SKIPPED)
                            statuses[node_key] = STATUS_SKIPPED
                            await self._emit_node_quietly(node, STATUS_SKIPPED)
                            continue
                        running[node_key] = asyncio.create_task(
                            self._run_node(node_key, node, variables, outputs, statuses)
                        )

                    if not running:
                        break
                    done, _ = await asyncio.wait(
                        set(running.values()), return_when=asyncio.FIRST_COMPLETED
                    )
                    for node_key in [key for key, task in running.items() if task in done]:
                        task = running.pop(node_key)
                        if task.cancelled():
                            continue
                        error = task.exception()
                        if error is not None:
                            raise error
            except asyncio.CancelledError:
                for task in running.values():
                    task.cancel()
                if running:
                    await asyncio.gather(*running.values(), return_exceptions=True)
                raise
            except Exception:
                for task in running.values():
                    task.cancel()
                if running:
                    await asyncio.gather(*running.values(), return_exceptions=True)
                await self._mark_skipped(self._pending, statuses)
                raise
            finally:
                for task in running.values():
                    task.cancel()
                if running:
                    await asyncio.gather(*running.values(), return_exceptions=True)

            await self._mark_skipped(remaining, statuses)

            latency = int(time.time() * 1000) - started_ms
            await self.store.finish_run(
                self.run_id,
                status=STATUS_SUCCESS,
                outputs=outputs,
                duration_ms=latency,
            )
            await self._save_snapshot(outputs, statuses, [])
            await self.sink.emit(
                "usage",
                {"inputTokens": self._tokens_in, "outputTokens": self._tokens_out, "cost": 0},
            )
            await self.sink.emit(
                "done",
                {
                    "finishReason": "stop",
                    "durationMs": latency,
                    "messageId": None,
                    "inputTokens": self._tokens_in,
                    "outputTokens": self._tokens_out,
                },
            )
            logger.info(
                "workflow_run_success",
                extra={
                    "event": "workflow_run_success",
                    "runId": self.run_id,
                    "workflowId": self.workflow_id,
                    "nodeCount": len(outputs),
                    "tokensIn": self._tokens_in,
                    "tokensOut": self._tokens_out,
                    "durationMs": latency,
                },
            )
        except ApiError as exc:
            latency = int(time.time() * 1000) - started_ms
            await self._finish_failed(exc.code, exc.message, latency, outputs, statuses)
            await self._emit_error(exc.code, exc.message)
            await self.sink.emit(
                "done",
                {
                    "finishReason": "error",
                    "durationMs": latency,
                    "messageId": None,
                    "inputTokens": self._tokens_in,
                    "outputTokens": self._tokens_out,
                },
            )
        except asyncio.CancelledError:
            await self._persist_cancelled(started_ms, statuses)
            raise
        except Exception as exc:  # noqa: BLE001 - 兜底：异常也必须落库并发送 error/done
            latency = int(time.time() * 1000) - started_ms
            message = f"工作流执行失败：{exc}"
            logger.exception(
                "workflow_run_error",
                extra={"event": "workflow_run_error", "runId": self.run_id},
            )
            if not self._failed_node_ids and self._running_nodes:
                self._failed_node_ids = [next(iter(self._running_nodes))]
            await self._finish_failed(70001, message, latency, outputs, statuses)
            await self._emit_error(70001, message)
            await self.sink.emit(
                "done",
                {
                    "finishReason": "error",
                    "durationMs": latency,
                    "messageId": None,
                    "inputTokens": self._tokens_in,
                    "outputTokens": self._tokens_out,
                },
            )
        finally:
            await self.sink.close()

    async def _run_node(
        self,
        node_key: str,
        node: DagNode,
        variables: dict[str, Any],
        outputs: dict[str, Any],
        statuses: dict[str, str],
    ) -> None:
        """执行单个节点；LLM 节点独占事件通道，保证 token 归属最近一次 running。

        docs/05 §11.5 的 token 事件不带 nodeId，前端按最近一次 `workflow_node(running)`
        归属；因此 LLM 节点从 running 到终态必须与兄弟节点互斥，非 LLM 节点只在
        事件发射时短暂加锁，执行过程仍可并行。
        """

        node_start_ms = int(time.time() * 1000)
        rendered = render_input(node, variables, outputs)
        node_run_id = ulid()
        acquired = False
        if node.type == NODE_LLM:
            await self._event_lock.acquire()
            acquired = True
        try:
            self._running_nodes[node_key] = node_run_id
            self._node_tokens_emitted = False
            await self.store.insert_node_run(
                node_run_id=node_run_id,
                run_id=self.run_id,
                node_key=node_key,
                attempt=self.attempt,
                status="running",
                input_digest=digest(rendered),
                input_json=payload(rendered),
                started_at=utc_now(),
            )
            async with (nullcontext() if acquired else self._event_lock):
                await self._emit_node(node, "running")

            result = await self._execute_node(node, variables, outputs)

            duration = int(time.time() * 1000) - node_start_ms
            outputs[node_key] = result.output
            statuses[node_key] = STATUS_SUCCESS
            self._tokens_in += result.tokens_in
            self._tokens_out += result.tokens_out
            await self.store.update_node_run(
                node_run_id,
                status=STATUS_SUCCESS,
                output_digest=digest(result.output),
                output_json=payload(result.output),
                tokens_in=result.tokens_in,
                tokens_out=result.tokens_out,
                duration_ms=duration,
            )
            async with (nullcontext() if acquired else self._event_lock):
                await self._emit_node(node, STATUS_SUCCESS, duration=duration)
            await self._save_snapshot(outputs, statuses, [])
        except asyncio.CancelledError:
            statuses[node_key] = STATUS_CANCELLED
            await self._cancel_node(node, node_run_id, node_start_ms)
            raise
        except ApiError as exc:
            statuses[node_key] = STATUS_FAILED
            self._failed_node_ids = [node_key]
            async with (nullcontext() if acquired else self._event_lock):
                await self._fail_node(node, node_run_id, node_start_ms, exc.code, exc.message)
            raise
        except Exception as exc:  # noqa: BLE001 - 节点异常统一转 70001
            statuses[node_key] = STATUS_FAILED
            self._failed_node_ids = [node_key]
            logger.exception(
                "workflow_node_error",
                extra={"event": "workflow_node_error", "runId": self.run_id, "nodeId": node_key},
            )
            message = f"节点「{node.name or node.id}」执行失败：{exc}"
            async with (nullcontext() if acquired else self._event_lock):
                await self._fail_node(node, node_run_id, node_start_ms, 70001, message)
            raise ApiError(70001, message) from exc
        finally:
            self._running_nodes.pop(node_key, None)
            if acquired:
                self._event_lock.release()

    async def _mark_skipped(self, keys: Any, statuses: dict[str, str]) -> None:
        """把未启动或未达成的节点统一置 skipped，按拓扑序补发事件。"""

        targets = set(keys)
        for node_key in self._order:
            if node_key not in targets or statuses.get(node_key) in TERMINAL_STATUSES:
                continue
            node = self._nodes.get(node_key)
            if node is None:
                continue
            statuses[node_key] = STATUS_SKIPPED
            try:
                await self._persist_node_run(node, STATUS_SKIPPED)
            except Exception as exc:  # noqa: BLE001 - 补记失败不影响主流程
                logger.warning(
                    "workflow_node_skip_persist_failed: %s",
                    exc,
                    extra={
                        "event": "workflow_node_skip_persist_failed",
                        "runId": self.run_id,
                        "nodeId": node_key,
                    },
                )
            await self._emit_node_quietly(node, STATUS_SKIPPED)

    async def _cancel_node(self, node: DagNode, node_run_id: str, node_start_ms: int) -> None:
        """在跑节点被取消时落库并补发 cancelled 事件。"""

        try:
            await self.store.update_node_run(
                node_run_id,
                status=STATUS_CANCELLED,
                duration_ms=int(time.time() * 1000) - node_start_ms,
            )
        except Exception as exc:  # noqa: BLE001 - 取消路径不能抛异常
            logger.warning(
                "workflow_node_cancel_failed: %s",
                exc,
                extra={"event": "workflow_node_cancel_failed", "runId": self.run_id, "nodeId": node.id},
            )
        await self._emit_node_quietly(node, STATUS_CANCELLED)

    async def _execute_node(
        self,
        node: DagNode,
        variables: dict[str, Any],
        outputs: dict[str, Any],
    ) -> NodeResult:
        cfg = self.settings.workflow
        ctx = RenderContext(variables, outputs, node_name=node.name)
        if node.type == NODE_LLM:
            timeout = cfg.node_timeout_s
            coro = self._execute_llm(node, ctx)
        elif node.type == NODE_TOOL:
            timeout = cfg.tool_timeout_s
            coro = self._execute_tool(node, ctx)
        elif node.type == NODE_RETRIEVER:
            timeout = cfg.retriever_timeout_s
            coro = self._execute_retriever(node, ctx)
        elif node.type == NODE_CONDITION:
            timeout = cfg.node_timeout_s
            coro = self._execute_condition(node, ctx)
        else:
            raise ApiError(70007, f"节点类型不支持：{node.type or '空'}")

        try:
            return await asyncio.wait_for(coro, timeout=timeout)
        except asyncio.TimeoutError as exc:
            raise ApiError(70001, f"节点「{node.name or node.id}」执行超时") from exc

    async def _execute_llm(self, node: DagNode, ctx: RenderContext) -> NodeResult:
        cfg = self.settings.workflow
        config = node.config
        template = str(config.get("prompt") or "").strip()
        if not template:
            template = await self.store.resolve_prompt(config.get("promptId")) or ""
        if not template:
            template = cfg.default_prompt
        prompt = render(template, ctx)
        model = str(config.get("model") or self.settings.default_model)
        temperature = _as_float(config.get("temperature"), cfg.default_temperature)
        max_tokens = _as_int(config.get("maxTokens"), cfg.default_max_tokens)

        if not self.client.available:
            return await self._mock_llm(node, prompt)

        emitted = False
        for attempt in range(2):
            try:
                return await self._stream_llm(node, prompt, model, temperature, max_tokens)
            except LLMError as exc:
                emitted = self._node_tokens_emitted
                logger.warning(
                    "workflow_llm_failed",
                    extra={
                        "event": "workflow_llm_failed",
                        "runId": self.run_id,
                        "nodeId": node.id,
                        "attempt": attempt + 1,
                        "retryable": exc.retryable,
                    },
                )
                if attempt == 0 and exc.retryable and not emitted:
                    continue
                raise ApiError(70001, f"节点「{node.name or node.id}」模型调用失败") from exc
        raise ApiError(70001, f"节点「{node.name or node.id}」模型调用失败")

    async def _stream_llm(
        self,
        node: DagNode,
        prompt: str,
        model: str,
        temperature: float,
        max_tokens: int,
    ) -> NodeResult:
        parts: list[str] = []
        tokens_in = 0
        tokens_out = 0
        async for chunk in self.client.stream_chat(
            [{"role": "user", "content": prompt}],
            model=model,
            max_tokens=max_tokens,
            temperature=temperature,
        ):
            if chunk.delta:
                parts.append(chunk.delta)
                self._node_tokens_emitted = True
                for piece in _split(chunk.delta):
                    await self.sink.emit("token", {"delta": piece})
            if chunk.input_tokens is not None:
                tokens_in = int(chunk.input_tokens)
            if chunk.output_tokens is not None:
                tokens_out = int(chunk.output_tokens)

        answer = "".join(parts)
        if not answer.strip():
            raise LLMError("模型返回为空", retryable=True)
        tokens_in = tokens_in or _estimate_tokens(prompt)
        tokens_out = tokens_out or _estimate_tokens(answer)
        return NodeResult(
            {"text": answer, "usage": {"inputTokens": tokens_in, "outputTokens": tokens_out}},
            tokens_in,
            tokens_out,
        )

    async def _mock_llm(self, node: DagNode, prompt: str) -> NodeResult:
        """未配置模型密钥时的本地占位输出，保证离线可验收。"""

        seed = prompt[:200] + "…" if len(prompt) > 200 else prompt
        answer = (
            f"（本地模拟 LLM｜{node.name or node.id}）{seed}\n\n"
            "已结合上游节点结果完成生成。"
        )
        for offset in range(0, len(answer), _MOCK_TOKEN_SIZE):
            self._node_tokens_emitted = True
            await self.sink.emit("token", {"delta": answer[offset : offset + _MOCK_TOKEN_SIZE]})
        tokens_in = _estimate_tokens(prompt)
        tokens_out = _estimate_tokens(answer)
        return NodeResult(
            {"text": answer, "usage": {"inputTokens": tokens_in, "outputTokens": tokens_out}},
            tokens_in,
            tokens_out,
        )

    async def _execute_tool(self, node: DagNode, ctx: RenderContext) -> NodeResult:
        config = node.config
        server_name = str(config.get("server") or "").strip()
        tool_name = str(config.get("tool") or "").strip()
        arguments = _render_value(config.get("args") or {}, ctx)
        if not isinstance(arguments, dict):
            arguments = {}

        try:
            server, spec = await get_registry().resolve(f"{server_name}.{tool_name}")
        except McpError as exc:
            raise ApiError(70001, f"工具不可用或未授权：{server_name}.{tool_name}") from exc

        cfg = self.settings.mcp
        try:
            if arguments_size(arguments) > cfg.args_max_bytes:
                raise McpError(40004, "工具参数超过大小限制")
            ensure_arguments(spec.input_schema, arguments)
            scan_url_arguments(arguments, allow_loopback=cfg.allow_loopback)
            raw = await get_mcp_client(cfg).call_tool(
                server,
                spec.name,
                arguments,
                timeout_ms=min(server.timeout_ms or cfg.call_timeout_ms, int(self.settings.workflow.tool_timeout_s * 1000)),
            )
        except McpError as exc:
            raise ApiError(70001, f"工具调用失败：{exc.message}") from exc
        except Exception as exc:  # noqa: BLE001
            raise ApiError(70001, "工具调用失败") from exc

        result, _ = truncate_result(raw, cfg.result_max_bytes)
        return NodeResult(result)

    async def _execute_retriever(self, node: DagNode, ctx: RenderContext) -> NodeResult:
        config = node.config
        kb_ids = [str(item) for item in (config.get("kbIds") or []) if str(item).strip()]
        query = render(str(config.get("query") or ""), ctx) or str(ctx.variables.get("input") or "")
        top_k = _as_int(config.get("topK"), self.settings.workflow.retriever_top_k)
        top_k = max(1, min(20, top_k))
        empty = {"items": [], "count": 0, "citations": []}
        if not kb_ids or not query.strip():
            return NodeResult(empty)

        embedder = get_embedder()
        qdrant = get_qdrant()
        if not embedder.ready or not qdrant.enabled:
            logger.info(
                "workflow_retriever_degraded",
                extra={"event": "workflow_retriever_degraded", "runId": self.run_id, "nodeId": node.id},
            )
            return NodeResult(empty)

        cfg = self.settings.retrieval
        options = RetrievalOptions(
            dense_top_k=cfg.dense_top_k,
            sparse_top_k=cfg.sparse_top_k,
            rerank_candidates=cfg.rerank_candidates,
            rerank_top_k=top_k,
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
        try:
            result = await retrieve(
                query,
                kb_ids,
                top_k=top_k,
                options=options,
                database=get_database(),
                embedder=embedder,
                qdrant=qdrant,
                bm25=get_bm25(),
            )
        except Exception as exc:  # noqa: BLE001 - 检索失败降级为空结果
            logger.warning(
                "workflow_retriever_failed: %s",
                exc,
                extra={"event": "workflow_retriever_failed", "runId": self.run_id, "nodeId": node.id},
            )
            return NodeResult(empty)

        items = [
            {
                "chunkId": hit.chunk_id,
                "docId": hit.doc_id,
                "score": round(hit.score, 4),
                "snippet": (hit.snippet or "")[:_SNIPPET_LENGTH],
                "title": hit.title,
                "page": hit.page,
            }
            for hit in result.reranked[:_MAX_ITEMS]
        ]
        citations = [
            {
                "index": index,
                "docId": item["docId"],
                "chunkId": item["chunkId"],
                "title": item["title"],
                "page": item["page"],
                "score": item["score"],
                "snippet": item["snippet"],
            }
            for index, item in enumerate(items, start=1)
        ]
        return NodeResult({"items": items, "count": len(items), "citations": citations})

    async def _execute_condition(self, node: DagNode, ctx: RenderContext) -> NodeResult:
        config = node.config
        left = render(str(config.get("left") or ""), ctx)
        op = str(config.get("op") or "")
        return NodeResult(compare(left, op, config.get("right")))

    async def _emit_node(
        self,
        node: DagNode,
        status: str,
        *,
        duration: int = 0,
        error_code: int | None = None,
    ) -> None:
        event: dict[str, Any] = {
            "runId": self.run_id,
            "nodeId": node.id,
            "name": node.name,
            "status": status,
            "attempt": self.attempt,
            "durationMs": int(duration),
        }
        if error_code is not None:
            event["errorCode"] = str(error_code)
        await self.sink.emit("workflow_node", event)

    async def _persist_node_run(self, node: DagNode, status: str) -> None:
        await self.store.insert_node_run(
            node_run_id=ulid(),
            run_id=self.run_id,
            node_key=node.id,
            attempt=self.attempt,
            status=status,
        )

    async def _fail_node(
        self,
        node: DagNode,
        node_run_id: str,
        node_start_ms: int,
        code: int,
        message: str,
    ) -> None:
        duration = int(time.time() * 1000) - node_start_ms
        await self.store.update_node_run(
            node_run_id,
            status=STATUS_FAILED,
            duration_ms=duration,
            error_code=str(code),
            error_message=message,
        )
        await self._emit_node(node, STATUS_FAILED, duration=duration, error_code=code)

    async def _save_snapshot(
        self,
        outputs: dict[str, Any],
        statuses: dict[str, str],
        failed_node_ids: list[str],
    ) -> None:
        await self.snapshots.save(
            RunSnapshot(
                run_id=self.run_id,
                workflow_id=self.workflow_id,
                workflow_version=self.workflow_version,
                outputs=dict(outputs),
                statuses=dict(statuses),
                failed_node_ids=list(failed_node_ids),
                attempt=self.attempt,
            )
        )

    async def _emit_node_quietly(self, node: DagNode, status: str, *, duration: int = 0) -> None:
        try:
            await self._emit_node(node, status, duration=duration)
        except Exception as exc:  # noqa: BLE001 - 断连后事件写入失败不影响落库
            logger.info(
                "workflow_node_emit_skipped: %s",
                exc,
                extra={"event": "workflow_node_emit_skipped", "runId": self.run_id, "nodeId": node.id},
            )

    async def _finish_failed(
        self,
        code: int,
        message: str,
        latency: int,
        outputs: dict[str, Any],
        statuses: dict[str, str],
    ) -> None:
        try:
            await self.store.finish_run(
                self.run_id,
                status=STATUS_FAILED,
                duration_ms=latency,
                error_code=str(code),
                error_message=message,
            )
        except Exception as exc:  # noqa: BLE001 - 落库失败不覆盖原始错误
            logger.warning("workflow_finish_failed: %s", exc, extra={"event": "workflow_finish_failed"})
        await self._save_snapshot(outputs, statuses, self._failed_node_ids)
        logger.warning(
            "workflow_run_failed",
            extra={"event": "workflow_run_failed", "runId": self.run_id, "code": code, "errorMessage": message},
        )

    async def _emit_error(self, code: int, message: str) -> None:
        await self.sink.emit(
            "error",
            {
                "code": int(code),
                "message": message[:200],
                "retryable": bool(RETRYABLE.get(int(code), False)),
            },
        )

    async def _persist_cancelled(self, started_ms: int, statuses: dict[str, str]) -> None:
        """客户端断开时落库：在跑节点 cancelled、未启动节点 skipped（docs/04 §11.6）。"""

        try:
            latency = int(time.time() * 1000) - started_ms
            for node_key, node_run_id in list(self._running_nodes.items()):
                node = self._nodes.get(node_key)
                if node is None:
                    continue
                try:
                    await self.store.update_node_run(
                        node_run_id,
                        status=STATUS_CANCELLED,
                        duration_ms=latency,
                    )
                except Exception as exc:  # noqa: BLE001 - 取消路径不能抛异常
                    logger.warning(
                        "workflow_node_cancel_failed: %s",
                        exc,
                        extra={
                            "event": "workflow_node_cancel_failed",
                            "runId": self.run_id,
                            "nodeId": node_key,
                        },
                    )
                await self._emit_node_quietly(node, STATUS_CANCELLED)
            self._running_nodes.clear()
            await self._mark_skipped(self._pending, statuses)
            await self.store.finish_run(
                self.run_id,
                status=STATUS_CANCELLED,
                duration_ms=latency,
            )
        except Exception as exc:  # noqa: BLE001 - 取消路径不能抛异常
            logger.warning("workflow_cancel_persist_failed: %s", exc, extra={"event": "workflow_cancel_persist_failed"})


def _split(text: str, size: int = _TOKEN_MAX) -> list[str]:
    return [text[offset : offset + size] for offset in range(0, len(text), size)]


def _render_value(value: Any, ctx: RenderContext) -> Any:
    if isinstance(value, dict):
        return {key: _render_value(item, ctx) for key, item in value.items()}
    if isinstance(value, list):
        return [_render_value(item, ctx) for item in value]
    if isinstance(value, str):
        return render(value, ctx)
    return value


def _as_int(value: Any, default: int) -> int:
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def _as_float(value: Any, default: float) -> float:
    try:
        return float(value)
    except (TypeError, ValueError):
        return default


def _estimate_tokens(text: str) -> int:
    return max(1, len(text) // 2)
