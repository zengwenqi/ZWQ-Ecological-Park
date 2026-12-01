export type NotificationType = 'quota' | 'security' | 'eval' | 'workflow' | 'system' | 'tool'

export type NotificationLevel = 'info' | 'success' | 'warning' | 'error'

export interface AppNotification {
  id: string
  type: NotificationType
  level: NotificationLevel
  title: string
  content: string
  link: string | null
  read: boolean
  createdAt: number | null
  readAt: number | null
}

export interface NotificationPage {
  items: AppNotification[]
  total: number
  page: number
  size: number
}

export interface NotificationQuery {
  type?: NotificationType
  unreadOnly?: boolean
  page?: number
  size?: number
}

export interface NotificationPreference {
  type: NotificationType
  inApp: boolean
  /** 为 true 表示该类型强制开启，不可关闭 */
  locked: boolean
  /** K-3：是否启用免打扰时段，账号安全类不可启用 */
  dndEnabled: boolean
  /** HH:mm，启用免打扰时存在 */
  dndStart: string | null
  dndEnd: string | null
}
