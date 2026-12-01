import { computed, reactive } from 'vue';
import { api } from './api';

export interface User {
  id: string;
  username: string;
  nickname: string;
  email: string;
  avatarUrl: string;
  role: string;
  createdAt?: string;
  lastLoginAt?: string;
}

export interface AppInfo {
  clientId: string;
  name: string;
  homepage: string;
  description: string;
  covered?: boolean;
}

export interface PendingInfo {
  requestId: string;
  client: {
    clientId: string;
    name: string;
    homepage: string;
    description: string;
    initial: string;
    host: string;
    /** true 管理员授权制；false 用户自助确认制 */
    requireGrant: boolean;
  };
  scopes: { key: string; label: string; detail: string }[];
  redirectHost: string;
  loggedIn: boolean;
  user?: User;
  /** 当前账号是否可以继续授权流程（管理员站点需已开通；自助站点恒为 true） */
  authorized?: boolean;
  /** 是否已有访问记录（管理员开通或用户自助确认） */
  granted?: boolean;
  consented?: boolean;
  loginHint?: string;
}

export interface GrantItem {
  clientId: string;
  name: string;
  homepage: string;
  description: string;
  scopes: string;
  grantedBy?: string;
  note?: string;
  createdAt: string;
  lastUsedAt: string;
}

export interface DeviceItem {
  id: string;
  device: string;
  loginAt: number;
  current: boolean;
  rememberMe: boolean;
}

/** 当前 SSO 会话的授权码视图：code 是 sid 的单向派生短码，不能当作凭据使用 */
export interface CredentialView {
  code: string;
  device: string;
  issuedAt: number;
  expiresAt: number;
  ttlSeconds: number;
  rememberMe: boolean;
}

export interface CredentialPayload {
  credential: CredentialView;
  grants: GrantItem[];
  grantCount: number;
}

export const session = reactive({
  loading: true,
  loggedIn: false,
  user: null as User | null,
  loginAt: 0
});

export const displayName = computed(() => session.user?.nickname || session.user?.username || '');

export async function loadSession(force = false): Promise<boolean> {
  if (!force && !session.loading) return session.loggedIn;
  try {
    const data = await api<{ loggedIn: boolean; user?: User; loginAt?: number }>('/api/auth/session');
    session.loggedIn = Boolean(data.loggedIn);
    session.user = data.user ?? null;
    session.loginAt = data.loginAt ?? 0;
  } catch {
    session.loggedIn = false;
    session.user = null;
  } finally {
    session.loading = false;
  }
  return session.loggedIn;
}

export function applyUser(user: User) {
  session.user = user;
  session.loggedIn = true;
  session.loading = false;
}

export async function logout(): Promise<void> {
  try {
    await api('/api/auth/logout', { method: 'POST' });
  } finally {
    session.loggedIn = false;
    session.user = null;
    session.loginAt = 0;
  }
}

export function formatDate(epochSeconds?: number): string {
  if (!epochSeconds) return '—';
  const date = new Date(epochSeconds * 1000);
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(
    date.getMinutes()
  )}`;
}

export function formatIso(value?: string): string {
  if (!value) return '—';
  const date = new Date(value.endsWith('Z') ? value : `${value}Z`);
  if (Number.isNaN(date.getTime())) return '—';
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(
    date.getMinutes()
  )}`;
}

export function relativeTime(iso?: string): string {
  if (!iso) return '刚刚';
  const date = new Date(iso.endsWith('Z') ? iso : `${iso}Z`);
  const diff = Date.now() - date.getTime();
  if (Number.isNaN(diff) || diff < 0) return '刚刚';
  const minutes = Math.floor(diff / 60000);
  if (minutes < 1) return '刚刚';
  if (minutes < 60) return `${minutes} 分钟前`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} 小时前`;
  const days = Math.floor(hours / 24);
  if (days < 30) return `${days} 天前`;
  return formatIso(iso);
}

function pad(value: number): string {
  return value < 10 ? `0${value}` : String(value);
}
