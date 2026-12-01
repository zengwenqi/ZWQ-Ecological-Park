/** K-1：令牌权限范围，read 覆盖 GET/HEAD/OPTIONS，write 覆盖其余写操作 */
export type TokenScope = 'read' | 'write'

export interface AccessToken {
  id: string
  name: string
  prefix: string
  scopes: string[]
  /** L-3：IP 白名单，为空表示不限制来源 */
  allowedCidrs: string[]
  /** L-3：每分钟请求上限，0 表示不限 */
  rateLimitPerMin: number
  expiresAt: number | null
  lastUsedAt: number | null
  createdAt: number | null
  expired: boolean
}

export interface CreatedAccessToken {
  id: string
  name: string
  prefix: string
  scopes: string[]
  allowedCidrs: string[]
  rateLimitPerMin: number
  token: string
  expiresAt: number | null
  createdAt: number | null
}

/** K-1：令牌调用审计记录 */
export interface AccessTokenUsage {
  id: string
  method: string
  path: string
  status: number
  createdAt: number | null
}
