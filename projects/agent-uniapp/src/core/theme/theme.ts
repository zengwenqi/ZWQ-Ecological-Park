/**
 * 全站明暗主题状态，对齐网页端 web-next/src/stores/theme.ts 的行为：
 * - H5：给 <html> 打 data-theme="dark"，tokens.scss 通过该属性切换变量
 * - App：页面在各自 webview 的视图层渲染，逻辑层没有 DOM，
 *   通过 plus.webview 的 evalJS 把 data-theme 注入每个页面窗口
 * - 选择持久化到 localStorage / uni storage，刷新后保持
 */
import { ref, watch } from 'vue'

const STORAGE_KEY = 'theme'

function readInitial(): boolean {
  // #ifdef H5
  try {
    const saved = localStorage.getItem(STORAGE_KEY)
    if (saved === 'dark') return true
    if (saved === 'light') return false
    return window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false
  } catch {
    return false
  }
  // #endif
  // #ifndef H5
  try {
    return uni.getStorageSync(STORAGE_KEY) === 'dark'
  } catch {
    return false
  }
  // #endif
}

export const isDark = ref(readInitial())

// #ifdef APP-PLUS
const DARK_JS =
  "document.documentElement.setAttribute('data-theme','dark');document.documentElement.classList.add('dark')"
const LIGHT_JS =
  "document.documentElement.removeAttribute('data-theme');document.documentElement.classList.remove('dark')"

type MaybeWebview = {
  evalJS?: (js: string) => void
  addEventListener?: (name: string, cb: () => void, capture?: boolean) => void
} | null

/** 把当前主题写进指定页面窗口的视图层 */
function injectTheme(webview: MaybeWebview) {
  if (!webview || typeof webview.evalJS !== 'function') return
  try {
    webview.evalJS(isDark.value ? DARK_JS : LIGHT_JS)
  } catch {
    // 窗口尚未就绪，由重试或 loaded 事件兜底
  }
}

/** 同步所有已打开的页面窗口 */
function injectAll() {
  try {
    const all = (plus as unknown as { webview: { all: () => MaybeWebview[] } }).webview.all()
    all.forEach((webview) => injectTheme(webview))
  } catch {
    // plus 未就绪时忽略，页面创建后由 newWebview / 导航钩子兜底
  }
}

/** 原生导航栏（标题、状态栏、返回按钮）跟随主题 */
function syncNavBar() {
  try {
    uni.setNavigationBarColor({
      frontColor: isDark.value ? '#ffffff' : '#000000',
      backgroundColor: isDark.value ? '#131313' : '#ffffff',
      animation: { duration: 200, timingFunc: 'easeIn' },
    })
  } catch {
    // 自定义导航栏页面无效，忽略
  }
}

/** 当前页面的视图层 webview */
function currentWebview(): MaybeWebview {
  try {
    const pages = getCurrentPages()
    const page = pages[pages.length - 1] as unknown as { $getAppWebview?: () => MaybeWebview }
    return page?.$getAppWebview?.() || null
  } catch {
    return null
  }
}

/** 当前页面同步主题：视图层样式 + 原生导航栏 */
function syncCurrentPage() {
  injectTheme(currentWebview())
  syncNavBar()
}

/** 新页面 webview 加载需要时间，多次重试保证最终生效 */
function syncCurrentPageWithRetry() {
  ;[0, 120, 350, 700].forEach((delay) => setTimeout(syncCurrentPage, delay))
}
// #endif

/**
 * App 端初始化：监听新窗口创建、页面跳转并注入主题。
 * 每个页面是独立 webview，新建窗口加载完成后必须重新注入，否则会回落到浅色。
 */
export function initAppTheme(): void {
  // #ifdef APP-PLUS
  try {
    const globalEvent = (plus as unknown as {
      globalEvent: { addEventListener: (name: string, cb: (e: unknown) => void) => void }
    }).globalEvent
    globalEvent.addEventListener('newWebview', (event) => {
      const webview = (event as { webview?: MaybeWebview }).webview
      if (!webview) return
      webview.addEventListener?.('loaded', () => injectTheme(webview), false)
      injectTheme(webview)
    })
  } catch {
    // 非 App 视图或 plus 尚未就绪
  }

  // 页面跳转（含返回、tab 切换）后重新注入，避免新页面回落到浅色/浅色导航栏
  const navApis = ['navigateTo', 'redirectTo', 'switchTab', 'reLaunch', 'navigateBack']
  navApis.forEach((api) => {
    uni.addInterceptor(api, {
      success: () => {
        syncCurrentPageWithRetry()
      },
    })
  })

  injectAll()
  syncCurrentPageWithRetry()
  // #endif
}

watch(
  isDark,
  (dark) => {
    // #ifdef H5
    const root = document.documentElement
    if (dark) {
      root.dataset.theme = 'dark'
      root.classList.add('dark')
    } else {
      delete root.dataset.theme
      root.classList.remove('dark')
    }
    try {
      localStorage.setItem(STORAGE_KEY, dark ? 'dark' : 'light')
    } catch {
      // 隐私模式下 localStorage 可能不可用，忽略即可
    }
    // #endif
    // #ifndef H5
    try {
      uni.setStorageSync(STORAGE_KEY, dark ? 'dark' : 'light')
    } catch {
      // 忽略存储异常
    }
    // #endif
    // #ifdef APP-PLUS
    injectAll()
    syncCurrentPageWithRetry()
    // #endif
  },
  { immediate: true },
)

export function toggleTheme(): void {
  isDark.value = !isDark.value
}

export function setTheme(dark: boolean): void {
  isDark.value = dark
}
