import { reactive } from 'vue'
import { registerSession } from '@/core/session'
import { errorText } from '@/core/http/client'
import * as api from './api'

interface AgentState {
  user: api.AgentUser | null
  loggedIn: boolean
  conversations: api.Conversation[]
  loading: boolean
  loadingMore: boolean
  error: string
  cursor: string | null
  hasMore: boolean
}

export const agentState = reactive<AgentState>({
  user: null,
  loggedIn: false,
  conversations: [],
  loading: false,
  loadingMore: false,
  error: '',
  cursor: null,
  hasMore: false,
})

export function syncAuth() {
  agentState.loggedIn = !!api.accessToken()
  agentState.user = api.currentUser()
}

export async function loadConversations(reset = true) {
  const ready = await ensureSession()
  if (!ready) {
    agentState.loggedIn = false
    return
  }
  if (reset) {
    agentState.loading = true
    agentState.error = ''
  } else {
    if (!agentState.hasMore) return
    agentState.loadingMore = true
  }

  try {
    const page = await api.listConversations({
      cursor: reset ? undefined : agentState.cursor || undefined,
      limit: 20,
    })
    agentState.conversations = reset
      ? page.items || []
      : [...agentState.conversations, ...(page.items || [])]
    agentState.cursor = page.nextCursor
    agentState.hasMore = !!page.hasMore
  } catch (error) {
    if (reset) agentState.error = errorText(error)
  } finally {
    agentState.loading = false
    agentState.loadingMore = false
  }
}

let exchanging: Promise<boolean> | null = null

/**
 * App 只保留统一身份登录：Agent 令牌由后端用 SSO 会话换票得到，
 * 未登录统一身份时静默失败，由页面引导去 SSO 登录页。
 */
export function ensureSession(force = false): Promise<boolean> {
  syncAuth()
  if (agentState.loggedIn && !force) return Promise.resolve(true)
  if (exchanging) return exchanging

  exchanging = (async () => {
    try {
      await api.exchangeSsoSession()
      syncAuth()
      return agentState.loggedIn
    } catch {
      return false
    } finally {
      exchanging = null
    }
  })()
  return exchanging
}

export function removeConversation(id: string) {
  agentState.conversations = agentState.conversations.filter((item) => item.id !== id)
}

registerSession({
  id: 'agent',
  token: () => api.accessToken(),
  clear: () => {
    api.clearSession()
    agentState.loggedIn = false
    agentState.user = null
    agentState.conversations = []
  },
})
