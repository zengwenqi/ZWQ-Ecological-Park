import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import * as authApi from '@/api/modules/auth'
import type { LoginPayload, LoginResult, RegisterPayload } from '@/api/modules/auth'
import { clearSession, getRefreshToken, setSession } from '@/api/token'
import type { User } from '@/types/domain'
import { router } from '@/router'
import { resetChatSessions } from '@/stores/chatSession'
import { clearSilentSsoFlag, skipSilentSso } from '@/utils/sso'

export const useAuthStore = defineStore('auth', () => {
  const user = ref<User | null>(null)
  const ready = ref(false)
  const loading = ref(false)

  let restoring: Promise<void> | null = null

  const isAdmin = computed(() => user.value?.role === 'admin')

  /**
   * 登录：密码正确但来自未信任设备时返回 challengeId + 脱敏邮箱（不落任何令牌），
   * 由视图层引导用户输入邮箱验证码后调用 {@link verifyChallenge} 完成登录。
   */
  async function login(payload: LoginPayload): Promise<LoginResult> {
    loading.value = true
    try {
      const result = await authApi.login(payload)
      if (!result.challengeId) {
        applySession(result)
      }
      return result
    } finally {
      loading.value = false
    }
  }

  /** 新设备挑战验证：验证码通过后信任设备并应用登录态 */
  async function verifyChallenge(challengeId: string, code: string): Promise<User> {
    loading.value = true
    try {
      const result = await authApi.verifyLogin({ challengeId, code })
      applySession(result)
      return result.user
    } finally {
      loading.value = false
    }
  }

  /** 统一身份回调：用一次性 ticket 换回令牌并落地登录态 */
  async function exchangeSso(ticket: string): Promise<User> {
    loading.value = true
    try {
      const result = await authApi.exchangeSsoTicket(ticket)
      applySession(result)
      return result.user
    } finally {
      loading.value = false
    }
  }

  function applySession(result: LoginResult): void {
    // 登录成功即清除静默探测标记，下次单点进入可以重新自动探测
    clearSilentSsoFlag()
    // 切换账号时丢弃上一个账号的聊天快照
    if (result.user && user.value?.id !== result.user.id) {
      resetChatSessions()
    }
    setSession(result)
    user.value = result.user
    ready.value = true
  }

  async function register(payload: RegisterPayload): Promise<User> {
    return authApi.register(payload)
  }

  /** 页面刷新后用 Refresh Token 换回登录态，整个生命周期只执行一次 */
  async function restore(): Promise<void> {
    if (ready.value) {
      return
    }
    if (restoring) {
      return restoring
    }

    restoring = (async () => {
      const refreshToken = getRefreshToken()
      if (!refreshToken) {
        ready.value = true
        return
      }
      try {
        const result = await authApi.refresh(refreshToken)
        setSession(result)
        try {
          user.value = await authApi.me()
        } catch {
          // 用户信息拉取失败不阻断恢复流程，后续页面可再次获取
        }
      } catch {
        clearSession()
        user.value = null
      } finally {
        ready.value = true
      }
    })()

    try {
      await restoring
    } finally {
      restoring = null
    }
  }

  async function logout(): Promise<void> {
    try {
      await authApi.logout(getRefreshToken() ?? undefined)
    } catch {
      // 登出接口失败不阻塞本地清理
    }
    clear()
    // 主动退出后本次标签页不再自动静默登录，避免刚退出又被单点拉回
    skipSilentSso()
    await router.push('/login')
  }

  function clear(): void {
    clearSession()
    user.value = null
    resetChatSessions()
    // 退出后允许下次单点进入重新做静默探测
    clearSilentSsoFlag()
  }

  return { user, ready, loading, isAdmin, login, verifyChallenge, exchangeSso, register, restore, logout, clear }
})
