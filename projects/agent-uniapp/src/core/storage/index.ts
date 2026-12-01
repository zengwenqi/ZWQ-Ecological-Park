/** uni storage 封装：每个模块传入自己的命名空间，key 不互相覆盖。 */

export function createStorage(namespace: string) {
  const prefix = `agenthub:${namespace}:`
  const key = (name: string) => `${prefix}${name}`

  return {
    get<T>(name: string): T | null {
      try {
        const value = uni.getStorageSync(key(name))
        return value === '' || value === undefined || value === null ? null : (value as T)
      } catch {
        return null
      }
    },
    set(name: string, value: unknown) {
      try {
        uni.setStorageSync(key(name), value)
      } catch {
        /* 存储失败不阻断业务流程 */
      }
    },
    remove(name: string) {
      try {
        uni.removeStorageSync(key(name))
      } catch {
        /* ignore */
      }
    },
    clear() {
      try {
        uni.getStorageInfoSync().keys
          .filter((item) => item.startsWith(prefix))
          .forEach((item) => uni.removeStorageSync(item))
      } catch {
        /* ignore */
      }
    },
  }
}

export type Storage = ReturnType<typeof createStorage>
