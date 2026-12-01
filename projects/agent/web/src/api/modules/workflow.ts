import { del, get, post, put } from '@/api/http'
import { streamPost } from '@/api/sse'
import type { PageResult } from '@/types/api'
import type { SseMessage } from '@/types/sse'
import type {
  DagDefinition,
  ValidationResult,
  Workflow,
  WorkflowNodeRun,
  WorkflowPayload,
  WorkflowRun,
} from '@/types/workflow'

export interface WorkflowPageQuery {
  page?: number
  size?: number
  /** 名称模糊搜索，后端 like 匹配 */
  name?: string
}

export interface RunWorkflowPayload {
  inputs?: Record<string, unknown>
  version?: number
}

/** W-01 */
export function listWorkflows(query: WorkflowPageQuery = {}): Promise<PageResult<Workflow>> {
  return get<PageResult<Workflow>>('/workflows', { ...query })
}

/** 对话页可执行的工作流：仅当前用户已发布，草稿不在其中 */
export function listPublishedWorkflows(): Promise<Workflow[]> {
  return get<Workflow[]>('/workflows/published')
}

/** W-02：名称 ≤ 100，描述 ≤ 500 */
export function createWorkflow(payload: WorkflowPayload): Promise<Workflow> {
  return post<Workflow>('/workflows', payload)
}

/** W-03 */
export function getWorkflow(id: string): Promise<Workflow> {
  return get<Workflow>(`/workflows/${id}`)
}

/** W-04：version 为乐观锁，需回传详情中的版本号 */
export function saveWorkflow(id: string, version: number, dag: DagDefinition): Promise<Workflow> {
  return put<Workflow>(`/workflows/${id}`, { version, dag })
}

/** W-05：仅所有者 */
export function deleteWorkflow(id: string): Promise<void> {
  return del<void>(`/workflows/${id}`)
}

/** W-06 */
export function copyWorkflow(id: string): Promise<Workflow> {
  return post<Workflow>(`/workflows/${id}/copy`)
}

/** W-07：不传 dag 时校验已保存内容 */
export function validateWorkflow(id: string, dag?: DagDefinition): Promise<ValidationResult> {
  return post<ValidationResult>(`/workflows/${id}/validate`, dag ? { dag } : {})
}

/** 发布：后端会再次校验已保存的 DAG，失败返回业务错误 */
export function publishWorkflow(id: string): Promise<Workflow> {
  return post<Workflow>(`/workflows/${id}/publish`)
}

/** 下线：回到草稿态 */
export function unpublishWorkflow(id: string): Promise<Workflow> {
  return post<Workflow>(`/workflows/${id}/unpublish`)
}

/** W-09 */
export function listWorkflowRuns(
  id: string,
  query: WorkflowPageQuery = {},
): Promise<PageResult<WorkflowRun>> {
  return get<PageResult<WorkflowRun>>(`/workflows/${id}/runs`, { ...query })
}

/** W-10 */
export function getWorkflowRun(runId: string): Promise<WorkflowRun> {
  return get<WorkflowRun>(`/workflow-runs/${runId}`)
}

/** W-11 */
export function listNodeRuns(runId: string): Promise<WorkflowNodeRun[]> {
  return get<WorkflowNodeRun[]>(`/workflow-runs/${runId}/nodes`)
}

/** W-08：SSE 事件 start → workflow_node × N → token → usage → done */
export function runWorkflowStream(
  id: string,
  payload: RunWorkflowPayload,
  onEvent: (message: SseMessage) => void,
  signal?: AbortSignal,
): Promise<void> {
  return streamPost({
    url: `/workflows/${id}/run/stream`,
    body: payload,
    signal,
    onEvent,
  })
}

/** W-12：fromNodeId 必须是失败节点或其下游 */
export function rerunWorkflowStream(
  runId: string,
  fromNodeId: string,
  onEvent: (message: SseMessage) => void,
  signal?: AbortSignal,
): Promise<void> {
  return streamPost({
    url: `/workflow-runs/${runId}/rerun`,
    body: { fromNodeId },
    signal,
    onEvent,
  })
}

export interface PromptOption {
  key: string
  name: string
  description: string
  activeVersion: number | null
}

/** 工作流 LLM 节点可选模板：仅含已启用版本 */
export function listAvailablePrompts(): Promise<{ items: PromptOption[] }> {
  return get<{ items: PromptOption[] }>('/prompts')
}
