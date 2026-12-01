package com.agenthub.workflow.dag;

import java.util.Map;

/**
 * DAG 节点，{@code config} 按节点类型解释，见 04 §11.2。
 */
public record DagNode(
        String id,
        String type,
        String name,
        Map<String, Object> config,
        Position position) {

    public static final String TYPE_LLM = "llm";
    public static final String TYPE_TOOL = "tool";
    public static final String TYPE_RETRIEVER = "retriever";
    public static final String TYPE_CONDITION = "condition";

    public DagNode {
        name = name == null ? "" : name;
        config = config == null ? Map.of() : config;
        position = position == null ? new Position(0, 0) : position;
    }

    public static boolean isSupportedType(String type) {
        return TYPE_LLM.equals(type) || TYPE_TOOL.equals(type)
                || TYPE_RETRIEVER.equals(type) || TYPE_CONDITION.equals(type);
    }

    public record Position(Integer x, Integer y) {

        public Position {
            x = x == null ? 0 : x;
            y = y == null ? 0 : y;
        }
    }
}
