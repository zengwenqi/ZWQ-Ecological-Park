/**
 * 匿名访客标识：博客的评论、点赞、打卡、弹幕、发动态都按这个 ID 归属。
 * 与登录态无关，卸载重装前保持不变。
 */
import { createStorage } from './storage'

const storage = createStorage('visitor')
const KEY = 'id'

function createId() {
  const random = Math.random().toString(36).slice(2, 10)
  return `v${Date.now().toString(36)}${random}`
}

export function visitorId() {
  const cached = storage.get<string>(KEY)
  if (cached) return cached
  const created = createId()
  storage.set(KEY, created)
  return created
}
