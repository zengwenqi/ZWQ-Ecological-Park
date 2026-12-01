import { del, get, patch, post } from '@/api/http'
import { API_BASE_URL } from '@/api/http'
import { ApiError } from '@/api/errors'
import { getAccessToken } from '@/api/token'
import type { ChatMessage, ChatMode, Conversation, ConversationSort, CursorPage } from '@/types/domain'

export interface ConversationQuery {
  keyword?: string
  pinned?: boolean
  sort?: ConversationSort
  /** P-3：按标签精确过滤，最多 12 个字符 */
  tag?: string
  /** K-4：true 只返回归档会话，false/省略返回未归档会话 */
  archived?: boolean
  cursor?: string
  limit?: number
}

export interface CreateConversationPayload {
  title?: string
  defaultMode?: ChatMode
  kbIds?: string[]
  /** 绑定的工作空间目录 id，空表示不绑定 */
  workspaceNodeId?: string
}

export interface UpdateConversationPayload {
  title?: string
  pinned?: boolean
  /** K-4：最多 5 个，单个不超过 12 个字符 */
  tags?: string[]
  archived?: boolean
  /** T-03：会话默认路由模式 auto / fast / deep */
  defaultMode?: ChatMode
  /** 首选模型 id；传空字符串表示清除，交由 auto 路由 */
  defaultModelId?: string
  /** 绑定的工作空间目录 id；传空字符串表示解绑 */
  workspaceNodeId?: string
}

/** K-4：会话批量动作 */
export type BatchConversationAction = 'archive' | 'unarchive' | 'delete' | 'tag'

export interface BatchConversationPayload {
  action: BatchConversationAction
  ids: string[]
  /** action=tag 时必填，最多 5 个 */
  tags?: string[]
}

export interface MessageQuery {
  cursor?: string
  limit?: number
}

/** GET /conversations：标题前缀搜索 + 键集游标；sort=recent 按最近活跃、messages 按消息量、created 按创建时间 */
export function listConversations(query: ConversationQuery = {}): Promise<CursorPage<Conversation>> {
  return get<CursorPage<Conversation>>('/conversations', { ...query })
}

export function createConversation(
  payload: CreateConversationPayload = {},
): Promise<Conversation> {
  return post<Conversation>('/conversations', payload)
}

export function getConversation(id: string): Promise<Conversation> {
  return get<Conversation>(`/conversations/${id}`)
}

export function updateConversation(
  id: string,
  payload: UpdateConversationPayload,
): Promise<Conversation> {
  return patch<Conversation>(`/conversations/${id}`, payload)
}

export function deleteConversation(id: string): Promise<void> {
  return del<void>(`/conversations/${id}`)
}

/** K-4：批量归档/取消归档/删除/打标签，返回实际影响条数 */
export function batchConversations(payload: BatchConversationPayload): Promise<number> {
  return post<number>('/conversations/batch', payload)
}

/** GET /conversations/{id}/messages：首屏最近 20 条，cursor 向更早翻页 */
export function listMessages(id: string, query: MessageQuery = {}): Promise<CursorPage<ChatMessage>> {
  return get<CursorPage<ChatMessage>>(`/conversations/${id}/messages`, { ...query })
}

export interface MessageSearchHit {
  messageId: string
  role: 'user' | 'assistant'
  snippet: string
  createdAt: number | null
}

/** J-4：会话内消息搜索，返回命中消息 ID 与上下文片段 */
export function searchMessages(
  id: string,
  keyword: string,
  limit = 20,
): Promise<MessageSearchHit[]> {
  return get<MessageSearchHit[]>(`/conversations/${id}/messages/search`, { q: keyword, limit })
}

/**
 * C-14：导出会话。下载需要携带 Access Token，使用 fetch 取 blob 后由临时链接触发保存。
 */
export async function downloadConversation(id: string, format: 'md' | 'json' = 'md'): Promise<void> {
  const response = await fetch(
    `${API_BASE_URL}/conversations/${encodeURIComponent(id)}/export?format=${format}`,
    { headers: { Authorization: `Bearer ${getAccessToken() ?? ''}` } },
  )
  if (!response.ok) {
    throw new ApiError('导出失败，请稍后重试', { status: response.status })
  }
  const blob = await response.blob()
  const url = URL.createObjectURL(blob)
  const anchor = window.document.createElement('a')
  anchor.href = url
  anchor.download = `conversation-${id}.${format === 'json' ? 'json' : 'md'}`
  window.document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  URL.revokeObjectURL(url)
}
