-- T-13：节点级入参/出参快照，支撑运行记录按节点查看输入与输出
ALTER TABLE workflow_node_run
    ADD COLUMN input_json MEDIUMTEXT NULL COMMENT '节点入参快照（渲染后 JSON，超长截断）' AFTER input_digest,
    ADD COLUMN output_json MEDIUMTEXT NULL COMMENT '节点出参快照（JSON，超长截断）' AFTER output_digest;
