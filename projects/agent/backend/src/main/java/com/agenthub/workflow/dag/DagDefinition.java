package com.agenthub.workflow.dag;

import java.util.List;
import java.util.Map;

/**
 * DAG 定义，结构见 04 §11.1。
 *
 * <p>记录在 {@code workflow.dag_json}，是节点与连线的唯一事实来源；
 * 反序列化时对缺失字段做兜底，避免前端传入不完整结构导致空指针。</p>
 */
public record DagDefinition(
        Integer version,
        Map<String, Object> variables,
        List<DagNode> nodes,
        List<DagEdge> edges) {

    public DagDefinition {
        version = version == null ? 1 : version;
        variables = variables == null ? Map.of() : variables;
        nodes = nodes == null ? List.of() : nodes;
        edges = edges == null ? List.of() : edges;
    }

    public static DagDefinition empty() {
        return new DagDefinition(1, Map.of(), List.of(), List.of());
    }
}
