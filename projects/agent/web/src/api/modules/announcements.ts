import { del, get, post } from '@/api/http'
import type { PageResult } from '@/types/api'
import type {
  Announcement,
  AnnouncementReadStats,
  AnnouncementStatus,
  CreateAnnouncementPayload,
} from '@/types/announcement'

/** J-3：当前有效的公告，最多 5 条，置顶优先；L-2 附带当前用户已读状态 */
export function listActiveAnnouncements(): Promise<Announcement[]> {
  return get<Announcement[]>('/announcements/active')
}

/** L-2：当前用户未读公告数量 */
export function fetchUnreadAnnouncementCount(): Promise<number> {
  return get<number>('/announcements/unread-count')
}

/** L-2：标记单条公告已读，幂等 */
export function markAnnouncementRead(id: string): Promise<void> {
  return post<void>(`/announcements/${id}/read`)
}

/** L-2：标记全部公告已读，返回新增已读条数 */
export function markAllAnnouncementsRead(): Promise<number> {
  return post<number>('/announcements/read-all')
}

/** J-3：管理员公告分页列表，K-2 支持按状态过滤 */
export function listAdminAnnouncements(
  page = 1,
  size = 20,
  status?: AnnouncementStatus,
): Promise<PageResult<Announcement>> {
  return get<PageResult<Announcement>>('/admin/announcements', { page, size, status })
}

/** J-3：创建公告，published 立即广播站内通知，draft/scheduled 不广播 */
export function createAnnouncement(payload: CreateAnnouncementPayload): Promise<Announcement> {
  return post<Announcement>('/admin/announcements', payload)
}

/** K-2：手动发布草稿或定时公告，幂等 */
export function publishAnnouncement(id: string): Promise<Announcement> {
  return post<Announcement>(`/admin/announcements/${id}/publish`)
}

/** J-3：删除公告（逻辑删除） */
export function deleteAnnouncement(id: string): Promise<void> {
  return del<void>(`/admin/announcements/${id}`)
}

/** L-2：管理员查看公告阅读统计 */
export function fetchAnnouncementReadStats(id: string): Promise<AnnouncementReadStats> {
  return get<AnnouncementReadStats>(`/admin/announcements/${id}/read-stats`)
}
