export type McpTransport = 'stdio' | 'http'

export type McpHealth = 'healthy' | 'unhealthy' | 'unknown'

/** 工具权限申请状态 */
export type ToolRequestStatus = 'pending' | 'approved' | 'rejected'

/** 模板审核状态 */
export type TemplateReviewStatus = 'pending' | 'approved' | 'rejected'

export interface ToolSchema {
  type?: string
  properties?: Record<string, unknown>
  required?: string[]
  [key: string]: unknown
}

/** 工具视图，对应契约 ToolVO */
export interface ToolInfo {
  name: string
  serverId: string
  serverName: string
  description: string
  parameters?: ToolSchema | null
  authorized: boolean
  healthStatus: McpHealth
}

export interface McpServer {
  id: string
  name: string
  slug: string
  transport: McpTransport
  command?: string | null
  args?: string[] | null
  env?: Record<string, string> | null
  url?: string | null
  headers?: Record<string, string> | null
  enabled: boolean
  healthStatus: McpHealth
  lastCheckAt?: number | null
  timeoutMs: number
  tools: ToolInfo[]
}

export interface McpServerPayload {
  name: string
  slug: string
  transport: McpTransport
  command?: string | null
  args?: string[]
  env?: Record<string, string>
  url?: string | null
  headers?: Record<string, string>
  timeoutMs?: number
  enabled?: boolean
}

export type McpServerUpdatePayload = Partial<McpServerPayload>

export interface ServerTestResult {
  reachable: boolean
  latencyMs: number
  tools: ToolInfo[]
  errorCode?: string | null
  errorMessage?: string | null
}

export interface ServerSyncResult {
  tools: ToolInfo[]
  syncedAt: number
}

export interface ToolTestResult {
  tool: string
  status: string
  durationMs: number
  truncated: boolean
  result: unknown
}

export interface ToolPermissionItem {
  serverId: string
  serverName: string
  toolName: string
  allowed: boolean
}

export interface ToolPermissionPayload {
  subjectType: 'role' | 'user'
  subjectId: string
  items: Array<{ serverId: string; toolName: string; allowed: boolean }>
}

/** 工具权限申请，对应契约 ToolPermissionRequestVO */
export interface ToolPermissionRequest {
  id: string
  userId: string
  username: string
  nickname: string
  serverId: string
  serverName: string
  toolName: string
  reason: string
  status: ToolRequestStatus
  decidedBy?: string | null
  decidedAt?: number | null
  rejectReason?: string | null
  createdAt: number
}

export interface ToolCallLog {
  id: string
  traceId: string
  userId: string
  userName: string
  toolName: string
  status: string
  durationMs: number
  argsDigest: string
  resultDigest: string
  createdAt: number
}

/** 模板安装参数定义，target 决定落 env 还是 header */
export interface TemplateParam {
  key: string
  label?: string | null
  required: boolean
  secret: boolean
  target: 'env' | 'header'
  defaultValue?: string | null
}

/** T-14/T-15：市场模板 */
export interface McpTemplate {
  id: string
  name: string
  slug: string
  summary: string
  description: string
  category: string
  transport: McpTransport
  version: string
  installCount: number
  ratingAvg: number
  ratingCount: number
  myScore?: number | null
  installed: boolean
  installedServerId?: string | null
  installedVersion?: string | null
  upgradeAvailable: boolean
  enabled: boolean
  reviewStatus: TemplateReviewStatus
  reviewComment?: string | null
  reviewedAt?: number | null
  createdBy?: string | null
  createdAt: number
  updatedAt: number
}

export interface McpTemplateVersion {
  version: string
  transport: McpTransport
  command?: string | null
  args?: string[] | null
  url?: string | null
  params: TemplateParam[]
  timeoutMs: number
  changelog: string
  createdAt: number
}

export interface McpTemplateDetail extends McpTemplate {
  command?: string | null
  args?: string[] | null
  url?: string | null
  params: TemplateParam[]
  timeoutMs: number
  versions: McpTemplateVersion[]
}

export interface McpInstallPayload {
  name?: string
  slug?: string
  env?: Record<string, string>
  headers?: Record<string, string>
  enabled?: boolean
}

export interface McpInstallResult {
  serverId: string
  name: string
  slug: string
  version: string
  toolCount: number
  healthStatus: McpHealth
}

export interface McpUpgradeResult {
  serverId: string
  fromVersion?: string | null
  toVersion: string
  toolCount: number
  synced: boolean
  healthStatus: McpHealth
}

export interface McpRatingResult {
  templateId: string
  ratingAvg: number
  ratingCount: number
  myScore: number
}

export interface McpRankingItem {
  templateId: string
  name: string
  slug: string
  category: string
  callCount: number
  installCount: number
  ratingAvg: number
  ratingCount: number
}

/** 管理端操作留痕的 tab 分类，与后端 AuditLogService.CATEGORY_PREFIXES 对应 */
export type AuditLogCategory =
  | 'all'
  | 'approval'
  | 'tool'
  | 'knowledge'
  | 'account'
  | 'workflow'
  | 'other'

export interface AuditLog {
  id: string
  traceId: string
  userId?: string | null
  userName: string
  action: string
  resourceType: string
  resourceId: string
  detail?: Record<string, unknown> | null
  ip: string
  result: string
  createdAt: number
}
