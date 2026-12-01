<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { adminApi } from '@/api/admin';
import { ApiError, apiUrl } from '@/api/client';
import type { AdminUser } from '@/api/types';
import DayNightSwitch from '@/components/DayNightSwitch.vue';
import AdminOverviewPanel from '@/components/admin/AdminOverviewPanel.vue';
import AdminSitePanel from '@/components/admin/AdminSitePanel.vue';
import AdminStoryPanel from '@/components/admin/AdminStoryPanel.vue';
import AdminProjectsPanel from '@/components/admin/AdminProjectsPanel.vue';
import AdminMediaPanel from '@/components/admin/AdminMediaPanel.vue';
import { authState, loginHref } from '@/stores/auth';
import { isDark } from '@/stores/theme';
import '@/styles/admin.css';

type Phase = 'checking' | 'guest' | 'ready';
type TabKey = 'overview' | 'site' | 'story' | 'projects' | 'media';

const TABS: { key: TabKey; label: string }[] = [
  { key: 'overview', label: '概览' },
  { key: 'site', label: '站点内容' },
  { key: 'story', label: '叙事编排' },
  { key: 'projects', label: '项目' },
  { key: 'media', label: '媒体库' }
];

const phase = ref<Phase>('checking');
const user = ref<AdminUser | null>(null);
const username = ref('');
const password = ref('');
const loginError = ref('');
const busy = ref(false);
const tab = ref<TabKey>('overview');

const displayName = computed(() => user.value?.nickname || user.value?.username || '管理员');
const isSsoAdmin = computed(() => (authState.user?.role ?? '').toLowerCase() === 'admin');
const ssoBlocked = computed(
  () => authState.enabled && authState.authenticated && !isSsoAdmin.value
);

onMounted(async () => {
  try {
    const me = await adminApi.me();
    user.value = me;
    phase.value = me.authenticated ? 'ready' : 'guest';
  } catch (error) {
    phase.value = 'guest';
    loginError.value = error instanceof Error ? error.message : '后台连接失败';
  }
});

async function login(): Promise<void> {
  if (busy.value) {
    return;
  }
  loginError.value = '';
  busy.value = true;
  try {
    const me = await adminApi.login(username.value.trim(), password.value);
    user.value = me;
    password.value = '';
    phase.value = me.authenticated ? 'ready' : 'guest';
  } catch (error) {
    loginError.value = error instanceof ApiError ? error.message : '登录失败，请稍后重试';
  } finally {
    busy.value = false;
  }
}

async function logout(): Promise<void> {
  const source = user.value?.source;
  try {
    await adminApi.logout();
  } catch {
    // 退出失败也清理本地界面状态，Cookie 会被后端清掉
  }
  if (source === 'sso') {
    // SSO 管理员同时退出统一身份，避免 /admin 又被自动登录
    window.location.href = apiUrl('/auth/logout');
    return;
  }
  user.value = null;
  phase.value = 'guest';
}
</script>

