import { API_BASE_URL, del, get, patch, post, put, upload } from '@/api/http'
import type { ChatMode, User } from '@/types/domain'

export interface LoginPayload {
  account: string
  password: string
  rememberMe?: boolean
  /** 浏览器端稳定设备标识：登录设备信任风控的锚点 */
  deviceId?: string
}

export interface LoginResult {
  accessToken: string
  refreshToken: string
  expiresIn: number
  user: User
  /** 非空表示新设备需邮箱验证码挑战：此时尚未签发令牌，前端跳转验证码输入 */
  challengeId?: string | null
  maskedEmail?: string | null
}

export interface VerifyLoginPayload {
  challengeId: string
  code: string
}

export interface RefreshResult {
  accessToken: string
  refreshToken: string
  expiresIn: number
}

export interface TrustedDevice {
  id: string
  deviceId: string
  deviceName: string
  lastIp: string
  lastRegion: string
  trustedAt: number | null
  lastLoginAt: number | null
  expiresAt: number | null
}

export interface RegisterPayload {
  username: string
  email: string
  password: string
  nickname: string
}

export interface UpdateProfilePayload {
  nickname?: string
  avatarUrl?: string
}

export interface ChangePasswordPayload {
  oldPassword: string
  newPassword: string
}

export interface UserPreferences {
  memoryEnabled?: boolean
  theme?: 'light' | 'dark'
  defaultMode?: ChatMode
  defaultKbIds?: string[]
}

const publicOptions = { skipAuthRefresh: true, withAuth: false }

export function login(payload: LoginPayload): Promise<LoginResult> {
  return post<LoginResult>('/auth/login', payload, publicOptions)
}

/** 新设备挑战：校验邮箱验证码，通过后签发令牌并信任该设备 */
export function verifyLogin(payload: VerifyLoginPayload): Promise<LoginResult> {
  return post<LoginResult>('/auth/login/verify', payload, publicOptions)
}

/** 本人信任设备列表（登录设备管理） */
export function listTrustedDevices(): Promise<TrustedDevice[]> {
  return get<TrustedDevice[]>('/auth/devices')
}

/** 撤销单台信任设备：该设备下次登录需重新通过邮箱验证 */
export function revokeTrustedDevice(id: string): Promise<void> {
  return del<void>(`/auth/devices/${id}`)
}

/** 撤销全部信任设备 */
export function revokeAllTrustedDevices(): Promise<void> {
  return del<void>('/auth/devices')
}

export function refresh(refreshToken: string): Promise<RefreshResult> {
  return post<RefreshResult>('/auth/refresh', { refreshToken }, publicOptions)
}

export function logout(refreshToken?: string): Promise<void> {
  return post<void>(
    '/auth/logout',
    refreshToken ? { refreshToken } : undefined,
    { skipAuthRefresh: true },
  )
}

export function register(payload: RegisterPayload): Promise<User> {
  return post<User>('/auth/register', payload, publicOptions)
}

export interface SsoStatus {
  enabled: boolean
  issuer: string
}

/** 统一身份是否可用：不可用时登录页隐藏入口，不影响账号密码登录 */
export function getSsoStatus(): Promise<SsoStatus> {
  return get<SsoStatus>('/auth/oidc/status', publicOptions)
}

/**
 * 统一身份登录是浏览器整页跳转，不能走 axios。
 * 回调地址由后端注册，前端只带站内回跳路径与设备标识。
 */
export function ssoLoginHref(redirect: string, deviceId?: string, silent = false): string {
  const params = new URLSearchParams({ redirect })
  if (deviceId) {
    params.set('deviceId', deviceId)
  }
  if (silent) {
    params.set('silent', '1')
  }
  return `${API_BASE_URL}/auth/oidc/login?${params.toString()}`
}

/** 用回调带回的一次性 ticket 换取控制面令牌 */
export function exchangeSsoTicket(ticket: string): Promise<LoginResult> {
  return post<LoginResult>('/auth/oidc/exchange', { ticket }, publicOptions)
}

/** A-10：申请密码重置令牌，接口恒返回成功，避免枚举邮箱 */
export function forgotPassword(email: string): Promise<void> {
  return post<void>('/auth/forgot-password', { email }, publicOptions)
}

/** A-11：使用一次性令牌设置新密码 */
export function resetPassword(token: string, newPassword: string): Promise<void> {
  return post<void>('/auth/reset-password', { token, newPassword }, publicOptions)
}

export function me(): Promise<User> {
  return get<User>('/auth/me')
}

/** 前端敏感字段传输加密用的 RSA 公钥（PEM），公开接口 */
export function fetchPublicKey(): Promise<string> {
  return get<string>('/auth/public-key', publicOptions)
}

export function updateProfile(payload: UpdateProfilePayload): Promise<User> {
  return patch<User>('/users/me', payload)
}

/** 上传头像，成功后返回最新的用户资料 */
export function uploadAvatar(
  file: File,
  onProgress?: (percent: number) => void,
): Promise<User> {
  const form = new FormData()
  form.append('file', file)
  return upload<User>('/users/me/avatar', form, onProgress)
}

export function changePassword(payload: ChangePasswordPayload): Promise<void> {
  return put<void>('/users/me/password', payload)
}

export function getPreferences(): Promise<UserPreferences> {
  return get<UserPreferences>('/users/me/preferences')
}

export function updatePreferences(payload: UserPreferences): Promise<UserPreferences> {
  return put<UserPreferences>('/users/me/preferences', payload)
}
