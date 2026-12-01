"""工作流 DAG：解析、校验、拓扑排序与模板渲染（docs/04 §11.1~§11.3）。

校验规则与 Java 侧 DagValidator 保持一致；工具授权与 Prompt 启用状态由 Java
在调用前校验，Python 只做结构校验，避免重复依赖 Java 侧权限数据。
"""

from __future__ import annotations

import json
import re
from dataclasses import dataclass, field
from typing import Any

from agenthub_ai.infra.errors import ApiError

NODE_LLM = "llm"
NODE_TOOL = "tool"
NODE_RETRIEVER = "retriever"
NODE_CONDITION = "condition"
SUPPORTED_TYPES = (NODE_LLM, NODE_TOOL, NODE_RETRIEVER, NODE_CONDITION)

CONDITION_OPS = ("eq", "ne", "gt", "gte", "lt", "lte", "contains", "regex", "empty")

VARIABLE_RE = re.compile(r"\{\{\s*([^{}]+?)\s*\}\}")

DIGEST_MAX = 2048
# 与 workflow_node_run.input_digest VARCHAR(2048) 对齐，预留截断标记空间
DIGEST_HALF = 1000
PAYLOAD_MAX = 16384
TRUNCATED_MARK = "…[截断"


@dataclass(slots=True, frozen=True)
class DagNode:
    id: str
    type: str
    name: str
    config: dict[str, Any] = field(default_factory=dict)


@dataclass(slots=True, frozen=True)
class DagEdge:
    id: str
    source: str
    target: str
    when: str | None = None


@dataclass(slots=True)
class DagDefinition:
    version: int
    variables: dict[str, Any]
    nodes: list[DagNode]
    edges: list[DagEdge]

    @property
    def node_map(self) -> dict[str, DagNode]:
        return {node.id: node for node in self.nodes}


@dataclass(slots=True)
class RenderContext:
    """渲染上下文：全局变量、节点输出与当前节点名。"""

    variables: dict[str, Any]
    outputs: dict[str, Any]
    node_name: str = ""


def parse_dag(raw: Any) -> DagDefinition:
    """把 `workflow.dag_json` 解析为 DAG；结构非法抛 70002。"""

    data = raw
    if isinstance(raw, (bytes, bytearray)):
        raw = raw.decode("utf-8", errors="replace")
    if isinstance(raw, str):
        try:
            data = json.loads(raw)
        except json.JSONDecodeError as exc:
            raise ApiError(70002, "DAG 定义不是合法 JSON") from exc
    if not isinstance(data, dict):
        raise ApiError(70002, "DAG 定义格式非法")

    nodes_raw = data.get("nodes")
    if not isinstance(nodes_raw, list) or not nodes_raw:
        raise ApiError(70002, "DAG 缺少节点定义")
    edges_raw = data.get("edges") or []
    if not isinstance(edges_raw, list):
        raise ApiError(70002, "DAG 边定义格式非法")

    nodes: list[DagNode] = []
    for item in nodes_raw:
        if not isinstance(item, dict):
            raise ApiError(70002, "节点定义格式非法")
        config = item.get("config")
        nodes.append(
            DagNode(
                id=str(item.get("id") or ""),
                type=str(item.get("type") or ""),
                name=str(item.get("name") or ""),
                config=dict(config) if isinstance(config, dict) else {},
            )
        )

    edges: list[DagEdge] = []
    for index, item in enumerate(edges_raw, start=1):
        if not isinstance(item, dict):
            raise ApiError(70002, "连线定义格式非法")
        when = item.get("when")
        edges.append(
            DagEdge(
                id=str(item.get("id") or f"e{index}"),
                source=str(item.get("source") or ""),
                target=str(item.get("target") or ""),
                when=str(when).strip().lower() if when is not None and str(when).strip() else None,
            )
        )

    version = data.get("version")
    variables = data.get("variables")
    return DagDefinition(
        version=int(version) if isinstance(version, (int, float, str)) and str(version).isdigit() else 0,
        variables=dict(variables) if isinstance(variables, dict) else {},
        nodes=nodes,
        edges=edges,
    )


def validate(dag: DagDefinition, *, max_nodes: int = 20) -> None:
    """V1~V8、V11 结构校验；失败抛 70002 / 70005 / 70007。"""

    if len(dag.nodes) > max_nodes:
        raise ApiError(70005, f"节点数量超过上限（{max_nodes} 个）")

    node_ids: dict[str, DagNode] = {}
    for node in dag.nodes:
        if not node.id:
            raise ApiError(70002, "节点标识不能为空")
        if node.id in node_ids:
            raise ApiError(70002, f"节点标识重复：{node.id}")
        if node.type not in SUPPORTED_TYPES:
            raise ApiError(70007, f"节点类型不支持：{node.type or '空'}")
        node_ids[node.id] = node

    for edge in dag.edges:
        if edge.source not in node_ids or edge.target not in node_ids:
            raise ApiError(70002, f"连线指向不存在的节点：{edge.source} → {edge.target}")

    _check_edge_types(dag, node_ids)
    _check_cycle(dag)
    _check_entry(dag)
    _check_condition_branches(dag, node_ids)
    _check_required_config(node_ids)
    _check_variables(dag, set(node_ids))


