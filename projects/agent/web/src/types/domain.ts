export type UserRole = 'user' | 'admin'

export type ChatMode = 'auto' | 'fast' | 'deep'

/** 会话列表排序：最近活跃 / 消息量 / 创建时间 */
export type ConversationSort = 'recent' | 'messages' | 'created'

export type MessageRole = 'user' | 'assistant'

export type MessageStatus = 'pending' | 'streaming' | 'completed' | 'interrupted' | 'failed'

export interface User {
  id: string
  username: string
  nickname: string
  email?: string | null
  avatarUrl?: string | null
  role: UserRole
  status: number
  dailyTokenQuota: number
  memoryEnabled: boolean
  defaultMode: ChatMode
}

export interface Conversation {
  id: string
  title: string
  pinned: boolean
  /** K-4：会话标签，最多 5 个 */
  tags: string[]
  /** K-4：归档会话默认不出现在主列表 */
  archived: boolean
  messageCount: number
  lastMessageAt?: number | null
  defaultMode: ChatMode
  /** 会话首选模型 id，为空表示交给 auto 路由 */
  defaultModelId?: string | null
  /** 会话绑定的工作空间目录，空表示不绑定 */
  workspaceNodeId?: string | null
  /** 绑定目录的完整路径，仅详情接口返回 */
  workspaceNodePath?: string | null
  kbIds: string[]
  summary?: string | null
  createdAt: number
  updatedAt: number
}

export interface Citation {
  index: number
  docId: string
  chunkId: string
  parentId: string
  title: string
  page?: number | null
  score: number
  snippet: string
  headingPath?: string | null
}

export interface MessageFeedback {
  rating: number
  reason?: string | null
}

export interface MessageVersionBrief {
  id: string
  versionNo: number
  active: boolean
  model: string
  route: string
  createdAt: number
  feedback?: MessageFeedback | null
}

export interface MessageUsage {
  inputTokens: number
  outputTokens: number
}

/** 对话附件：上传成功后返回 docId，发送消息时作为 attachments 传入 */
export interface AttachmentBrief {
  docId: string
  kbId: string
  name: string
  status: string
  expiresAt: number
}

/** 长期记忆摘要，对应 SSE memory 事件单条，契约 §11.9 */
export interface MemoryBrief {
  id: string
  type: string
  key: string
  value: string
}

export type ToolStatus = 'running' | 'success' | 'failed' | 'timeout' | 'cancelled'

export type WorkspaceChangeOp = 'create' | 'modify' | 'delete'

export type WorkspaceChangeStatus = 'pending' | 'approved' | 'reverted'

/** 智能体文件净变更，一行对应一个文件（同一会话同一路径只保留一条 pending） */
export interface WorkspaceChange {
  id: string
  conversationId: string
  path: string
  op: WorkspaceChangeOp
  status: WorkspaceChangeStatus
  additions: number
  deletions: number
  revertible: boolean
  createdAt: string
}

export interface DiffLine {
  type: 'eq' | 'add' | 'del'
  oldLine: number | null
  newLine: number | null
  text: string
}

export interface WorkspaceDiff {
  binary: boolean
  truncated: boolean
  lines: DiffLine[]
}

export interface WorkspaceChangeDetail {
  change: WorkspaceChange
  diff: WorkspaceDiff
}

/** 文本文件内容，供右侧看板预览与语法高亮 */
export interface WorkspaceFileText {
  id: string
  name: string
  path: string
  mimeType: string | null
  language: string
  binary: boolean
  truncated: boolean
  sizeBytes: number
  content: string | null
}

/** 工具调用时间线节点：tool_call 创建，tool_result 按 callId 回填 */
export interface ToolCall {
  callId: string
  tool: string
  server: string
  arguments: Record<string, unknown>
  startedAt: number
  status: ToolStatus
  durationMs?: number | null
  summary?: string | null
  truncated?: boolean
  errorCode?: string | null
}

/** 粘贴到发送区的本地截图，仅用于预览展示，不参与模型推理 */
export interface LocalImage {
  uid: string
  name: string
  dataUrl: string
  size: number
}

/** 对话内执行工作流的节点进度，仅本地内存态，不落库 */
export interface WorkflowNodeProgress {
  nodeId: string
  name: string
  status: 'running' | 'success' | 'failed' | 'skipped' | 'cancelled'
  durationMs: number
}

export interface ChatMessage {
  id: string
  conversationId: string
  role: MessageRole
  content: string
  status: MessageStatus
  route?: string | null
  model?: string | null
  replyTo?: string | null
  citations: Citation[]
  versions: MessageVersionBrief[]
  tools?: ToolCall[]
  /** 对话内执行的工作流名称与节点进度，仅本地内存态 */
  workflowName?: string
  workflowNodes?: WorkflowNodeProgress[]
  /** 本轮注入的长期记忆，仅在服务端发送 memory 事件时存在 */
  memories?: MemoryBrief[]
  /** 思考过程（推理模型输出），仅本地内存态，不落库，刷新后不再显示 */
  reasoning?: string
  /** 仅本地会话展示：服务端消息视图暂不返回附件，刷新后不再显示 */
  localAttachments?: AttachmentBrief[]
  /** 用户粘贴的本地截图，仅用于消息内的图片预览，不随请求发送 */
  localImages?: LocalImage[]
  usage?: MessageUsage | null
  latencyMs?: number | null
  firstTokenMs?: number | null
  finishReason?: string | null
  errorCode?: string | null
  feedback?: MessageFeedback | null
  createdAt: number
}

/** 键集游标分页响应，对应契约 §12.0 的 {items,nextCursor,hasMore} */
export interface CursorPage<T> {
  items: T[]
  nextCursor?: string | null
  hasMore: boolean
}

