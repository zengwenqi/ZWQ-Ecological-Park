import { reactive } from 'vue'
import { clearAllSessions, registerSession } from '@/core/session'
import { errorText } from '@/core/http/client'
import * as api from './api'

interface SsoState {
  user: api.SsoUser | null
  loggedIn: boolean
  checking: boolean
  error: string
}

export const ssoState = reactive<SsoState>({
  user: null,
  loggedIn: false,
  checking: false,
  error: '',
})

export async function refreshSession() {
  ssoState.checking = true
  try {
    const session = await api.fetchSession()
    ssoState.loggedIn = !!session.loggedIn
    ssoState.user = session.user || null
    ssoState.error = ''
  } catch (error) {
    ssoState.error = errorText(error)
  } finally {
    ssoState.checking = false
  }
}

export async function login(account: string, password: string, remember: boolean) {
  const result = await api.login(account.trim(), password, remember)
  ssoState.loggedIn = !!result.loggedIn
  ssoState.user = result.user || null
  ssoState.error = ''
  return result
}

export async function logout() {
  await api.logout()
  // 统一身份是唯一登录入口，退出时一并清掉各模块派生出来的会话
  clearAllSessions()
  ssoState.loggedIn = false
  ssoState.user = null
}

registerSession({
  id: 'sso',
  token: () => api.cookieHeader(),
  clear: () => {
    api.clearCookie()
    ssoState.loggedIn = false
    ssoState.user = null
  },
})