<template>
  <div class="admin-shell">
    <div v-if="phase === 'checking'" class="admin-gate">
      <p class="mono">ADMIN / CHECKING</p>
      <h1>正在确认后台登录状态</h1>
    </div>

    <div v-else-if="phase === 'guest'" class="admin-gate">
      <div class="theme-corner">
        <DayNightSwitch v-model="isDark" />
      </div>

      <form class="login-card" @submit.prevent="login">
        <p class="mono">AGENTHUB / ADMIN</p>
        <h1>后台管理</h1>
        <p class="admin-hint">
          维护站点文案、项目清单与媒体库。保存后直接写入数据目录，前台立即生效。
        </p>

        <template v-if="authState.enabled">
          <a class="admin-btn admin-btn-sso" :href="loginHref('/admin')">
            <span class="sso-mark" aria-hidden="true">SSO</span>
            使用统一身份登录
          </a>
          <p v-if="ssoBlocked" class="admin-hint tiny-note">
            当前统一身份账号不是管理员。把 SSO 里的 role 设为 admin 后，头像菜单会直接出现“管理后台”。
          </p>
          <p v-else class="admin-hint tiny-note">
            统一身份中 role = admin 的账号，登录后可从头像菜单直接进入后台。
          </p>
        </template>

        <div class="login-divider"><span>或使用后台账号</span></div>

        <label class="admin-field">
          <span>账号</span>
          <input
            v-model="username"
            class="admin-input"
            autocomplete="username"
            placeholder="admin"
            required
          />
        </label>

        <label class="admin-field">
          <span>密码</span>
          <input
            v-model="password"
            class="admin-input"
            type="password"
            autocomplete="current-password"
            placeholder="请输入后台密码"
            required
          />
        </label>

        <p v-if="loginError" class="admin-feedback err">{{ loginError }}</p>

        <div class="login-actions">
          <button type="submit" class="admin-btn admin-btn-primary" :disabled="busy">
            {{ busy ? '登录中…' : '登录' }}
          </button>
          <RouterLink to="/" class="admin-btn admin-btn-ghost">返回站点</RouterLink>
        </div>

        <p class="admin-hint tiny-note">
          本地账号来自 PORTAL_ADMIN_USERNAME / PORTAL_ADMIN_PASSWORD，部署时请修改。
        </p>
      </form>
    </div>

    <template v-else>
      <header class="admin-top">
        <div class="admin-top-inner">
          <div class="admin-brand">AgentHub <span>ADMIN</span></div>

          <nav class="admin-tabs" aria-label="后台导航">
            <button
              v-for="item in TABS"
              :key="item.key"
              type="button"
              class="admin-tab"
              :class="{ active: tab === item.key }"
              @click="tab = item.key"
            >
              {{ item.label }}
            </button>
          </nav>

          <div class="admin-top-actions">
            <DayNightSwitch v-model="isDark" />
            <span class="admin-user" :title="user?.source === 'sso' ? '来自统一身份' : '本地后台账号'">
              <img v-if="user?.avatar" :src="user.avatar" alt="" class="admin-avatar" />
              <span v-else class="admin-avatar admin-avatar-fallback" aria-hidden="true">
                {{ displayName.slice(0, 1) }}
              </span>
              <span class="admin-user-copy">
                <strong>{{ displayName }}</strong>
                <em>{{ user?.source === 'sso' ? '统一身份 · ADMIN' : '本地账号' }}</em>
              </span>
            </span>
            <RouterLink to="/" class="admin-btn admin-btn-ghost admin-btn-sm">查看站点</RouterLink>
            <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" @click="logout">
              退出
            </button>
          </div>
        </div>
      </header>

      <div class="admin-body">
        <AdminOverviewPanel v-if="tab === 'overview'" @navigate="tab = $event" />
        <AdminSitePanel v-else-if="tab === 'site'" />
        <AdminStoryPanel v-else-if="tab === 'story'" />
        <AdminProjectsPanel v-else-if="tab === 'projects'" />
        <AdminMediaPanel v-else />
      </div>
    </template>
  </div>
</template>

<style scoped>
.admin-gate {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 12px;
  min-height: 100vh;
  padding: 48px 20px;
}

.admin-gate > h1 {
  font-size: var(--fs-h1);
}

.theme-corner {
  position: absolute;
  top: 20px;
  right: 24px;
}

.login-card {
  display: flex;
  flex-direction: column;
  gap: 16px;
  width: min(100%, 440px);
  padding: 30px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-lg);
  background: var(--surface);
  box-shadow: var(--shadow-lg);
  animation: gate-in 420ms var(--ease-pop) both;
}

.login-card h1 {
  margin-top: -6px;
  font-size: 30px;
}

.login-card .mono {
  color: var(--accent);
}

.login-actions {
  display: flex;
  gap: 10px;
  margin-top: 4px;
}

.login-actions .admin-btn {
  flex: 1;
  height: 40px;
}

.admin-btn-sso {
  height: 42px;
  border-color: color-mix(in srgb, var(--accent) 45%, var(--line-strong));
  background: color-mix(in srgb, var(--accent) 10%, transparent);
  color: var(--ink);
}

.admin-btn-sso:hover {
  background: color-mix(in srgb, var(--accent) 16%, transparent);
}

.sso-mark {
  padding: 2px 6px;
  border-radius: 5px;
  background: var(--accent);
  color: var(--bg);
  font-family: var(--font-mono);
  font-size: 9px;
  letter-spacing: 0.08em;
}

.login-divider {
  display: flex;
  align-items: center;
  gap: 12px;
  color: var(--ink-3);
  font-size: 11px;
}

.login-divider::before,
.login-divider::after {
  content: '';
  flex: 1;
  height: 1px;
  background: var(--line);
}

.tiny-note {
  padding-top: 0;
  line-height: 1.7;
}

.admin-avatar {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  overflow: hidden;
  border: 1px solid var(--line-strong);
  border-radius: 50%;
  object-fit: cover;
  background: var(--surface-2);
  font-size: 12px;
  color: var(--ink-2);
}

.admin-user-copy {
  display: flex;
  flex-direction: column;
  line-height: 1.25;
}

.admin-user-copy strong {
  color: var(--ink-2);
  font-size: 12px;
  font-weight: 600;
}

.admin-user-copy em {
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 9px;
  font-style: normal;
  letter-spacing: 0.04em;
}

@keyframes gate-in {
  from {
    opacity: 0;
    transform: translateY(14px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

@media (max-width: 720px) {
  .admin-user-copy {
    display: none;
  }
}
</style>
