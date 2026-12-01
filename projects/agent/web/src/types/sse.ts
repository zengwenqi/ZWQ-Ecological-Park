import type { ChatMode } from './domain'

/** SSE 原始帧（data 仍为字符串，由消费方按 event 解析） */
export interface SseMessage {
  id?: string
  event: string
  data: string
  retry?: number
}

export type SseRoute = 'fast' | 'deep' | 'workflow'

export type SseRouteReason =
  | 'manual'
  | 'selected_kb'
  | 'classifier'
  | 'rule_fallback'
  | 'workspace_bound'
  | 'degraded'

export interface SseStartData {
  requestId: string
  messageId: string | null
  conversationId: string | null
  runId: string | null
  route: SseRoute
  mode: ChatMode | 'workflow'
  model: string
  startedAt: number
}

export interface SseRouteData {
  route: Exclude<SseRoute, 'workflow'>
  reason: SseRouteReason
  confidence: number
}

export interface SseTokenData {
  delta: string
  /** true 表示思考过程片段，仅用于过程展示，不拼入回答正文 */
  reasoning?: boolean
}

export interface SseToolCallData {
  callId: string
  tool: string
  server: string
  arguments: Record<string, unknown>
  startedAt: number
}

export type SseToolStatus = 'success' | 'failed' | 'timeout' | 'cancelled'

export interface SseToolResultData {
  callId: string
  tool: string
  status: SseToolStatus
  durationMs: number
  summary: string
  truncated: boolean
  errorCode?: string | null
}

export interface SseCitationData {
  index: number
  docId: string
  chunkId: string
  parentId: string
  title: string
  page: number | null
  score: number
  snippet: string
  headingPath?: string | null
}

export interface SseMemoryItem {
  id: string
  type: string
  key: string
  value: string
}

export interface SseMemoryData {
  items: SseMemoryItem[]
}

/** 智能体写/删执行完成后的净变更摘要，前端据此刷新右侧看板 */
export interface SseWorkspaceChangeData {
  changeId: string
  conversationId: string
  op: 'create' | 'modify' | 'delete' | string
  path: string
  status: 'pending' | 'approved' | 'reverted' | string
  additions: number
  deletions: number
  revertible: boolean
}

export interface SseUsageData {
  inputTokens: number
  outputTokens: number
  cost: number
}

export type SseWorkflowNodeStatus =
  | 'running'
  | 'success'
  | 'failed'
  | 'skipped'
  | 'cancelled'

export interface SseWorkflowNodeData {
  runId: string
  nodeId: string
  name: string
  status: SseWorkflowNodeStatus
  attempt: number
  durationMs: number
  errorCode?: string | null
}

export interface SseErrorData {
  code: number
  message: string
  retryable: boolean
}

export type SseFinishReason =
  | 'stop'
  | 'tool_limit'
  | 'step_limit'
  | 'timeout'
  | 'cancelled'
  | 'error'

export interface SseDoneData {
  finishReason: SseFinishReason
  durationMs: number
  messageId: string | null
  inputTokens: number
  outputTokens: number
}

export interface SseEventMap {
  start: SseStartData
  route: SseRouteData
  token: SseTokenData
  tool_call: SseToolCallData
  tool_result: SseToolResultData
  workspace_change: SseWorkspaceChangeData
  citation: SseCitationData
  memory: SseMemoryData
  usage: SseUsageData
  workflow_node: SseWorkflowNodeData
  error: SseErrorData
  done: SseDoneData
}

export type SseEventName = keyof SseEventMap

export type SseTypedEvent = {
  [K in SseEventName]: {
    id?: string
    event: K
    data: SseEventMap[K]
  }
}[SseEventName]

export interface SseUnknownEvent {
  id?: string
  event: string
  data: unknown
}

export type SseEvent = SseTypedEvent | SseUnknownEvent
