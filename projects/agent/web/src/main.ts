import { createApp } from 'vue'
import { createPinia } from 'pinia'
import 'element-plus/theme-chalk/dark/css-vars.css'
import App from './App.vue'
import { router } from './router'
import { setupElementPlus } from './plugins/element'
import { useAuthStore } from './stores/auth'
import { useAppStore } from './stores/app'
import { getPublicConfig } from './api/modules/system'
// 放在 Element Plus 样式之后引入，保证设计令牌与组件覆盖优先生效
import '@/styles/global.css'
import '@/styles/action-loading.css'

const AUTH_EXPIRED_EVENT = 'agenthub:auth-expired'

const app = createApp(App)
const pinia = createPinia()

// 先创建 pinia，保证路由守卫中的 store 可用
app.use(pinia)
setupElementPlus(app)

const authStore = useAuthStore(pinia)

async function bootstrap(): Promise<void> {
  // 拉取运行时外链配置（生态门户 / 身份中心），失败不阻塞启动
  try {
    const config = await getPublicConfig()
    useAppStore(pinia).setLinks({
      portalUrl: (config as { portalUrl?: string }).portalUrl,
      ssoUrl: (config as { ssoUrl?: string }).ssoUrl,
    })
  } catch {
    // 后端暂不可用时保留空值，组件会隐藏相应入口
  }

  // 挂载前恢复登录态（无 Refresh Token 时立即完成）
  await authStore.restore()

  app.use(router)

  window.addEventListener(AUTH_EXPIRED_EVENT, (event) => {
    authStore.clear()
    const current = router.currentRoute.value
    if (current.path === '/login') {
      return
    }
    // 互踢（已在其他设备登录）与自然过期使用不同提示文案
    const reason = (event as CustomEvent<{ reason?: string }>).detail?.reason
    void router.push({
      path: '/login',
      query: {
        redirect: current.fullPath,
        expired: '1',
        ...(reason === 'kicked' ? { kicked: '1' } : {}),
      },
    })
  })

  app.mount('#app')
}

void bootstrap()
