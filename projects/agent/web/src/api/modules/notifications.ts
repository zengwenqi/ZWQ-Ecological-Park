import { del, get, post, put } from '@/api/http'
import type {
  AppNotification,
  NotificationPage,
  NotificationPreference,
  NotificationQuery,
  NotificationType,
} from '@/types/notification'

/** N-01：通知列表，支持类型与未读过滤 */
export function listNotifications(query: NotificationQuery = {}): Promise<NotificationPage> {
  return get<NotificationPage>('/notifications', { ...query })
}

/** N-02：未读计数 */
export function fetchUnreadCount(): Promise<{ unread: number }> {
  return get<{ unread: number }>('/notifications/unread-count')
}

/** N-03：标记单条已读 */
export function markNotificationRead(id: string): Promise<AppNotification> {
  return post<AppNotification>(`/notifications/${id}/read`)
}

/** N-04：全部标记已读 */
export function markAllNotificationsRead(): Promise<void> {
  return post<void>('/notifications/read-all')
}

/** N-05：删除通知（逻辑删除） */
export function deleteNotification(id: string): Promise<void> {
  return del<void>(`/notifications/${id}`)
}

/** J-2：通知偏好列表 */
export function listNotificationPreferences(): Promise<NotificationPreference[]> {
  return get<NotificationPreference[]>('/notifications/preferences')
}

/** J-2：更新通知偏好，账号安全类型 locked 不可关闭；K-3 支持免打扰时段 */
export function updateNotificationPreferences(
  items: Array<{
    type: NotificationType
    inApp: boolean
    dndEnabled?: boolean
    dndStart?: string | null
    dndEnd?: string | null
  }>,
): Promise<NotificationPreference[]> {
  return put<NotificationPreference[]>('/notifications/preferences', { items })
}

/** K-3：按类型清空通知，返回实际删除条数 */
export function clearNotificationsByType(type: NotificationType): Promise<number> {
  return del<number>('/notifications', { query: { type } })
}

/** J-2：批量标记已读，返回实际更新条数 */
export function markNotificationsReadBatch(ids: string[]): Promise<number> {
  return post<number>('/notifications/batch-read', { ids })
}

/** J-2：批量删除，返回实际删除条数 */
export function deleteNotificationsBatch(ids: string[]): Promise<number> {
  return del<number>('/notifications/batch', { body: { ids } })
}
