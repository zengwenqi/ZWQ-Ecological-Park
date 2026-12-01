import { defineStore } from 'pinia'
import { ref, watch } from 'vue'
import { localStore } from '@/utils/storage'

export type ThemeMode = 'light' | 'dark'

const THEME_KEY = 'theme'
const SIDEBAR_KEY = 'sidebar.collapsed'

function resolveInitialTheme(): ThemeMode {
  const stored = localStore.get(THEME_KEY)
  if (stored === 'light' || stored === 'dark') {
    return stored
  }
  if (typeof window !== 'undefined' && window.matchMedia) {
    return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
  }
  return 'light'
}

export const useAppStore = defineStore('app', () => {
  const theme = ref<ThemeMode>(resolveInitialTheme())
  const sidebarCollapsed = ref(localStore.get(SIDEBAR_KEY) === '1')
  const online = ref(typeof navigator === 'undefined' ? true : navigator.onLine)
  // 运行时外链配置：由后端 /system/config 下发，改地址只需改后端环境变量并重启
  const portalUrl = ref('')
  const ssoUrl = ref('')

  watch(theme, (value) => {
    localStore.set(THEME_KEY, value)
  })

  watch(sidebarCollapsed, (value) => {
    localStore.set(SIDEBAR_KEY, value ? '1' : '0')
  })

  if (typeof window !== 'undefined') {
    window.addEventListener('online', () => {
      online.value = true
    })
    window.addEventListener('offline', () => {
      online.value = false
    })
  }

  function toggleTheme(): void {
    theme.value = theme.value === 'dark' ? 'light' : 'dark'
  }

  function setTheme(mode: ThemeMode): void {
    theme.value = mode
  }

  function toggleSidebar(): void {
    sidebarCollapsed.value = !sidebarCollapsed.value
  }

  function setLinks(links: { portalUrl?: string | null; ssoUrl?: string | null }): void {
    portalUrl.value = links.portalUrl || ''
    ssoUrl.value = links.ssoUrl || ''
  }

  return { theme, sidebarCollapsed, online, portalUrl, ssoUrl, toggleTheme, setTheme, toggleSidebar, setLinks }
})
