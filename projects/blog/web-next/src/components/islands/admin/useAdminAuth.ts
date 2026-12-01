/**
 * 管理台登录态：与站点统一身份（lib/auth）共用同一份 Agent 会话。
 * 普通用户也能登录站点，但只有 role=admin 的账号能看到管理台内容；
 * 本地开启 blog.admin.dev-bypass 时无需登录即可进入（免审核模式）。
 */
import { computed, ref } from 'vue';
import {
  access,
  booting,
  bootstrap as bootstrapUser,
  call,
  clearAuth,
  loggedIn,
  message,
  refreshSession,
  user
} from '@/lib/auth';
import { API_BASE } from '@/lib/api';

export { access, booting, call, clearAuth, loggedIn, message, refreshSession, user, API_BASE };

export interface AdminSession {
  username: string;
  role: string;
  expiresAt: string;
}

export const devMode = ref(false);

/** 管理台身份：免审核模式或已登录的 admin 账号 */
export const admin = computed<AdminSession | null>(() => {
  if (devMode.value) {
    return { username: '开发模式', role: 'admin', expiresAt: '' };
  }
  const current = user.value;
  if (!current || !current.admin) return null;
  return {
    username: current.nickname || current.username,
    role: current.role || 'admin',
    expiresAt: ''
  };
});

export const authed = computed(() => admin.value !== null);

/** 后端开启 dev-bypass 时，不带令牌也能拿到会话 */
export async function probeDevMode(): Promise<AdminSession | null> {
  try {
    const res = await fetch(`${API_BASE}/blog/v1/admin/session`, { method: 'POST' });
    if (!res.ok) return null;
    const body = await res.json().catch(() => ({}));
    if (body.code !== 0 || !body.data) return null;
    return body.data as AdminSession;
  } catch {
    return null;
  }
}

export function logout() {
  // 管理台退出同样走单点登出，避免 SSO 会话残留
  clearAuth();
  location.href = `${API_BASE}/blog/v1/auth/oidc/logout?redirect=%2F`;
}

/** 首次进入：先探测免审核，再恢复站点登录态 */
export async function bootstrap() {
  const devSession = await probeDevMode();
  devMode.value = devSession !== null;
  await bootstrapUser();
}
