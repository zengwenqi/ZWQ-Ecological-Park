<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import SiteHeader from '@/components/SiteHeader.vue';
import SiteFooter from '@/components/SiteFooter.vue';
import ScrollProgress from '@/components/ScrollProgress.vue';
import CommandPalette from '@/components/CommandPalette.vue';
import { loadSite } from '@/stores/site';
import { loadLinks } from '@/stores/links';
import { authState, loadAuth, loginHref } from '@/stores/auth';

const AUTH_MESSAGES: Record<string, string> = {
  cancelled: '已取消登录。',
  expired: '登录已过期，请重试。',
  unavailable: '登录暂不可用，浏览不受影响。'
};

const route = useRoute();
const router = useRouter();
const authNotice = ref('');
let noticeTimer: number | undefined;
const isAdmin = computed(() => route.meta.admin === true);

function firstQuery(value: unknown): string {
  if (Array.isArray(value)) {
    return typeof value[0] === 'string' ? value[0] : '';
  }
  return typeof value === 'string' ? value : '';
}

function readAuthNotice(): void {
  if (firstQuery(route.query.auth) !== 'error') {
    return;
  }
  const reason = firstQuery(route.query.reason);
  authNotice.value = AUTH_MESSAGES[reason] ?? '登录失败，请稍后重试。';

  const query = { ...route.query };
  delete query.auth;
  delete query.reason;
  void router.replace({ query });

  window.clearTimeout(noticeTimer);
  noticeTimer = window.setTimeout(() => {
    authNotice.value = '';
  }, 5000);
}

function dismissNotice(): void {
  authNotice.value = '';
  window.clearTimeout(noticeTimer);
}

// 首屏挂载可能早于懒加载路由解析完成，用 watch 等 query 就绪后再读
watch(() => route.query, readAuthNotice, { immediate: true });

/**
 * 身份中心的节点链接会附带 sso=auto：说明用户已主动从身份中心进来，
 * 直接走一次完整授权，不必再点一次「登录」。
 * 进入授权前先把控制参数从地址栏抹掉，避免登录回来后重复触发。
 */
function applySsoEntry(): void {
  const mode = firstQuery(route.query.sso);
  if (!mode) {
    return;
  }

  const url = new URL(window.location.href);
  url.searchParams.delete('sso');
  const returnTo = `${url.pathname}${url.search}`;

  const query = { ...route.query };
  delete query.sso;
  void router.replace({ query });

  if (mode !== 'auto' || authState.authenticated || !authState.enabled) {
    return;
  }
  window.location.href = loginHref(returnTo);
}

onMounted(async () => {
  void loadSite();
  void loadLinks();
  // 路由首屏是懒加载，未 isReady 时 route.query 还是空的，读不到 sso 参数
  await Promise.all([router.isReady(), loadAuth()]);
  applySsoEntry();
});
</script>

<template>
  <a class="skip-link" href="#main">跳到主要内容</a>

  <Transition name="toast">
    <div v-if="authNotice" class="auth-toast" role="status">
      <span class="toast-dot" aria-hidden="true"></span>
      <span>{{ authNotice }}</span>
      <button type="button" class="toast-close" aria-label="关闭提示" @click="dismissNotice">
        ×
      </button>
    </div>
  </Transition>

  <ScrollProgress v-if="!isAdmin" />
  <SiteHeader v-if="!isAdmin" />
  <main id="main" class="page" :class="{ 'page-admin': isAdmin }">
    <RouterView v-slot="{ Component }">
      <Transition name="page" mode="out-in">
        <component :is="Component" />
      </Transition>
    </RouterView>
  </main>
  <SiteFooter v-if="!isAdmin" />

  <CommandPalette v-if="!isAdmin" />
</template>

<style scoped>
.skip-link {
  position: fixed;
  top: 8px;
  left: 8px;
  z-index: 100;
  padding: 8px 14px;
  border-radius: 8px;
  background: var(--ink);
  color: var(--bg);
  font-size: 13px;
  transform: translateY(-160%);
  transition: transform 160ms ease;
}

.skip-link:focus-visible {
  transform: translateY(0);
}

.page-admin {
  padding-top: 0;
}

.auth-toast {
  position: fixed;
  top: calc(var(--header-h) + 16px);
  right: 20px;
  z-index: 60;
  display: flex;
  align-items: center;
  gap: 10px;
  max-width: min(360px, calc(100vw - 32px));
  padding: 11px 12px 11px 16px;
  border: 1px solid var(--line-strong);
  border-radius: 10px;
  background: var(--bg-elevated);
  box-shadow: var(--shadow-md);
  color: var(--ink);
  font-size: 13px;
}

.toast-dot {
  width: 6px;
  height: 6px;
  flex: none;
  border-radius: 50%;
  background: var(--warn);
}

.toast-close {
  margin-left: 4px;
  padding: 0 4px;
  color: var(--ink-3);
  font-size: 16px;
  line-height: 1;
}

.toast-close:hover {
  color: var(--ink);
}

.toast-enter-active,
.toast-leave-active {
  transition: opacity 180ms ease, transform 180ms ease;
}

.toast-enter-from,
.toast-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}

@media (max-width: 640px) {
  .auth-toast {
    right: 16px;
    left: 16px;
    max-width: none;
  }
}

.page-enter-active {
  transition: opacity 240ms ease, transform 420ms var(--ease-pop);
}

.page-leave-active {
  transition: opacity 160ms ease, transform 160ms ease;
}

.page-enter-from {
  opacity: 0;
  transform: translateY(10px) scale(0.992);
}

.page-leave-to {
  opacity: 0;
  transform: translateY(-4px) scale(0.996);
}
</style>
