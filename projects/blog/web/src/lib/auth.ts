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
