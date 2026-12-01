/**
 * 会话注册表：各模块把自己的会话读写器注册进来，互不共享对象。
 * 只做「按模块取会话」的登记，不提供统一当前用户，避免模块间强耦合。
 */

export interface SessionEntry {
  /** 模块标识，与 module.id 一致 */
  id: string
  /** 读取当前会话标识，未登录返回空串 */
  token: () => string
  /** 清除会话（退出登录） */
  clear: () => void
}

const registry = new Map<string, SessionEntry>()

export function registerSession(entry: SessionEntry) {
  registry.set(entry.id, entry)
}

export function sessionOf(id: string): SessionEntry | undefined {
  return registry.get(id)
}

/** 标记某模块是否已登录，供「我的」页展示状态，不暴露具体凭证 */
export function isLoggedIn(id: string): boolean {
  return !!registry.get(id)?.token()
}

export function clearAllSessions() {
  registry.forEach((entry) => entry.clear())
}
