import { del, get, patch, post } from '@/api/http'
import type { PageResult } from '@/types/api'
import type {
  AdminUser,
  AdminUserPayload,
  CreatePromptPayload,
  PromptDetail,
  PromptPublishResult,
  PromptRollbackResult,
  PromptSummary,
  PromptVersion,
  PromptVersionPayload,
} from '@/types/admin'

export interface AdminUserQuery {
  keyword?: string
  status?: number
  page?: number
  size?: number
}

/** AD-01 */
export function listUsers(query: AdminUserQuery = {}): Promise<PageResult<AdminUser>> {
  return get<PageResult<AdminUser>>('/admin/users', { ...query })
}

/** AD-02：禁用/改角色后令牌立即失效，配额即时生效 */
export function updateUser(id: string, payload: AdminUserPayload): Promise<AdminUser> {
  return patch<AdminUser>(`/admin/users/${id}`, payload)
}

/** AD-02b：管理员重置用户密码，成功后吊销该用户全部会话 */
export function resetUserPassword(id: string, newPassword: string): Promise<void> {
  return post<void>(`/admin/users/${id}/reset-password`, { newPassword })
}

/** AD-02c：删除账号，confirmUsername 必须与目标用户名完全一致 */
export function deleteUser(id: string, confirmUsername: string): Promise<void> {
  return del<void>(`/admin/users/${id}`, { body: { confirmUsername } })
}

/** AD-04 */
export function listPrompts(): Promise<{ items: PromptSummary[] }> {
  return get<{ items: PromptSummary[] }>('/admin/prompts')
}

/** AD-05b：新建 Prompt 模板键，同时生成首个草稿版本 */
export function createPrompt(payload: CreatePromptPayload): Promise<PromptVersion> {
  return post<PromptVersion>('/admin/prompts', payload)
}

/** AD-05c：删除草稿或归档版本；生效中版本会被服务端拒绝 */
export function deletePromptVersion(key: string, version: number): Promise<void> {
  return del<void>(`/admin/prompts/${encodeURIComponent(key)}/versions/${version}`)
}

/** AD-05e：撤销一次生效切换，被顶替版本还原为切换前的状态 */
export function restorePromptVersion(key: string, version: number): Promise<PromptRollbackResult> {
  return post<PromptRollbackResult>(
    `/admin/prompts/${encodeURIComponent(key)}/versions/${version}/restore`,
  )
}

/** AD-05 */
export function getPrompt(key: string): Promise<PromptDetail> {
  return get<PromptDetail>(`/admin/prompts/${encodeURIComponent(key)}`)
}

/** AD-06：新版本状态为 draft */
export function createPromptVersion(
  key: string,
  payload: PromptVersionPayload,
): Promise<PromptVersion> {
  return post<PromptVersion>(`/admin/prompts/${encodeURIComponent(key)}/versions`, payload)
}

/** AD-07 */
export function publishPromptVersion(
  key: string,
  version: number,
): Promise<PromptPublishResult> {
  return post<PromptPublishResult>(
    `/admin/prompts/${encodeURIComponent(key)}/versions/${version}/publish`,
  )
}

/** AD-08 */
export function rollbackPrompt(
  key: string,
  version: number,
): Promise<PromptRollbackResult> {
  return post<PromptRollbackResult>(`/admin/prompts/${encodeURIComponent(key)}/rollback`, {
    version,
  })
}
