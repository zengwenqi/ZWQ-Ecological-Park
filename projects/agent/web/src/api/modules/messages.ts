import { get, patch, post, put } from '@/api/http'
import type { ChatMessage, MessageVersionBrief } from '@/types/domain'

export interface StopResult {
  stopped: boolean
  messageId: string
}

export type FeedbackRating = -1 | 0 | 1

export interface FeedbackPayload {
  rating: FeedbackRating
  reason?: string
}

export interface FeedbackResult {
  messageId: string
  versionId: string
  rating: number
}

export interface VersionList {
  items: MessageVersionBrief[]
}

/** POST /messages/{id}/stop：已结束时 stopped=false */
export function stopMessage(id: string): Promise<StopResult> {
  return post<StopResult>(`/messages/${id}/stop`)
}

/** PATCH /messages/{id}/feedback：1 赞、-1 踩、0 清除 */
export function sendFeedback(id: string, payload: FeedbackPayload): Promise<FeedbackResult> {
  return patch<FeedbackResult>(`/messages/${id}/feedback`, payload)
}

/** GET /messages/{id}/versions：按版本号升序，active 标记当前生效版本 */
export function listMessageVersions(id: string): Promise<VersionList> {
  return get<VersionList>(`/messages/${id}/versions`)
}

/** PUT /messages/{id}/version：切换后返回更新过的 MessageVO */
export function switchMessageVersion(id: string, versionId: string): Promise<ChatMessage> {
  return put<ChatMessage>(`/messages/${id}/version`, { versionId })
}
