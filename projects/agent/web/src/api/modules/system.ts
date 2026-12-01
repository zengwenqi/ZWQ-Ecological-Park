import { del, get, post, put } from '@/api/http'

export interface PublicConfig {
  appName: string
  version: string
  selfRegistrationEnabled: boolean
  defaultMode: 'auto' | 'fast' | 'deep'
  dailyTokenQuota: number
  maxUploadMb: number
  allowedFileTypes: string[]
  memoryDefaultEnabled: boolean
}

export interface HealthStatus {
  status: string
  version: string
  time: number
}

/** L-4：管理端系统自检结果 */
export interface ComponentCheck {
  name: string
  ok: boolean
  latencyMs: number
  message: string
}

export interface JvmMetrics {
  heapUsedMb: number
  heapMaxMb: number
  processors: number
  threadCount: number
  javaVersion: string
}

export interface SystemSelfCheck {
  status: 'up' | 'degraded'
  version: string
  checkedAt: number
  uptimeSeconds: number
  database: ComponentCheck
  redis: ComponentCheck
  python: ComponentCheck
  jvm: JvmMetrics
}

/** M-2：系统自检历史记录 */
export interface SystemCheckRecord {
  id: string
  status: 'up' | 'degraded'
  databaseOk: boolean
  databaseLatencyMs: number
  redisOk: boolean
  redisLatencyMs: number
  heapUsedMb: number
  heapMaxMb: number
  threadCount: number
  alert: boolean
  alertReason: string | null
  checkedAt: number
}

export function getPublicConfig(): Promise<PublicConfig> {
  return get<PublicConfig>('/system/config')
}

export function getHealth(): Promise<HealthStatus> {
  return get<HealthStatus>('/system/health')
}

/** L-4：管理员系统自检，聚合数据库、缓存与 JVM 指标 */
export function getSystemSelfCheck(): Promise<SystemSelfCheck> {
  return get<SystemSelfCheck>('/admin/system/self-check')
}

/** M-2：系统自检历史，按检测时间倒序 */
export function getSystemCheckHistory(limit = 20): Promise<SystemCheckRecord[]> {
  return get<SystemCheckRecord[]>('/admin/system/self-check/history', { limit })
}

/** N-3：系统告警外部通道配置 */
export interface AlertSetting {
  enabled: boolean
  webhookUrl: string | null
  /** HH:mm，东八区 */
  quietStart: string | null
  quietEnd: string | null
  /** 当前时刻是否处于静默时段 */
  quietActive: boolean
  updatedAt: number | null
}

export interface UpdateAlertSettingPayload {
  enabled: boolean
  webhookUrl?: string | null
  quietStart?: string | null
  quietEnd?: string | null
}

export function getAlertSetting(): Promise<AlertSetting> {
  return get<AlertSetting>('/admin/system/alert-settings')
}

export function updateAlertSetting(payload: UpdateAlertSettingPayload): Promise<AlertSetting> {
  return put<AlertSetting>('/admin/system/alert-settings', payload)
}

/** 发送测试消息，返回对端是否成功接收 */
export function testAlertSetting(): Promise<boolean> {
  return post<boolean>('/admin/system/alert-settings/test')
}

/** O-3：告警通道接收级别 */
export type AlertLevel = 'info' | 'warning' | 'error'

/** O-3：系统告警通道 */
export interface AlertChannel {
  id: string
  name: string
  webhookUrl: string
  minLevel: AlertLevel
  /** P-2：关键字过滤，逗号分隔，匹配告警原因 */
  keyword: string | null
  /** P-2：通道级静默开始 HH:mm（东八区） */
  quietStart: string | null
  /** P-2：通道级静默结束 HH:mm（东八区） */
  quietEnd: string | null
  enabled: boolean
  lastSentAt: number | null
  lastStatus: 'ok' | 'fail' | null
  createdAt: number | null
  updatedAt: number | null
}

export interface SaveAlertChannelPayload {
  name: string
  webhookUrl: string
  minLevel: AlertLevel
  /** P-2：逗号分隔的关键字，空字符串表示不过滤 */
  keyword?: string | null
  /** P-2：与 quietEnd 成对出现，HH:mm */
  quietStart?: string | null
  quietEnd?: string | null
  enabled: boolean
}

export function listAlertChannels(): Promise<AlertChannel[]> {
  return get<AlertChannel[]>('/admin/system/alert-channels')
}

export function createAlertChannel(payload: SaveAlertChannelPayload): Promise<AlertChannel> {
  return post<AlertChannel>('/admin/system/alert-channels', payload)
}

export function updateAlertChannel(
  id: string,
  payload: SaveAlertChannelPayload,
): Promise<AlertChannel> {
  return put<AlertChannel>(`/admin/system/alert-channels/${id}`, payload)
}

export function deleteAlertChannel(id: string): Promise<boolean> {
  return del<boolean>(`/admin/system/alert-channels/${id}`)
}

/** 向指定通道发送测试消息，忽略全局开关与级别过滤 */
export function testAlertChannel(id: string): Promise<boolean> {
  return post<boolean>(`/admin/system/alert-channels/${id}/test`)
}
