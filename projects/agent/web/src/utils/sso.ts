import { getSsoStatus, ssoLoginHref } from '@/api/modules/auth'
import { getDeviceId } from '@/utils/device'

/** 标记本次标签页会话已尝试过静默探测，避免 SSO 无会话时反复跳转 */
const SILENT_FLAG = 'ah.sso-silent-attempted'

let enabledCache: Promise<boolean> | null = null

function ssoEnabled(): Promise<boolean> {
  if (!enabledCache) {
    enabledCache = getSsoStatus()
      .then((status) => status.enabled)
      .catch(() => false)
  }
  return enabledCache
}

/**
 * 单点进入：若身份中心已有会话，直接静默换码完成登录，不再停在登录页。
 * 只有首次访问未登录页面时尝试一次，失败后回到登录页由用户手动选择。
 */
export async function trySilentSso(redirect: string): Promise<boolean> {
  if (sessionStorage.getItem(SILENT_FLAG) === '1') {
    return false
  }
  if (!(await ssoEnabled())) {
    return false
  }
  sessionStorage.setItem(SILENT_FLAG, '1')
  window.location.assign(ssoLoginHref(redirect, getDeviceId(), true))
  return true
}

/** 登录成功后清除标记，退出登录时也清除，保证下次单点进入还能自动探测 */
export function clearSilentSsoFlag(): void {
  sessionStorage.removeItem(SILENT_FLAG)
}

/** 用户主动退出后标记本次标签页不再自动静默登录，避免刚退出又被单点拉回 */
export function skipSilentSso(): void {
  sessionStorage.setItem(SILENT_FLAG, '1')
}
