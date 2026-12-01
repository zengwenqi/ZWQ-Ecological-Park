import { del, get, post } from '@/api/http'
import type { AccessToken, AccessTokenUsage, CreatedAccessToken, TokenScope } from '@/types/accessToken'

export interface CreateAccessTokenPayload {
  name: string
  /** 0 或省略表示永不过期 */
  expiresInDays?: number
  /** K-1：权限范围，省略时默认 read + write */
  scopes?: TokenScope[]
  /** L-3：IP 白名单，支持单 IP 与 CIDR，省略表示不限制 */
  allowedCidrs?: string[]
  /** L-3：每分钟请求上限，0 表示不限，省略默认 60 */
  rateLimitPerMin?: number
}

/** J-1：个人访问令牌列表，仅返回前缀 */
export function listAccessTokens(): Promise<AccessToken[]> {
  return get<AccessToken[]>('/auth/tokens')
}

/** J-1：创建令牌，明文 token 仅在响应中出现一次 */
export function createAccessToken(payload: CreateAccessTokenPayload): Promise<CreatedAccessToken> {
  return post<CreatedAccessToken>('/auth/tokens', payload)
}

/** J-1：吊销令牌，立即失效 */
export function revokeAccessToken(id: string): Promise<void> {
  return del<void>(`/auth/tokens/${id}`)
}

/** K-1：令牌最近调用记录，默认 20 条，最大 100 条 */
export function listAccessTokenUsage(id: string, limit = 20): Promise<AccessTokenUsage[]> {
  return get<AccessTokenUsage[]>(`/auth/tokens/${id}/usage`, { limit })
}
