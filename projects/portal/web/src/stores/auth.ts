import { reactive } from 'vue';
import { ApiError, apiGet, apiUrl } from '@/api/client';
import type { AuthMe, AuthUser } from '@/api/types';

interface AuthState {
  /** 身份接入是否可用；后端 404/501/503 时登录入口自动禁用 */
  enabled: boolean;
  authenticated: boolean;
  user: AuthUser | null;
  loading: boolean;
}

export const authState = reactive<AuthState>({
  enabled: true,
  authenticated: false,
  user: null,
  loading: true
});

export async function loadAuth(): Promise<void> {
  try {
    const me = await apiGet<AuthMe>('/auth/me');
    authState.enabled = true;
    authState.authenticated = me.authenticated;
    authState.user = me.user;
  } catch (error) {
    authState.authenticated = false;
    authState.user = null;
    if (
      error instanceof ApiError &&
      (error.status === 404 || error.status === 501 || error.status === 503)
    ) {
      authState.enabled = false;
    }
  } finally {
    authState.loading = false;
  }
}

function currentPath(): string {
  return `${window.location.pathname}${window.location.search}`;
}

export function loginHref(redirect = currentPath()): string {
  return apiUrl(`/auth/oidc/login?redirect=${encodeURIComponent(redirect)}`);
}

export function logoutHref(): string {
  return apiUrl(`/auth/logout?redirect=${encodeURIComponent('/')}`);
}
