import { computed, ref } from 'vue';
import { API_BASE } from './api';
import { rsaEncrypt } from './crypto';

export interface UserView {
  id: number;
  username: string;
  nickname: string;
  avatarUrl: string;
  role: string;
  admin: boolean;
}

export interface AuthTokenView {
  accessToken: string | null;
  refreshToken: string | null;
  expiresIn: number;
  user: UserView | null;
  challengeId: string | null;
  maskedEmail: string | null;
}

export interface LoginOutcome {
  challengeId?: string;
  maskedEmail?: string;
}

const ACCESS_KEY = 'blog_access';
const REFRESH_KEY = 'blog_refresh';

// 模块级单例：站内所有 island 共享同一份登录态
export const access = ref('');
export const refreshToken = ref('');
export const user = ref<UserView | null>(null);
export const booting = ref(true);
export const loggedIn = computed(() => user.value !== null);

let booted = false;
let refreshPromise: Promise<void> | null = null;

export function message(e: unknown, fallback: string) {
  return e instanceof Error && e.message ? e.message : fallback;
}

function readStorage() {
  if (typeof localStorage === 'undefined') return;
  access.value = localStorage.getItem(ACCESS_KEY) ?? '';
  refreshToken.value = localStorage.getItem(REFRESH_KEY) ?? '';
}

function persist() {
  if (typeof localStorage === 'undefined') return;
  if (access.value) localStorage.setItem(ACCESS_KEY, access.value);
  else localStorage.removeItem(ACCESS_KEY);
  if (refreshToken.value) localStorage.setItem(REFRESH_KEY, refreshToken.value);
  else localStorage.removeItem(REFRESH_KEY);
}

export function clearAuth() {
  access.value = '';
  refreshToken.value = '';
  user.value = null;
  persist();
}

function applyTokens(data: AuthTokenView) {
  if (data.accessToken) access.value = data.accessToken;
  if (data.refreshToken) refreshToken.value = data.refreshToken;
  if (data.user) user.value = data.user;
  persist();
}

async function doRefresh() {
  if (!refreshToken.value) {
    throw new Error('登录已过期，请重新登录');
  }
  const res = await fetch(`${API_BASE}/blog/v1/auth/refresh`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ refreshToken: refreshToken.value })
  });
  const body = await res.json().catch(() => ({}));
  if (!res.ok || body.code !== 0) {
    throw new Error(body.message || '续期失败，请重新登录');
  }
  applyTokens(body.data as AuthTokenView);
}

/** 同一时刻只允许一个续期请求，避免并发轮换互踢 */
export async function refreshSession(): Promise<void> {
  if (!refreshPromise) {
    refreshPromise = doRefresh().finally(() => {
      refreshPromise = null;
    });
  }
  await refreshPromise;
}

/** 统一的带鉴权请求：401 时单飞续期并重试一次 */
export async function call<T = unknown>(path: string, init: RequestInit = {}, retry = true): Promise<T> {
  const isForm = typeof FormData !== 'undefined' && init.body instanceof FormData;
  const res = await fetch(`${API_BASE}${path}`, {
    ...init,
    headers: {
      ...(isForm ? {} : { 'Content-Type': 'application/json' }),
      ...(access.value ? { Authorization: `Bearer ${access.value}` } : {}),
      ...(init.headers ?? {})
    }
  });
  const body = await res.json().catch(() => ({}));
  if (res.status === 401) {
    if (retry && refreshToken.value) {
      try {
        await refreshSession();
      } catch (e) {
        clearAuth();
        throw new Error(message(e, '登录已过期，请重新登录'));
      }
      return call<T>(path, init, false);
    }
    clearAuth();
    throw new Error(body.message || '登录已过期，请重新登录');
  }
  if (!res.ok || body.code !== 0) {
    throw new Error(body.message || '请求失败');
  }
  return body.data as T;
}

/** 首次进入时恢复登录态；重复调用直接复用结果 */
export async function bootstrap() {
  if (booted) {
    booting.value = false;
    return;
  }
  booted = true;
  readStorage();

  // 本地没有令牌时先做一次单点探测：身份中心有会话就直接登录，没有就静默放弃（游客浏览）
  if (!access.value && !refreshToken.value) {
    const mode = await ssoEntryMode();
    if (mode) {
      startSso(nextPath(), mode === 'silent');
      return;
    }
  }

  try {
    if (access.value) {
      user.value = await call<UserView>('/blog/v1/auth/me');
    } else if (refreshToken.value) {
      await refreshSession();
      user.value = await call<UserView>('/blog/v1/auth/me');
    }
  } catch {
    clearAuth();
  }
  booting.value = false;
}

