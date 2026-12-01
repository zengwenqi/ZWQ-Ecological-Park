import { API_BASE_URL, get } from '@/api/http'
import { ApiError } from '@/api/errors'
import { getAccessToken } from '@/api/token'
import type {
  DashboardCostResult,
  DashboardEvalTrendItem,
  DashboardExportType,
  DashboardOverview,
  DashboardToolResult,
  DashboardUsageItem,
} from '@/types/dashboard'

export interface DashboardRangeQuery {
  from: number
  to: number
}

export interface DashboardOverviewQuery extends DashboardRangeQuery {
  scope?: 'self' | 'global'
}

export interface DashboardUsageQuery extends DashboardRangeQuery {
  route?: string
  model?: string
  granularity?: 'day'
}

export interface DashboardCostQuery extends DashboardRangeQuery {
  model?: string
  user?: string
}

export interface DashboardToolQuery extends DashboardRangeQuery {
  serverId?: string
  toolName?: string
}

/** D-01：管理员可传 scope=global 查看全局 */
export function getOverview(query: DashboardOverviewQuery): Promise<DashboardOverview> {
  return get<DashboardOverview>('/dashboard/overview', { ...query })
}

/** D-02 */
export function getUsage(query: DashboardUsageQuery): Promise<{ items: DashboardUsageItem[] }> {
  return get<{ items: DashboardUsageItem[] }>('/dashboard/usage', { ...query })
}

/** D-03 */
export function getCost(query: DashboardCostQuery): Promise<DashboardCostResult> {
  return get<DashboardCostResult>('/dashboard/cost', { ...query })
}

/** D-04 */
export function getToolUsage(query: DashboardToolQuery): Promise<DashboardToolResult> {
  return get<DashboardToolResult>('/dashboard/tools', { ...query })
}

/** D-05 */
export function getEvalTrend(
  limit = 3,
  datasetId?: string,
): Promise<{ items: DashboardEvalTrendItem[] }> {
  return get<{ items: DashboardEvalTrendItem[] }>('/dashboard/eval-trend', { limit, datasetId })
}

/** D-06：导出 CSV 文件流，需携带 Access Token */
export async function downloadDashboardCsv(
  type: DashboardExportType,
  range: DashboardRangeQuery,
): Promise<void> {
  const response = await fetch(
    `${API_BASE_URL}/dashboard/export?type=${type}&from=${range.from}&to=${range.to}`,
    { headers: { Authorization: `Bearer ${getAccessToken() ?? ''}` } },
  )
  if (!response.ok) {
    throw new ApiError('导出失败，请稍后重试', { status: response.status })
  }
  const blob = await response.blob()
  const url = URL.createObjectURL(blob)
  const anchor = window.document.createElement('a')
  anchor.href = url
  anchor.download = `dashboard-${type}.csv`
  window.document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  URL.revokeObjectURL(url)
}