def _check_edge_types(dag: DagDefinition, nodes: dict[str, DagNode]) -> None:
    branches: dict[str, set[str]] = {}
    for edge in dag.edges:
        source = nodes[edge.source]
        if source.type != NODE_CONDITION:
            if edge.when is not None:
                raise ApiError(70002, f"非条件节点不支持分支标记：{edge.id}")
            continue
        if edge.when not in ("true", "false"):
            raise ApiError(70002, f"条件节点出边必须指定 true 或 false 分支：{edge.id}")
        used = branches.setdefault(edge.source, set())
        if edge.when in used:
            raise ApiError(70002, f"条件分支重复：{edge.when}")
        used.add(edge.when)


def _check_cycle(dag: DagDefinition) -> None:
    degree, outgoing = _degrees(dag)
    queue = [node_id for node_id, value in degree.items() if value == 0]
    visited = 0
    index = 0
    while index < len(queue):
        current = queue[index]
        index += 1
        visited += 1
        for nxt in outgoing.get(current, []):
            degree[nxt] -= 1
            if degree[nxt] == 0:
                queue.append(nxt)
    if visited < len(degree):
        raise ApiError(70002, "工作流存在环")


def _degrees(dag: DagDefinition) -> tuple[dict[str, int], dict[str, list[str]]]:
    degree = {node.id: 0 for node in dag.nodes}
    outgoing: dict[str, list[str]] = {}
    for edge in dag.edges:
        if edge.source in degree and edge.target in degree:
            degree[edge.target] += 1
            outgoing.setdefault(edge.source, []).append(edge.target)
    return degree, outgoing


def _check_entry(dag: DagDefinition) -> None:
    with_incoming = {edge.target for edge in dag.edges}
    entries = [node.id for node in dag.nodes if node.id not in with_incoming]
    if len(entries) != 1:
        raise ApiError(70002, f"必须且只能有一个开始节点，当前为 {len(entries)} 个")


def _check_condition_branches(dag: DagDefinition, nodes: dict[str, DagNode]) -> None:
    for node in nodes.values():
        if node.type != NODE_CONDITION:
            continue
        branches = {edge.when for edge in dag.edges if edge.source == node.id and edge.when}
        if not {"true", "false"} <= branches:
            raise ApiError(70002, f"条件分支不完整：{node.name or node.id} 需要 true 与 false 两条出边")


def _check_required_config(nodes: dict[str, DagNode]) -> None:
    for node in nodes.values():
        config = node.config
        if node.type == NODE_TOOL:
            if not _has_text(config.get("server")) or not _has_text(config.get("tool")):
                raise ApiError(70002, f"节点配置不完整：{node.id} 缺少 server 或 tool")
        elif node.type == NODE_RETRIEVER:
            kb_ids = config.get("kbIds")
            if not isinstance(kb_ids, list) or not kb_ids:
                raise ApiError(70002, f"节点配置不完整：{node.id} 缺少 kbIds")
            top_k = config.get("topK")
            if top_k is not None and (not isinstance(top_k, int) or not 1 <= top_k <= 20):
                raise ApiError(70002, f"节点配置不完整：{node.id} 的 topK 需为 1-20")
        elif node.type == NODE_CONDITION:
            if not _has_text(config.get("left")):
                raise ApiError(70002, f"节点配置不完整：{node.id} 缺少 left")
            if str(config.get("op")) not in CONDITION_OPS:
                raise ApiError(70002, f"节点配置不完整：{node.id} 的条件运算符不支持")
            if config.get("right") is None:
                raise ApiError(70002, f"节点配置不完整：{node.id} 缺少 right")


def _check_variables(dag: DagDefinition, node_ids: set[str]) -> None:
    seen: set[str] = set()
    for node in dag.nodes:
        _check_value(node.id, node.config, dag.variables, node_ids, seen)


def _check_value(
    node_id: str,
    value: Any,
    variables: dict[str, Any],
    node_ids: set[str],
    seen: set[str],
) -> None:
    if isinstance(value, dict):
        for item in value.values():
            _check_value(node_id, item, variables, node_ids, seen)
        return
    if isinstance(value, list):
        for item in value:
            _check_value(node_id, item, variables, node_ids, seen)
        return
    if not isinstance(value, str):
        return
    for match in VARIABLE_RE.finditer(value):
        expression = match.group(1).strip()
        if not expression:
            continue
        if "." in expression:
            prefix, rest = expression.split(".", 1)
            resolvable = (
                prefix == "inputs"
                or (prefix == "vars" and rest in variables)
                or prefix in node_ids
            )
        else:
            resolvable = expression in variables or expression in node_ids
        if not resolvable and expression not in seen:
            seen.add(expression)
            raise ApiError(70002, f"存在未定义的变量：{expression}")


