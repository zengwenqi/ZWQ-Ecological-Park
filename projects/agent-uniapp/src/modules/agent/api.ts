import { createClient, ApiError } from '@/core/http/client'
import { env, AGENT_API_PREFIX } from '@/core/env'
import { createStorage } from '@/core/storage'
import { sessionOf } from '@/core/session'

export interface AgentUser {
  id: string
  username: string
  email: string
  nickname: string
  avatarUrl: string | null
  role: string
  dailyTokenQuota: number | null
  lastLoginAt: number | null
  createdAt: number | null
}

export interface AgentTokens {
  accessToken: string
  refreshToken: string
  expiresIn: number
}

export interface LoginResult extends Partial<AgentTokens> {
  user?: AgentUser
}

export interface Conversation {
  id: string
  title: string
  pinned: boolean
  tags: string[]
  archived: boolean
  messageCount: number
  lastMessageAt: number | null
  defaultMode: string | null
  createdAt: number | null
  updatedAt: number | null
}

export interface Message {
  id: string
  conversationId: string
  role: 'user' | 'assistant' | 'system' | string
  content: string
  status: string
  model: string | null
  createdAt: number
}

export interface CursorPage<T> {
  items: T[]
  nextCursor: string | null
  hasMore: boolean
}

const storage = createStorage('agent')
const SESSION_KEY = 'session'

interface StoredSession extends AgentTokens {
  user?: AgentUser
}

function readSession(): StoredSession | null {
  return storage.get<StoredSession>(SESSION_KEY)
}

function writeSession(session: StoredSession | null) {
  if (!session) {
    storage.remove(SESSION_KEY)
    return
  }
  storage.set(SESSION_KEY, session)
}

export function currentUser() {
  return readSession()?.user || null
}

export function accessToken() {
  return readSession()?.accessToken || ''
}

export function refreshToken() {
  return readSession()?.refreshToken || ''
}

/** 与 SSO 会话分开存放，互不影响 */
export function clearSession() {
  writeSession(null)
}

const baseURL = `${env.agentBase}${AGENT_API_PREFIX}`

/** 公开接口：不需要令牌 */
const publicHttp = createClient({ baseURL, unwrap: 'result' })

/** 需要 Authorization 的接口 */
const http = createClient({
  baseURL,
  unwrap: 'result',
  headers: () => {
    const token = accessToken()
    return token ? { Authorization: `Bearer ${token}` } : {}
  },
})

let refreshing: Promise<void> | null = null

async function refreshOnce() {
  if (refreshing) return refreshing
  const token = refreshToken()
  if (!token) throw new ApiError('登录已过期，请重新登录', 401, 401)

  refreshing = (async () => {
    const result = await publicHttp.post<AgentTokens>('/auth/refresh', { refreshToken: token })
    const previous = readSession()
    writeSession({
      accessToken: result.accessToken,
      refreshToken: result.refreshToken,
      expiresIn: result.expiresIn,
      user: previous?.user,
    })
  })()

  try {
    await refreshing
  } finally {
    refreshing = null
  }
}

/** 401 时先单飞刷新令牌；刷新失败再用统一身份会话换票，最后重试一次 */
async function authed<T>(run: () => Promise<T>): Promise<T> {
  try {
    return await run()
  } catch (error) {
    if (!(error instanceof ApiError) || error.status !== 401) throw error

    if (refreshToken()) {
      try {
        await refreshOnce()
        return await run()
      } catch {
        /* 刷新令牌也失效，继续用统一身份会话换票 */
      }
    }

    await exchangeSsoSession()
    return run()
  }
}

/** 保存换来的令牌；user 只在换票时返回一次 */
export function saveSession(result: LoginResult) {
  if (!result.accessToken || !result.refreshToken) return
  writeSession({
    accessToken: result.accessToken,
    refreshToken: result.refreshToken,
    expiresIn: result.expiresIn || 0,
    user: result.user,
  })
}

/**
 * 单点登录换票：把统一身份会话换成 Agent 令牌。
 *
 * <p>原生端自己保存 Cookie，放在请求体里带给后端；H5 预览经同源代理时
 * 浏览器会自动带上 Cookie，服务端优先读请求头。</p>
 */
export async function exchangeSsoSession() {
  const cookie = sessionOf('sso')?.token() || ''
  const result = await publicHttp.post<LoginResult>(
    '/auth/oidc/session',
    { deviceId: 'app' },
    cookie ? { header: { Cookie: cookie } } : undefined,
  )
  saveSession(result)
  return result
}

export async function fetchMe() {
  return authed(() => http.get<AgentUser>('/auth/me'))
}

export async function listConversations(options: { keyword?: string; cursor?: string; limit?: number } = {}) {
  return authed(() =>
    http.get<CursorPage<Conversation>>('/conversations', {
      query: {
        keyword: options.keyword,
        cursor: options.cursor,
        limit: options.limit ?? 20,
        archived: false,
      },
    }),
  )
}

export async function getConversation(id: string) {
  return authed(() => http.get<Conversation>(`/conversations/${encodeURIComponent(id)}`))
}

export async function createConversation(title: string) {
  return authed(() => http.post<Conversation>('/conversations', { title }))
}

export async function deleteConversation(id: string) {
  return authed(() => http.delete<void>(`/conversations/${encodeURIComponent(id)}`))
}

export async function listMessages(id: string, options: { cursor?: string; limit?: number } = {}) {
  return authed(() =>
    http.get<CursorPage<Message>>(`/conversations/${encodeURIComponent(id)}/messages`, {
      query: { cursor: options.cursor, limit: options.limit ?? 30 },
    }),
  )
}

export async function stopMessage(messageId: string) {
  return authed(() => http.post<{ stopped: boolean }>(`/messages/${encodeURIComponent(messageId)}/stop`, {}))
}

export function streamUrl(conversationId: string) {
  return `${baseURL}/conversations/${encodeURIComponent(conversationId)}/messages/stream`
}

export function requestId() {
  return `m${Date.now().toString(36)}${Math.random().toString(36).slice(2, 10)}`
}
