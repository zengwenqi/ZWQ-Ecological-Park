export type AnnouncementLevel = 'info' | 'success' | 'warning' | 'error'

/** K-2：公告状态，draft 草稿 / scheduled 定时待发布 / published 已发布 */
export type AnnouncementStatus = 'draft' | 'scheduled' | 'published'

export interface Announcement {
  id: string
  title: string
  content: string
  level: AnnouncementLevel
  status: AnnouncementStatus
  pinned: boolean
  publisherName: string | null
  publishAt: number | null
  createdAt: number | null
  expiresAt: number | null
  /** L-2：当前用户是否已读；管理端列表为 null */
  read?: boolean | null
}

/** L-2：公告阅读统计 */
export interface AnnouncementReadStats {
  announcementId: string
  readCount: number
  totalUsers: number
}

export interface CreateAnnouncementPayload {
  title: string
  content: string
  level?: AnnouncementLevel
  status?: AnnouncementStatus
  /** 定时发布时间的毫秒时间戳，status=scheduled 时必填 */
  publishAt?: number | null
  pinned?: boolean
  expiresAt?: number | null
}
