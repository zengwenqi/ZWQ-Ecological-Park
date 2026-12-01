package com.agenthub.workflow.dag;

/**
 * DAG 连线；条件节点出边通过 {@code when=true/false} 区分分支。
 */
public record DagEdge(String id, String source, String target, String when) {
}
