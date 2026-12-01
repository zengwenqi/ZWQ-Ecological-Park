import { del, get, patch, post, put } from '@/api/http'
import { API_BASE_URL } from '@/api/http'
import { ApiError } from '@/api/errors'
import { getAccessToken } from '@/api/token'
import type { PageResult } from '@/types/api'
import type {
  AuditLog,
  AuditLogCategory,
  McpInstallPayload,
  McpInstallResult,
  McpRankingItem,
  McpRatingResult,
  McpServer,
  McpServerPayload,
  McpServerUpdatePayload,
  McpTemplate,
  McpTemplateDetail,
  McpUpgradeResult,
  ServerSyncResult,
  ServerTestResult,
  ToolCallLog,
  ToolInfo,
  ToolPermissionItem,
  ToolPermissionPayload,
  ToolPermissionRequest,
  ToolTestResult,
} from '@/types/tool'

export interface CallLogQuery {
  userId?: string
  toolName?: string
  status?: string
  from?: number
  to?: number
  page?: number
  size?: number
}

export interface AuditLogQuery {
  userId?: string
  action?: string
  result?: string
  /** 操作留痕分类 tab，为空表示全部 */
  category?: AuditLogCategory
  from?: number
  to?: number
  page?: number
  size?: number
  /** 导出格式，仅下载接口使用 */
  format?: 'json' | 'csv'
}

/** T-01：管理员看到全部服务与敏感字段（已掩码），普通用户只看健康服务摘要 */
export function listMcpServers(): Promise<{ items: McpServer[] }> {
  return get<{ items: McpServer[] }>('/mcp/servers')
}

/** T-02 */
export function createMcpServer(payload: McpServerPayload): Promise<McpServer> {
  return post<McpServer>('/mcp/servers', payload)
}

/** T-03 */
export function updateMcpServer(id: string, payload: McpServerUpdatePayload): Promise<McpServer> {
  return patch<McpServer>(`/mcp/servers/${id}`, payload)
}

/** T-04 */
export function deleteMcpServer(id: string): Promise<void> {
  return del<void>(`/mcp/servers/${id}`)
}

/** T-05 */
export function testMcpServer(id: string): Promise<ServerTestResult> {
  return post<ServerTestResult>(`/mcp/servers/${id}/test`)
}

/** T-06 */
export function syncMcpServer(id: string): Promise<ServerSyncResult> {
  return post<ServerSyncResult>(`/mcp/servers/${id}/sync`)
}

/** T-08：仅返回当前用户已授权的工具 */
export function listTools(): Promise<{ items: ToolInfo[] }> {
  return get<{ items: ToolInfo[] }>('/tools')
}

/** T-09 */
export function testTool(name: string, args: Record<string, unknown>): Promise<ToolTestResult> {
  return post<ToolTestResult>(`/tools/${encodeURIComponent(name)}/test`, { arguments: args })
}

/** T-10 */
export function getToolPermissions(
  subjectType: 'role' | 'user',
  subjectId: string,
): Promise<{ items: ToolPermissionItem[] }> {
  return get<{ items: ToolPermissionItem[] }>('/tool-permissions', { subjectType, subjectId })
}

/** T-11 */
export function updateToolPermissions(
  payload: ToolPermissionPayload,
): Promise<{ updated: number }> {
  return put<{ updated: number }>('/tool-permissions', payload)
}

/** T-12 */
export function listToolCallLogs(query: CallLogQuery = {}): Promise<PageResult<ToolCallLog>> {
  return get<PageResult<ToolCallLog>>('/tool-call-logs', { ...query })
}

/** T-14：服务市场模板列表 */
export function listMcpTemplates(
  query: { keyword?: string; category?: string } = {},
): Promise<{ items: McpTemplate[] }> {
  return get<{ items: McpTemplate[] }>('/mcp/market/templates', { ...query })
}

/** T-15 */
export function getMcpTemplate(id: string): Promise<McpTemplateDetail> {
  return get<McpTemplateDetail>(`/mcp/market/templates/${id}`)
}

/** T-16 */
export function createMcpTemplate(payload: Record<string, unknown>): Promise<McpTemplateDetail> {
  return post<McpTemplateDetail>('/mcp/market/templates', payload)
}

/** T-17 */
export function updateMcpTemplate(
  id: string,
  payload: Record<string, unknown>,
): Promise<McpTemplateDetail> {
  return patch<McpTemplateDetail>(`/mcp/market/templates/${id}`, payload)
}

