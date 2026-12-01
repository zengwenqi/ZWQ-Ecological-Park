import { createClient } from '@/core/http/client'
import { env } from '@/core/env'
import { createStorage } from '@/core/storage'
import { rsaEncrypt } from '@/core/crypto/rsa'

export interface SsoUser {
  id: string
  username: string
  nickname: string
  email: string
  avatarUrl: string
  role: string
  createdAt: string | null
  lastLoginAt: string | null
}

export interface SsoSession {
  loggedIn: boolean
  user?: SsoUser
  loginAt?: string
}

export interface PublicKey {
  algorithm: string
  prefix: string
  publicKey: string
}

const storage = createStorage('sso')
const COOKIE_KEY = 'cookie'
const PUBLIC_KEY_KEY = 'publicKey'

function readJar(): Record<string, string> {
  return storage.get<Record<string, string>>(COOKIE_KEY) || {}
}

function writeJar(jar: Record<string, string>) {
  if (!Object.keys(jar).length) {
    storage.remove(COOKIE_KEY)
    return
  }
  storage.set(COOKIE_KEY, jar)
}

/** App 端 uni.request 不自动保存 Cookie，这里手动拼回带 */
export function cookieHeader() {
  return Object.entries(readJar())
    .map(([name, value]) => `${name}=${value}`)
    .join('; ')
}

export function clearCookie() {
  storage.remove(COOKIE_KEY)
}

/** 解析 Set-Cookie：合并进本地 Cookie 罐，Max-Age=0 视为删除 */
function persistSetCookie(header: Record<string, string>, cookies?: string[]) {
  const raw = header['set-cookie'] || header['Set-Cookie']
  const list: string[] = cookies && cookies.length
    ? cookies
    : typeof raw === 'string'
      ? [raw]
      : Array.isArray(raw)
        ? raw
        : []
  if (!list.length) return

  const jar = readJar()
  list.forEach((item) => {
    const pair = item.split(';')[0] || ''
    const at = pair.indexOf('=')
    if (at <= 0) return
    const name = pair.slice(0, at).trim()
    const value = pair.slice(at + 1).trim()
    if (value === '' || /max-age\s*=\s*0/i.test(item)) {
      delete jar[name]
    } else {
      jar[name] = value
    }
  })
  writeJar(jar)
}

/** H5 预览用 withCredentials，App 端走手动 Cookie，二者互不影响 */
const http = createClient({
  baseURL: env.ssoBase,
  unwrap: 'none',
  withCredentials: true,
  cookie: cookieHeader,
  onHeaders: persistSetCookie,
})

export async function getPublicKey(): Promise<PublicKey> {
  const cached = storage.get<PublicKey>(PUBLIC_KEY_KEY)
  if (cached?.publicKey) return cached
  const key = await http.get<PublicKey>('/api/auth/public-key')
  storage.set(PUBLIC_KEY_KEY, key)
  return key
}

export async function fetchSession() {
  return http.get<SsoSession>('/api/auth/session')
}

export async function login(account: string, password: string, remember: boolean) {
  const key = await getPublicKey()
  return http.post<{ loggedIn: boolean; user: SsoUser }>('/api/auth/login', {
    account,
    password: rsaEncrypt(password, key.publicKey),
    remember,
  })
}

export async function logout() {
  try {
    await http.post('/api/auth/logout', {})
  } finally {
    clearCookie()
  }
}
