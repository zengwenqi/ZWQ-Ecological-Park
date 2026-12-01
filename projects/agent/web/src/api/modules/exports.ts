import { API_BASE_URL } from '@/api/http'
import { ApiError } from '@/api/errors'
import { getAccessToken } from '@/api/token'

export type ExportFormat = 'csv' | 'json'

export type ExportType = 'conversations' | 'messages' | 'usage' | 'audit'

export interface ExportRange {
  /** 起始时间（毫秒时间戳），缺省表示不限 */
  from?: number
  /** 结束时间（毫秒时间戳），缺省表示不限 */
  to?: number
}

function buildQuery(params: Record<string, string | number | undefined>): string {
  const search = new URLSearchParams()
  Object.entries(params).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') {
      search.append(key, String(value))
    }
  })
  const query = search.toString()
  return query ? `?${query}` : ''
}

function today(): string {
  const now = new Date()
  const month = `${now.getMonth() + 1}`.padStart(2, '0')
  const day = `${now.getDate()}`.padStart(2, '0')
  return `${now.getFullYear()}${month}${day}`
}

/** 导出下载统一走 fetch + Bearer，再由临时链接触发浏览器保存，返回文件字节数 */
async function download(
  path: string,
  filename: string,
  params: Record<string, string | number | undefined>,
): Promise<number> {
  const response = await fetch(`${API_BASE_URL}${path}${buildQuery(params)}`, {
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
  return blob.size
}

/** E-01：会话清单，可按最近更新时间过滤 */
export function downloadConversations(
  format: ExportFormat = 'csv',
  range: ExportRange = {},
): Promise<number> {
  return download('/exports/conversations', `conversations-${today()}.${format}`, {
    format,
    from: range.from,
    to: range.to,
  })
}

/** E-04：消息明细，可按创建时间过滤 */
export function downloadMessages(
  format: ExportFormat = 'csv',
  range: ExportRange = {},
): Promise<number> {
  return download('/exports/messages', `messages-${today()}.${format}`, {
    format,
    from: range.from,
    to: range.to,
  })
}

/** E-02：用量明细，缺省为近 30 天 */
export function downloadUsage(
  format: ExportFormat = 'csv',
  range: ExportRange = {},
): Promise<number> {
  return download('/exports/usage', `usage-${today()}.${format}`, {
    format,
    from: range.from,
    to: range.to,
  })
}

/** E-03：审计日志（管理员），可按时间范围过滤 */
export function downloadAudit(
  format: ExportFormat = 'csv',
  range: ExportRange = {},
): Promise<number> {
  return download('/admin/audit-logs', `audit-logs-${today()}.${format}`, {
    format,
    from: range.from,
    to: range.to,
  })
}
