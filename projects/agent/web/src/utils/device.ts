/**
 * 浏览器端稳定设备标识：用于登录设备信任风控（新设备判断、信任列表展示）。
 * 生成后持久保存在 localStorage，跨会话不变；隐私模式等无法持久化时退化为
 * sessionStorage / 内存标识，仅影响信任复用，不影响单次登录流程。
 */
const STORAGE_KEY = 'agenthub.deviceId'

export function getDeviceId(): string {
  const persisted = readStorage(localStorage) ?? readStorage(sessionStorage)
  if (persisted) {
    return persisted
  }
  const id = generateUuid()
  writeStorage(localStorage, id) || writeStorage(sessionStorage, id)
  return id
}

function readStorage(storage: Storage): string | null {
  try {
    const value = storage.getItem(STORAGE_KEY)
    if (value && value.length >= 8 && value.length <= 64) {
      return value
    }
  } catch {
    // 存储不可用（隐私模式、被禁用）
  }
  return null
}

function writeStorage(storage: Storage, value: string): boolean {
  try {
    storage.setItem(STORAGE_KEY, value)
    return true
  } catch {
    return false
  }
}

function generateUuid(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  const bytes = new Uint8Array(16)
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    crypto.getRandomValues(bytes)
  } else {
    for (let i = 0; i < 16; i += 1) {
      bytes[i] = Math.floor(Math.random() * 256)
    }
  }
  bytes[6] = (bytes[6] & 0x0f) | 0x40
  bytes[8] = (bytes[8] & 0x3f) | 0x80
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('')
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`
}
