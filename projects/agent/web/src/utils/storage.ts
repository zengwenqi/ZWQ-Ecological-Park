const PREFIX = 'agenthub.'

function withPrefix(key: string): string {
  return `${PREFIX}${key}`
}

function read(storage: Storage, key: string): string | null {
  try {
    return storage.getItem(withPrefix(key))
  } catch {
    return null
  }
}

function write(storage: Storage, key: string, value: string): void {
  try {
    storage.setItem(withPrefix(key), value)
  } catch {
    // 存储不可用（隐私模式、配额满）时静默失败，调用方按缺省值处理
  }
}

function remove(storage: Storage, key: string): void {
  try {
    storage.removeItem(withPrefix(key))
  } catch {
    // ignore
  }
}

function readJson<T>(storage: Storage, key: string, fallback: T): T {
  const raw = read(storage, key)
  if (raw === null) {
    return fallback
  }
  try {
    return JSON.parse(raw) as T
  } catch {
    return fallback
  }
}

function writeJson(storage: Storage, key: string, value: unknown): void {
  try {
    write(storage, key, JSON.stringify(value))
  } catch {
    // 循环引用等序列化失败时忽略
  }
}

export const localStore = {
  get: (key: string) => read(localStorage, key),
  set: (key: string, value: string) => write(localStorage, key, value),
  remove: (key: string) => remove(localStorage, key),
  getJson: <T>(key: string, fallback: T) => readJson(localStorage, key, fallback),
  setJson: (key: string, value: unknown) => writeJson(localStorage, key, value),
}

export const sessionStore = {
  get: (key: string) => read(sessionStorage, key),
  set: (key: string, value: string) => write(sessionStorage, key, value),
  remove: (key: string) => remove(sessionStorage, key),
  getJson: <T>(key: string, fallback: T) => readJson(sessionStorage, key, fallback),
  setJson: (key: string, value: unknown) => writeJson(sessionStorage, key, value),
}
