import type { Router } from 'vue-router'
import { getAccessToken, hasSession } from '@/api/token'
import { useAuthStore } from '@/stores/auth'
import { trySilentSso } from '@/utils/sso'

export function setupRouterGuards(router: Router): void {
  router.beforeEach(async (to) => {
    document.title = to.meta.title ? `${to.meta.title} · 枢栈跃迁` : '枢栈跃迁'

    const authStore = useAuthStore()

    if (to.meta.requiresAuth) {
      if (!hasSession() && !getAccessToken()) {
        // 从身份中心单点进入时，先静默探测一次会话，命中则直接完成登录，不落到登录页
        if (await trySilentSso(to.fullPath)) {
          return false
        }
        return { path: '/login', query: { redirect: to.fullPath } }
      }

      if (!authStore.user) {
        await authStore.restore()
      }

      if (!hasSession() && !getAccessToken()) {
        return { path: '/login', query: { redirect: to.fullPath } }
      }

      const roles = to.meta.roles
      if (roles?.length && (!authStore.user || !roles.includes(authStore.user.role))) {
        return { path: '/403' }
      }
    } else if ((to.name === 'login' || to.name === 'register') && hasSession()) {
      return { path: '/chat' }
    }

    return true
  })
}