const PROBE_KEY = 'blog_sso_probe';

function probeBlocked() {
  try {
    return sessionStorage.getItem(PROBE_KEY) === 'off';
  } catch {
    return true;
  }
}

function blockProbe() {
  try {
    sessionStorage.setItem(PROBE_KEY, 'off');
  } catch {
    /* 隐私模式下忽略 */
  }
}

function allowProbe() {
  try {
    sessionStorage.removeItem(PROBE_KEY);
  } catch {
    /* ignore */
  }
}

/** 去掉 sso 控制参数后的当前地址，用于登录后原路返回 */
function nextPath() {
  const url = new URL(location.href);
  url.searchParams.delete('sso');
  const qs = url.searchParams.toString();
  return url.pathname + (qs ? `?${qs}` : '');
}

async function ssoEntryMode(): Promise<'silent' | 'auto' | null> {
  if (location.pathname.startsWith('/auth/callback')) return null;
  const params = new URLSearchParams(location.search);
  const mode = params.get('sso');
  if (mode === 'off') {
    blockProbe();
    // 顺手把控制参数从地址栏抹掉，避免被复制分享
    params.delete('sso');
    const qs = params.toString();
    history.replaceState(null, '', location.pathname + (qs ? `?${qs}` : ''));
    return null;
  }
  await loadSsoStatus();
  if (!ssoEnabled.value) return null;
  // 从身份中心节点进来：走完整授权，首次也能一并确认授权
  if (mode === 'auto') return 'auto';
  if (probeBlocked()) return null;
  return 'silent';
}


export async function login(account: string, password: string): Promise<LoginOutcome> {
  const cipher = await rsaEncrypt(password);
  const data = await call<AuthTokenView>(
    '/blog/v1/auth/login',
    { method: 'POST', body: JSON.stringify({ account, password: cipher, rememberMe: true }) },
    false
  );
  if (data.challengeId) {
    return { challengeId: data.challengeId, maskedEmail: data.maskedEmail ?? undefined };
  }
  applyTokens(data);
  return {};
}

export async function verifyLogin(challengeId: string, code: string): Promise<void> {
  const data = await call<AuthTokenView>(
    '/blog/v1/auth/login/verify',
    { method: 'POST', body: JSON.stringify({ challengeId, code }) },
    false
  );
  if (data.challengeId) {
    throw new Error('验证码校验未完成，请重试');
  }
  applyTokens(data);
}

export async function register(
  username: string,
  email: string,
  password: string,
  nickname: string
): Promise<UserView> {
  const cipher = await rsaEncrypt(password);
  const created = await call<UserView>(
    '/blog/v1/auth/register',
    { method: 'POST', body: JSON.stringify({ username, email, password: cipher, nickname }) },
    false
  );
  // 注册后直接登录，省去用户再输一次密码
  await login(username, password);
  return created;
}

export function logout() {
  clearAuth();
}

/** 统一登录是否启用；后端关闭时页面回退到本站账号密码 */
export const ssoEnabled = ref(true);
/** 身份中心地址，用于「去身份中心管理账号」这类外链 */
export const ssoIssuer = ref('');

export async function loadSsoStatus() {
  try {
    const data = await call<{ enabled: boolean; issuer?: string }>('/blog/v1/auth/oidc/status', {}, false);
    ssoEnabled.value = Boolean(data.enabled);
    ssoIssuer.value = data.issuer ?? '';
  } catch {
    ssoEnabled.value = false;
  }
}

/** 跳转统一身份：只带站内路径，登录后原路返回；silent=true 时用 prompt=none 静默探测 */
export function startSso(redirect = '/', silent = false) {
  const next = redirect.startsWith('/') ? redirect : '/';
  if (silent) blockProbe();
  const query = `redirect=${encodeURIComponent(next)}${silent ? '&silent=1' : ''}`;
  const url = `${API_BASE}/blog/v1/auth/oidc/login?${query}`;
  if (silent) location.replace(url);
  else location.href = url;
}

/** 用一次性 ticket 换站内令牌，票据用后即焚 */
export async function exchangeSsoTicket(ticket: string) {
  const data = await call<AuthTokenView>(
    '/blog/v1/auth/oidc/exchange',
    { method: 'POST', body: JSON.stringify({ ticket }) },
    false
  );
  applyTokens(data);
  allowProbe();
}

/** 单点登出：清本地会话，并让身份中心结束 SSO 会话 */
export function logoutSso(redirect = '/') {
  clearAuth();
  blockProbe();
  location.href = `${API_BASE}/blog/v1/auth/oidc/logout?redirect=${encodeURIComponent(redirect)}`;
}