def topo_order(dag: DagDefinition) -> list[str]:
    """Kahn 拓扑排序，保持节点声明顺序稳定。"""

    degree, outgoing = _degrees(dag)
    queue = [node.id for node in dag.nodes if degree.get(node.id, 0) == 0]
    order: list[str] = []
    index = 0
    while index < len(queue):
        current = queue[index]
        index += 1
        order.append(current)
        for nxt in outgoing.get(current, []):
            degree[nxt] -= 1
            if degree[nxt] == 0:
                queue.append(nxt)
    return order


def incoming_edges(dag: DagDefinition) -> dict[str, list[DagEdge]]:
    incoming: dict[str, list[DagEdge]] = {}
    for edge in dag.edges:
        incoming.setdefault(edge.target, []).append(edge)
    return incoming


def is_active(
    node_key: str,
    incoming: dict[str, list[DagEdge]],
    statuses: dict[str, str],
    outputs: dict[str, Any],
) -> bool:
    """入边全部未达成时跳过；任一成功入边且分支匹配即激活（docs/04 §11.4）。"""

    edges = incoming.get(node_key, [])
    if not edges:
        return True
    for edge in edges:
        if statuses.get(edge.source) != "success":
            continue
        if edge.when is None:
            return True
        output = outputs.get(edge.source)
        if isinstance(output, bool):
            if edge.when == str(output).lower():
                return True
        elif edge.when == str(output).lower():
            return True
    return False


def render(template: str, ctx: RenderContext) -> str:
    if not template:
        return ""

    def replace(match: re.Match[str]) -> str:
        return stringify(resolve(match.group(1).strip(), ctx))

    return VARIABLE_RE.sub(replace, template)


def resolve(expression: str, ctx: RenderContext) -> Any:
    if not expression:
        return ""
    if expression.startswith("vars."):
        return ctx.variables.get(expression[5:])
    if expression.startswith("inputs."):
        return ctx.variables.get(expression[7:])
    if expression == "context":
        return _write_json(ctx.outputs)
    if expression == "nodeName":
        return ctx.node_name
    if expression == "input":
        return ctx.variables.get("input")
    if expression in ctx.variables:
        return ctx.variables.get(expression)
    if "." in expression:
        node_id, _, key = expression.partition(".")
        output = ctx.outputs.get(node_id)
        if isinstance(output, dict):
            return output.get(key)
        return output if key in ("output", "text") else None
    return ctx.outputs.get(expression)


def stringify(value: Any) -> str:
    if value is None:
        return ""
    if isinstance(value, str):
        return value
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, (int, float)):
        return str(value)
    return _write_json(value)


def compare(left: str, op: str, right: Any) -> bool:
    """条件节点比较；正则或数字非法时按节点失败处理。"""

    right_text = "" if right is None else str(right)
    if op == "empty":
        return not left.strip()
    if op == "contains":
        return right_text in left
    if op == "regex":
        try:
            return re.search(right_text, left) is not None
        except re.error as exc:
            raise ApiError(70001, f"条件正则非法：{right_text}") from exc
    if op in ("gt", "gte", "lt", "lte"):
        left_value = _parse_number(left, "left")
        right_value = _parse_number(right_text, "right")
        if op == "gt":
            return left_value > right_value
        if op == "gte":
            return left_value >= right_value
        if op == "lt":
            return left_value < right_value
        return left_value <= right_value
    if op == "ne":
        return not _equals(left, right)
    return _equals(left, right)


def _equals(left: str, right: Any) -> bool:
    if isinstance(right, (int, float)) and not isinstance(right, bool):
        try:
            return float(left.strip()) == float(right)
        except ValueError:
            return False
    return left == ("" if right is None else str(right))


def _parse_number(value: str, field_name: str) -> float:
    try:
        return float((value or "").strip())
    except ValueError as exc:
        raise ApiError(70001, f"条件比较的 {field_name} 不是数字") from exc


def render_input(node: DagNode, variables: dict[str, Any], outputs: dict[str, Any]) -> str:
    """节点入参快照，与 Java 侧同结构，便于运行详情排查。"""

    return _write_json(
        {
            "nodeId": node.id,
            "type": node.type,
            "config": node.config,
            "variables": variables,
            "upstream": outputs,
        }
    )


def digest(value: Any) -> str:
    """输入/输出摘要：超过 2KB 保留头尾各约 1KB，含截断标记不超 2048 字符。"""

    text = value if isinstance(value, str) else _write_json(value)
    if len(text) <= DIGEST_MAX:
        return text
    truncated = len(text) - DIGEST_MAX
    return text[:DIGEST_HALF] + TRUNCATED_MARK + str(truncated) + "字符]…" + text[-DIGEST_HALF:]


def payload(value: Any) -> str:
    """节点入参/出参快照，超长只截断尾部。"""

    text = value if isinstance(value, str) else _write_json(value)
    if len(text) <= PAYLOAD_MAX:
        return text
    return text[:PAYLOAD_MAX] + TRUNCATED_MARK + str(len(text) - PAYLOAD_MAX) + "字符]"


def _write_json(value: Any) -> str:
    try:
        return json.dumps(value, ensure_ascii=False, separators=(",", ":"), default=str)
    except (TypeError, ValueError):
        return str(value)


def _has_text(value: Any) -> bool:
    return value is not None and bool(str(value).strip())
