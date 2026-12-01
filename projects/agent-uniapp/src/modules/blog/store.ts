import { reactive } from 'vue'
import { listArticles, type ArticleSummary } from './api'
import { errorText } from '@/core/http/client'
import { registerSession, sessionOf } from '@/core/session'
import { routes } from '@/core/routes'
import * as api from './api'

interface BlogState {
  articles: ArticleSummary[]
  loading: boolean
  loaded: boolean
  error: string
}

export const blogState = reactive<BlogState>({ articles: [], loading: false, loaded: false, error: '' })

let inflight: Promise<void> | null = null

function sortByDate(list: ArticleSummary[]) {
  return [...list].sort((a, b) => {
    const ta = new Date(a.publishedAt || a.createdAt || 0).getTime()
    const tb = new Date(b.publishedAt || b.createdAt || 0).getTime()
    return tb - ta
  })
}

export async function loadArticles(force = false) {
  if (blogState.loaded && !force) return
  if (inflight) return inflight

  blogState.loading = true
  blogState.error = ''
  inflight = (async () => {
    try {
      const page = await listArticles(1, 50)
      blogState.articles = sortByDate(page.items || [])
      blogState.loaded = true
    } catch (error) {
      blogState.error = errorText(error)
    } finally {
      blogState.loading = false
      inflight = null
    }
  })()
  return inflight
}

export function findArticle(slug: string) {
  return blogState.articles.find((item) => item.slug === slug) || null
}

export function allTags() {
  const counter = new Map<string, number>()
  blogState.articles.forEach((article) => {
    ;(article.tags || []).forEach((tag) => {
      counter.set(tag, (counter.get(tag) || 0) + 1)
    })
  })
  return [...counter.entries()]
    .map(([name, count]) => ({ name, count }))
    .sort((a, b) => b.count - a.count || a.name.localeCompare(b.name))
}

export function articlesByTag(tag: string) {
  return blogState.articles.filter((article) => (article.tags || []).includes(tag))
}

export interface ArchiveGroup {
  key: string
  label: string
  items: ArticleSummary[]
}

export function archiveGroups() {
  const groups = new Map<string, ArchiveGroup>()
  blogState.articles.forEach((article) => {
    const date = new Date(article.publishedAt || article.createdAt || 0)
    const key = `${date.getFullYear()}-${date.getMonth() + 1}`
    const label = `${date.getFullYear()} 年 ${date.getMonth() + 1} 月`
    const group = groups.get(key) || { key, label, items: [] }
    group.items.push(article)
    groups.set(key, group)
  })
  return [...groups.values()].sort((a, b) => b.key.localeCompare(a.key))
}

export function articleLink(slug: string) {
  return `/modules/blog/pages/post?slug=${encodeURIComponent(slug)}`
}

/* ---------- 登录态 ---------- */

interface BlogAuthState {
  user: api.BlogUser | null
  checking: boolean
}

export const blogAuth = reactive<BlogAuthState>({ user: api.currentUser(), checking: false })

function syncUser() {
  blogAuth.user = api.currentUser()
  return !!blogAuth.user
}

/** 只读缓存判断，真正需要接口时用 ensureSession */
export function hasSession() {
  return !!api.currentUser()
}

function isH5() {
  try {
    return uni.getSystemInfoSync().uniPlatform === 'web'
  } catch {
    return false
  }
}

/**
 * 确保拿到博客令牌：优先本地令牌，其次用统一身份 Cookie 静默换票。
 * App 不提供博客独立登录，统一身份没登录时返回 false。
 */
export async function ensureSession(): Promise<boolean> {
  if (syncUser()) return true
  // H5 的 SSO Cookie 由浏览器托管、脚本读不到，交给同源代理自动携带；其他端必须手动回带
  if (!sessionOf('sso')?.token() && !isH5()) return false

  blogAuth.checking = true
  try {
    await api.exchangeSsoSession()
    return syncUser()
  } catch {
    return false
  } finally {
    blogAuth.checking = false
  }
}

/**
 * 需要登录的操作统一走这里：已登录返回 true；否则提示并跳到统一身份登录页。
 */
export function requireLogin(tip = '请先登录'): boolean {
  if (syncUser()) return true
  uni.showToast({ title: tip, icon: 'none' })
  setTimeout(() => uni.navigateTo({ url: routes.sso.login }), 400)
  return false
}

export function logout() {
  api.clearSession()
  blogAuth.user = null
}

registerSession({
  id: 'blog',
  token: () => api.accessToken(),
  clear: () => {
    api.clearSession()
    blogAuth.user = null
  },
})