/** T-18 */
export function publishMcpTemplateVersion(
  id: string,
  payload: Record<string, unknown>,
): Promise<McpTemplateDetail> {
  return post<McpTemplateDetail>(`/mcp/market/templates/${id}/versions`, payload)
}

/** T-19：一键安装模板 */
export function installMcpTemplate(id: string, payload: McpInstallPayload): Promise<McpInstallResult> {
  return post<McpInstallResult>(`/mcp/market/templates/${id}/install`, payload)
}

/** T-20：卸载模板对应的服务实例 */
export function uninstallMcpTemplate(id: string): Promise<void> {
  return del<void>(`/mcp/market/templates/${id}/install`)
}

/** T-21 */
export function upgradeMcpTemplate(id: string): Promise<McpUpgradeResult> {
  return post<McpUpgradeResult>(`/mcp/market/templates/${id}/upgrade`)
}

/** T-22 */
export function rateMcpTemplate(id: string, score: number): Promise<McpRatingResult> {
  return post<McpRatingResult>(`/mcp/market/templates/${id}/rating`, { score })
}

/** T-23 */
export function getMcpMarketRanking(limit = 10): Promise<{ items: McpRankingItem[] }> {
  return get<{ items: McpRankingItem[] }>('/mcp/market/ranking', { limit })
}

/** T-24：提交工具权限申请 */
export function createToolPermissionRequest(payload: {
  serverId: string
  toolName: string
  reason: string
}): Promise<ToolPermissionRequest> {
  return post<ToolPermissionRequest>('/tool-permissions/requests', payload)
}

/** T-25：申请列表（管理员看全部，普通用户只看自己的） */
export function listToolPermissionRequests(query: {
  status?: string
  page?: number
  size?: number
} = {}): Promise<PageResult<ToolPermissionRequest>> {
  return get<PageResult<ToolPermissionRequest>>('/tool-permissions/requests', { ...query })
}

/** T-26：审批申请（管理员） */
export function decideToolPermissionRequest(
  id: string,
  payload: { action: 'approve' | 'reject'; comment?: string },
): Promise<ToolPermissionRequest> {
  return post<ToolPermissionRequest>(`/tool-permissions/requests/${id}/decision`, payload)
}

/** T-27：我的模板提交（含各审核状态） */
export function listMyMcpTemplates(query: {
  page?: number
  size?: number
} = {}): Promise<PageResult<McpTemplate>> {
  return get<PageResult<McpTemplate>>('/mcp/market/my-templates', { ...query })
}

/** T-28：审核模板提交（管理员） */
export function reviewMcpTemplate(
  id: string,
  payload: { action: 'approve' | 'reject'; comment?: string },
): Promise<McpTemplateDetail> {
  return post<McpTemplateDetail>(`/mcp/market/templates/${id}/review`, payload)
}

/** AD-03 */
export function listAuditLogs(query: AuditLogQuery = {}): Promise<PageResult<AuditLog>> {
  return get<PageResult<AuditLog>>('/admin/audit-logs', { ...query })
}

/**
 * T-08：调用日志导出 CSV，筛选条件与列表一致。
 */
export async function downloadToolCallCsv(query: CallLogQuery = {}): Promise<void> {
  await downloadFile('/tool-call-logs/export', query, 'tool-call-logs.csv')
}

/**
 * 审计导出：下载需要携带 Access Token，使用 fetch 取 blob 再由临时链接触发保存。
 */
export async function downloadAuditLogs(query: AuditLogQuery = {}): Promise<void> {
  await downloadFile('/admin/audit-logs', query, query.format === 'csv' ? 'audit-logs.csv' : 'audit-logs.json')
}

async function downloadFile(
  path: string,
  query: object,
  filename: string,
): Promise<void> {
  const search = new URLSearchParams()
  Object.entries(query as Record<string, unknown>).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') {
      search.append(key, String(value))
    }
  })
  const suffix = search.toString() ? `?${search}` : ''
  const response = await fetch(`${API_BASE_URL}${path}${suffix}`, {
    headers: { Authorization: `Bearer ${getAccessToken() ?? ''}` },
  })
  if (!response.ok) {
    throw new ApiError('导出失败，请稍后重试', { status: response.status })
  }
  const blob = await response.blob()
  const url = URL.createObjectURL(blob)
  const anchor = window.document.createElement('a')
  anchor.href = url
  anchor.download = filename
  window.document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  URL.revokeObjectURL(url)
}
