"""LangGraph 图编排：快速子图与深度子图（docs/04 §3.3、§3.5）。"""

from __future__ import annotations

from functools import partial
from typing import Any

from langgraph.graph import END, START, StateGraph

from agenthub_ai.runtime.multi_agent import aggregator_node, executors_node, planner_node
from agenthub_ai.runtime.nodes import (
    RuntimeContext,
    deep_agent_node,
    fast_llm_node,
    finalize_node,
    prepare_node,
    retrieve_node,
    tools_node,
)
from agenthub_ai.runtime.state import AgentState


def build_fast_graph(ctx: RuntimeContext) -> Any:
    """prepare → fast_llm → finalize；每轮编译，节点通过闭包读取运行期上下文。"""

    builder = StateGraph(AgentState)
    builder.add_node("prepare", partial(prepare_node, ctx=ctx))
    builder.add_node("fast_llm", partial(fast_llm_node, ctx=ctx))
    builder.add_node("finalize", partial(finalize_node, ctx=ctx))
    builder.add_edge(START, "prepare")
    builder.add_edge("prepare", "fast_llm")
    builder.add_edge("fast_llm", "finalize")
    builder.add_edge("finalize", END)
    return builder.compile()


def build_deep_graph(ctx: RuntimeContext) -> Any:
    """prepare → retrieve → deep_agent ⇄ tools → finalize；无工具调用时直达 finalize。"""

    builder = StateGraph(AgentState)
    builder.add_node("prepare", partial(prepare_node, ctx=ctx))
    builder.add_node("retrieve", partial(retrieve_node, ctx=ctx))
    builder.add_node("deep_agent", partial(deep_agent_node, ctx=ctx))
    builder.add_node("tools", partial(tools_node, ctx=ctx))
    builder.add_node("finalize", partial(finalize_node, ctx=ctx))
    builder.add_edge(START, "prepare")
    builder.add_edge("prepare", "retrieve")
    builder.add_edge("retrieve", "deep_agent")
    builder.add_conditional_edges(
        "deep_agent",
        _after_agent,
        {"tools": "tools", "finalize": "finalize"},
    )
    builder.add_edge("tools", "deep_agent")
    builder.add_edge("finalize", END)
    return builder.compile()


def _after_agent(state: AgentState) -> str:
    """有工具调用则进入 tools，否则收尾。"""

    return "tools" if state.get("pending_tool_calls") else "finalize"


def build_team_graph(ctx: RuntimeContext) -> Any:
    """prepare → planner → executors → aggregator → finalize（docs/04 §3.11）。

    仅在 multi_agent.enabled 时编译；执行者被规划者拆成并行子任务，
    聚合者是唯一流式节点，token 与引用事件契约与深路径一致。
    """

    builder = StateGraph(AgentState)
    builder.add_node("prepare", partial(prepare_node, ctx=ctx))
    builder.add_node("planner", partial(planner_node, ctx=ctx))
    builder.add_node("executors", partial(executors_node, ctx=ctx))
    builder.add_node("aggregator", partial(aggregator_node, ctx=ctx))
    builder.add_node("finalize", partial(finalize_node, ctx=ctx))
    builder.add_edge(START, "prepare")
    builder.add_edge("prepare", "planner")
    builder.add_edge("planner", "executors")
    builder.add_edge("executors", "aggregator")
    builder.add_edge("aggregator", "finalize")
    builder.add_edge("finalize", END)
    return builder.compile()


async def run_fast_graph(state: AgentState, ctx: RuntimeContext) -> AgentState:
    result = await build_fast_graph(ctx).ainvoke(state)
    return result  # type: ignore[return-value]


async def run_deep_graph(state: AgentState, ctx: RuntimeContext) -> AgentState:
    result = await build_deep_graph(ctx).ainvoke(state)
    return result  # type: ignore[return-value]


async def run_team_graph(state: AgentState, ctx: RuntimeContext) -> AgentState:
    result = await build_team_graph(ctx).ainvoke(state)
    return result  # type: ignore[return-value]
