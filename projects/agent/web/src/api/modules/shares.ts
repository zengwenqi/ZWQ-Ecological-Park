import { get, post } from '@/api/http'

/** M-1：会话分享记录 */
export interface ConversationShare {
  id: string
  conversationId: string
  token: string
  /** 前端路由路径，形如 /shared/{token} */
  url: string
  title: string
  expiresAt: number | null
  revoked: boolean
  /** 未撤销且未过期 */
  active: boolean
  viewCount: number
  createdAt: number
}

/** M-1：匿名只读分享内容 */
export interface SharedMessage {
  id: string
  role: 'user' | 'assistant'
  content: string
  createdAt: number | null
  citations: Array<{
    index: number
    docId: string
    chunkId: string
    parentId: string | null
    title: string
    page: number | null
    score: number
    snippet: string
    url?: string | null
  }>
}

export interface SharedConversation {
  title: string
  conversationId: string
  createdAt: number | null
  messageCount: number
  viewCount: number
  messages: SharedMessage[]
}

export interface CreateSharePayload {
  /** 0 或省略表示永久有效，最大 365 */
  expiresInDays?: number
  title?: string
}

/** N-1：分享单日访问量 */
export interface ShareStatsDay {
  date: string
  views: number
  visitors: number
}

/** N-1：分享访问统计，days 为连续自然日且无访问补 0 */
export interface ShareStats {
  shareId: string
  totalViews: number
  uniqueVisitors: number
  todayViews: number
  lastViewedAt: number | null
  days: ShareStatsDay[]
  /** O-1：来源域名 Top 5，ratio 为占全量访问的比例（0-1） */
  sources: ShareStatsSource[]
}

/** O-1：来源域名与占比 */
export interface ShareStatsSource {
  source: string
  views: number
  ratio: number
}

/** P-1：单个来源的逐日访问量 */
export interface ShareSourceTrendDay {
  date: string
  views: number
}

/** P-1：单个来源的连续自然日序列 */
export interface ShareSourceTrendSeries {
  source: string
  total: number
  days: ShareSourceTrendDay[]
}

/** P-1：分享来源访问趋势 */
export interface ShareSourceTrend {
  shareId: string
  days: number
  sources: ShareSourceTrendSeries[]
}

/** O-2：分享访问明细单条 */
export interface ShareViewItem {
  id: string
  ip: string | null
  userAgent: string | null
  referer: string | null
  viewedAt: number | null
}

/** O-2：分享访问明细分页 */
export interface ShareViewPage {
  items: ShareViewItem[]
  total: number
  page: number
  size: number
}

export function listConversationShares(conversationId: string): Promise<ConversationShare[]> {
  return get<ConversationShare[]>(`/conversations/${conversationId}/shares`)
}

export function createConversationShare(
  conversationId: string,
  payload: CreateSharePayload = {},
): Promise<ConversationShare> {
  return post<ConversationShare>(`/conversations/${conversationId}/shares`, payload)
}

export function revokeConversationShare(shareId: string): Promise<ConversationShare> {
  return post<ConversationShare>(`/conversation-shares/${shareId}/revoke`)
}

/** 匿名只读，无需登录 */
export function getSharedConversation(token: string): Promise<SharedConversation> {
  return get<SharedConversation>(`/shared/${token}`)
}

/** N-1：分享访问统计，days 限制 1-30，默认近 7 天 */
export function getConversationShareStats(
  conversationId: string,
  shareId: string,
  days = 7,
): Promise<ShareStats> {
  return get<ShareStats>(`/conversations/${conversationId}/shares/${shareId}/stats`, { days })
}

/** O-2：分享访问明细分页，page 从 1 开始，size 限制 1-50；source 可选按来源过滤 */
export function getConversationShareViews(
  conversationId: string,
  shareId: string,
  page = 1,
  size = 10,
  source?: string,
): Promise<ShareViewPage> {
  return get<ShareViewPage>(`/conversations/${conversationId}/shares/${shareId}/views`, {
    page,
    size,
    source,
  })
}

/** P-1：分享来源访问趋势，days 限制 1-30，默认近 7 天 */
export function getConversationShareSourceTrend(
  conversationId: string,
  shareId: string,
  days = 7,
): Promise<ShareSourceTrend> {
  return get<ShareSourceTrend>(
    `/conversations/${conversationId}/shares/${shareId}/stats/sources`,
    { days },
  )
}
