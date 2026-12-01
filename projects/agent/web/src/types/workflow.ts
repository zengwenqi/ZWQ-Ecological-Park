export type WorkflowStatus = 'draft' | 'published'

export type WorkflowNodeType = 'llm' | 'tool' | 'retriever' | 'condition'

export type WorkflowRunStatus = 'pending' | 'running' | 'success' | 'failed' | 'cancelled'

export type WorkflowNodeRunStatus = 'running' | 'success' | 'failed' | 'skipped' | 'cancelled'

export interface DagPosition {
  x: number
  y: number
}

/** DAG 节点，config 按类型携带不同字段，见 04 §11.2 */
export interface DagNode {
  id: string
  type: WorkflowNodeType
  name: string
  config: Record<string, unknown>
  position: DagPosition
}

/** 条件节点的出边用 when=true/false 标记分支 */
export interface DagEdge {
  id: string
  source: string
  target: string
  when?: string | null
}

export interface DagDefinition {
  version: number
  variables: Record<string, unknown>
  nodes: DagNode[]
  edges: DagEdge[]
}

export interface Workflow {
  id: string
  name: string
  description: string
  dag?: DagDefinition | null
  version: number
  status: WorkflowStatus
  nodeCount: number
  /** 最近一次发布时间（毫秒），草稿态为 null */
  publishedAt?: number | null
  createdAt: number
  updatedAt: number
}

export interface WorkflowPayload {
  name: string
  description?: string
  dag?: DagDefinition | null
}

export interface WorkflowRun {
  id: string
  workflowId: string
  workflowVersion: number
  status: WorkflowRunStatus
  inputs?: Record<string, unknown> | null
  outputs?: Record<string, unknown> | null
  errorCode?: string | null
  errorMessage?: string | null
  durationMs: number
  startedAt?: number | null
  finishedAt?: number | null
  createdAt: number
}

export interface WorkflowNodeRun {
  nodeKey: string
  attempt: number
  status: WorkflowNodeRunStatus
  inputDigest: string
  outputDigest: string
  inputJson?: string | null
  outputJson?: string | null
  tokensIn: number
  tokensOut: number
  durationMs: number
  errorCode?: string | null
  errorMessage?: string | null
  startedAt?: number | null
  finishedAt?: number | null
}

export interface ValidationIssue {
  rule: string
  nodeId?: string | null
  message: string
}

export interface ValidationResult {
  valid: boolean
  errors: ValidationIssue[]
}
