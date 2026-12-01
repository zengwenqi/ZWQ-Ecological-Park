<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { siteState } from '@/stores/site';
import { linksState } from '@/stores/links';
import { authState, loginHref, logoutHref } from '@/stores/auth';
import { isDark } from '@/stores/theme';
import { mediaSrc } from '@/utils/media';
import DayNightSwitch from '@/components/DayNightSwitch.vue';
import { vMagnetic } from '@/directives/magnetic';

const route = useRoute();
const menuOpen = ref(false);
const exploreOpen = ref(false);
const explorePinned = ref(false);
const scrolled = ref(false);
const avatarFailed = ref(false);
const exploreRef = ref<HTMLElement | null>(null);
const userRef = ref<HTMLElement | null>(null);
let closeTimer: number | undefined;

const nav = [
  { to: '/', label: '首页' },
  { to: '/projects', label: '项目' },
  { to: '/writing', label: '文章' },
  { to: '/about', label: '关于' }
];

const exploreItems = [
  { to: '/ecosystem', label: '生态关系图', desc: '四个项目如何彼此连接' },
  { to: '/now', label: '动态', desc: '正在发生与完整时间线' },
  { to: '/lab', label: '实验室', desc: '技术栈、工具与工作方式' }
];

const nowStatus = computed(() => siteState.data?.now?.status ?? '');
const siteName = computed(() => siteState.data?.site.name || 'AgentHub');
const siteLogoSrc = computed(() => mediaSrc(siteState.data?.site.logo));
const ownerLabel = computed(() => authState.user?.nickname || authState.user?.username || '');
const avatarSrc = computed(() => authState.user?.avatar ?? '');
const isAdmin = computed(() => (authState.user?.role ?? '').toLowerCase() === 'admin');
const ssoAccountUrl = computed(() =>
  linksState.data.ssoUrl ? `${linksState.data.ssoUrl}/account` : ''
);
const shortcut = /Mac|iPhone|iPad|iPod/i.test(navigator.userAgent) ? '⌘K' : 'Ctrl K';
const exploreActive = computed(() =>
  exploreItems.some((item) => route.path === item.to || route.path.startsWith(`${item.to}/`))
);

watch(avatarSrc, () => {
  avatarFailed.value = false;
});

watch(
  () => route.fullPath,
  () => {
    menuOpen.value = false;
    closeExplore();
  }
);

function closeExplore(): void {
  explorePinned.value = false;
  exploreOpen.value = false;
}

function openCommandPalette(): void {
  window.dispatchEvent(new CustomEvent('portal:command'));
}

function openExplore(): void {
  window.clearTimeout(closeTimer);
  exploreOpen.value = true;
}

function scheduleClose(): void {
  window.clearTimeout(closeTimer);
  if (explorePinned.value) {
    return;
  }
  closeTimer = window.setTimeout(() => {
    exploreOpen.value = false;
  }, 140);
}

function toggleExplore(): void {
  window.clearTimeout(closeTimer);
  if (explorePinned.value) {
    closeExplore();
    return;
  }
  explorePinned.value = true;
  exploreOpen.value = true;
}

function closeUserMenu(): void {
  userRef.value?.querySelector('details')?.removeAttribute('open');
}

function onDocumentClick(event: MouseEvent): void {
  const target = event.target as Node | null;
  if (exploreOpen.value && exploreRef.value && target && !exploreRef.value.contains(target)) {
    closeExplore();
  }
  if (target && userRef.value && !userRef.value.contains(target)) {
    closeUserMenu();
  }
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key !== 'Escape') {
    return;
  }
  exploreOpen.value = false;
  explorePinned.value = false;
  menuOpen.value = false;
  closeUserMenu();
}

function onScroll(): void {
  scrolled.value = window.scrollY > 8;
}

onMounted(() => {
  document.addEventListener('click', onDocumentClick);
  document.addEventListener('keydown', onKeydown);
  window.addEventListener('scroll', onScroll, { passive: true });
  onScroll();
});

onUnmounted(() => {
  document.removeEventListener('click', onDocumentClick);
  document.removeEventListener('keydown', onKeydown);
  window.removeEventListener('scroll', onScroll);
  window.clearTimeout(closeTimer);
});
</script>

<template>
  <header class="site-header" :class="{ scrolled, 'menu-open': menuOpen }">
    <div class="container bar">
      <RouterLink to="/" class="brand" :aria-label="`${siteName} 门户首页`" v-magnetic="0.14">
        <img
          v-if="siteLogoSrc"
          class="mark brand-logo"
          :src="siteLogoSrc"
          :alt="siteName"
          decoding="async"
        />
        <svg v-else class="mark" viewBox="0 0 24 24" aria-hidden="true">
          <circle cx="8" cy="8" r="2.6" fill="currentColor" />
          <circle cx="16" cy="8" r="2.6" fill="var(--focus)" />
          <circle cx="8" cy="16" r="2.6" fill="var(--focus)" />
          <circle cx="16" cy="16" r="2.6" fill="currentColor" />
        </svg>
        <span class="wordmark">{{ siteName }}</span>
        <span class="mono portal">Portal</span>
      </RouterLink>

      <nav class="nav" aria-label="主导航">
        <RouterLink
          v-for="item in nav.slice(0, 2)"
          :key="item.to"
          :to="item.to"
          class="nav-link"
          :class="{ active: route.path === item.to }"
          v-magnetic="0.2"
        >
          {{ item.label }}
        </RouterLink>

        <div
          ref="exploreRef"
          class="explore"
          @mouseenter="openExplore"
          @mouseleave="scheduleClose"
        >
          <button
            type="button"
            class="nav-link explore-btn"
            :class="{ active: exploreActive, open: exploreOpen }"
            :aria-expanded="exploreOpen"
            aria-haspopup="true"
            v-magnetic="0.2"
            @click="toggleExplore"
          >
            探索
            <svg class="chevron" viewBox="0 0 12 12" width="10" height="10" aria-hidden="true">
              <path d="M2.5 4.5L6 8l3.5-3.5" fill="none" stroke="currentColor" stroke-width="1.4" />
            </svg>
          </button>

          <Transition name="pop">
            <div v-if="exploreOpen" class="explore-panel">
              <RouterLink
                v-for="(item, index) in exploreItems"
                :key="item.to"
                :to="item.to"
                class="explore-link"
              >
                <span class="mono explore-index">0{{ index + 1 }}</span>
                <span class="explore-copy">
                  <span class="explore-label">{{ item.label }}</span>
                  <span class="explore-desc">{{ item.desc }}</span>
                </span>
                <span class="explore-arrow" aria-hidden="true">→</span>
              </RouterLink>
            </div>
          </Transition>
        </div>

        <RouterLink
          v-for="item in nav.slice(2)"
          :key="item.to"
          :to="item.to"
          class="nav-link"
          :class="{ active: route.path === item.to }"
          v-magnetic="0.2"
        >
          {{ item.label }}
        </RouterLink>
      </nav>

      <div class="actions">
        <span v-if="nowStatus" class="now-pill" :title="`当前：${nowStatus}`">
          <span class="dot" aria-hidden="true"></span>
          <span class="now-text">{{ nowStatus }}</span>
        </span>

        <DayNightSwitch v-model="isDark" />

        <button
          type="button"
          class="command-btn"
          aria-label="打开命令面板"
          v-magnetic="0.16"
          @click="openCommandPalette"
        >
          <svg viewBox="0 0 16 16" width="13" height="13" aria-hidden="true">
            <circle cx="7" cy="7" r="4.4" fill="none" stroke="currentColor" stroke-width="1.4" />
            <path
              d="M10.2 10.2L13.6 13.6"
              stroke="currentColor"
              stroke-width="1.4"
              stroke-linecap="round"
            />
          </svg>
          <kbd>{{ shortcut }}</kbd>
        </button>

        <div v-if="authState.enabled && authState.authenticated" ref="userRef" class="user">
          <details>
            <summary>
              <img
                v-if="avatarSrc && !avatarFailed"
                :src="avatarSrc"
                :alt="ownerLabel"
                class="avatar"
                decoding="async"
                referrerpolicy="no-referrer"
                @error="avatarFailed = true"
              />
              <span v-else class="avatar avatar-fallback" aria-hidden="true">
                {{ ownerLabel.slice(0, 1) || '·' }}
              </span>
              <span class="user-name">{{ ownerLabel }}</span>
            </summary>
            <div class="user-menu">
              <p class="user-menu-head">
                <span>{{ ownerLabel }}</span>
                <em v-if="isAdmin" class="mono">ADMIN</em>
              </p>
              <RouterLink
                v-if="isAdmin"
                to="/admin"
                class="user-menu-admin"
                @click="closeUserMenu"
              >
                管理后台
                <span class="mono" aria-hidden="true">→</span>
              </RouterLink>
              <a v-if="ssoAccountUrl" :href="ssoAccountUrl" target="_blank" rel="noopener noreferrer">
                身份中心账号
              </a>
              <a :href="logoutHref()">退出</a>
            </div>
          </details>
        </div>

        <a v-else-if="authState.enabled" class="login" :href="loginHref()" v-magnetic="0.18">登录</a>
        <span v-else class="login is-disabled" title="登录暂不可用，浏览不受影响">登录</span>

        <button
          class="menu-btn"
          type="button"
          :aria-expanded="menuOpen"
          aria-controls="mobile-nav"
          aria-label="打开导航菜单"
          @click="menuOpen = !menuOpen"
        >
          <svg v-if="!menuOpen" viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
            <path d="M4 7h16M4 12h16M4 17h16" stroke="currentColor" stroke-width="1.6" />
          </svg>
          <svg v-else viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
            <path d="M6 6l12 12M18 6L6 18" stroke="currentColor" stroke-width="1.6" />
          </svg>
        </button>
      </div>
    </div>

    <Transition name="drop">
      <div v-if="menuOpen" id="mobile-nav" class="mobile-nav">
        <RouterLink v-for="item in nav" :key="item.to" :to="item.to" class="mobile-link">
          {{ item.label }}
        </RouterLink>
        <p class="mono mobile-group">探索</p>
        <RouterLink
          v-for="item in exploreItems"
          :key="item.to"
          :to="item.to"
          class="mobile-link mobile-sub"
        >
          {{ item.label }}
          <span class="mobile-desc">{{ item.desc }}</span>
        </RouterLink>
        <RouterLink v-if="isAdmin" to="/admin" class="mobile-link mobile-admin">
          管理后台
          <span class="mobile-desc">站点内容 · 项目 · 媒体库</span>
        </RouterLink>
        <div class="mobile-meta">
          <span v-if="nowStatus" class="mono">NOW · {{ nowStatus }}</span>
          <a v-if="authState.enabled && !authState.authenticated" :href="loginHref()">登录</a>
          <a v-else-if="authState.authenticated" :href="logoutHref()">退出（{{ ownerLabel }}）</a>
        </div>
      </div>
    </Transition>
  </header>
</template>

<style scoped>
.site-header {
  position: fixed;
  inset: 0 0 auto;
  z-index: 50;
  height: var(--header-h);
  background: var(--header-bg);
  border-bottom: 1px solid transparent;
  backdrop-filter: blur(14px) saturate(130%);
  -webkit-backdrop-filter: blur(14px) saturate(130%);
  transition: background 220ms ease, border-color 220ms ease, box-shadow 220ms ease;
}

.site-header.scrolled,
.site-header.menu-open {
  background: var(--header-bg-strong);
  border-bottom-color: var(--line);
  box-shadow: var(--shadow-header);
}

.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  height: 100%;
}

.brand {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.mark {
  width: 22px;
  height: 22px;
  color: var(--ink);
}

.brand-logo {
  object-fit: contain;
  border-radius: 5px;
}

.wordmark {
  font-family: var(--font-display);
  font-weight: 700;
  font-size: 17px;
  letter-spacing: -0.02em;
}

.portal {
  padding-left: 8px;
  border-left: 1px solid var(--line-strong);
  color: var(--ink-3);
  font-size: 10px;
}

.nav {
  display: flex;
  align-items: center;
  gap: 26px;
  margin-left: auto;
}

.nav-link {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--ink-2);
  font-size: 14px;
  transition: color 160ms ease, transform 340ms var(--ease-pop);
}

.nav-link:hover {
  transform: translateY(-1px);
}

.nav-link:active {
  transform: scale(0.95);
}

.nav-link::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  bottom: -21px;
  height: 1px;
  background: var(--ink);
  transform: scaleX(0);
  transform-origin: 0 50%;
  transition: transform 220ms var(--ease-out);
}

.nav-link:hover,
.nav-link.active,
.nav-link.open {
  color: var(--ink);
}

.nav-link:hover::after,
.nav-link.active::after {
  transform: scaleX(1);
}

/* 磁吸位移动画与自身过渡共存 */
.nav-link[data-magnetic] {
  transition: color 160ms ease, transform 340ms var(--ease-pop), translate 520ms var(--ease-out);
}

.nav-link[data-magnetic][data-magnetic-active='true'] {
  transition: color 160ms ease, transform 340ms var(--ease-pop), translate 0ms;
}

.explore {
  position: relative;
}

.explore-btn {
  padding: 0;
}

.chevron {
  transition: transform 200ms var(--ease-out);
}

.explore-btn.open .chevron {
  transform: rotate(180deg);
}

.explore-panel {
  position: absolute;
  top: calc(100% + 17px);
  left: 50%;
  width: 290px;
  padding: 8px;
  border: 1px solid var(--line);
  border-radius: 14px;
  background: var(--panel);
  box-shadow: var(--shadow-lg);
  backdrop-filter: blur(18px);
  transform: translateX(-50%);
}

.explore-panel::before {
  content: '';
  position: absolute;
  top: -18px;
  left: 0;
  right: 0;
  height: 18px;
}

.explore-link {
  display: grid;
  grid-template-columns: 26px minmax(0, 1fr) auto;
  gap: 10px;
  align-items: center;
  padding: 10px 12px;
  border-radius: 9px;
  transition: background 160ms ease, transform 160ms ease;
}

.explore-link:hover {
  background: var(--surface-2);
  transform: translateX(2px);
}

.explore-index {
  font-size: 9px;
  color: var(--ink-3);
}

.explore-copy {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.explore-label {
  color: var(--ink);
  font-size: 14px;
}

.explore-desc {
  color: var(--ink-3);
  font-size: 11px;
  line-height: 1.5;
}

.explore-arrow {
  color: var(--ink-3);
  transition: transform 160ms ease, color 160ms ease;
}

.explore-link:hover .explore-arrow {
  color: var(--ink);
  transform: translateX(3px);
}

.actions {
  display: flex;
  align-items: center;
  gap: 14px;
}

.now-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  max-width: 210px;
  padding: 5px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-size: 12px;
}

.dot {
  width: 6px;
  height: 6px;
  flex: none;
  border-radius: 50%;
  background: var(--ok);
  box-shadow: 0 0 0 3px rgba(110, 231, 168, 0.12);
  animation: pulse 2.4s ease-in-out infinite;
}

@keyframes pulse {
  0%,
  100% {
    box-shadow: 0 0 0 3px rgba(110, 231, 168, 0.12);
  }
  50% {
    box-shadow: 0 0 0 6px rgba(110, 231, 168, 0.04);
  }
}

.now-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.login {
  padding: 5px 13px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-full);
  font-size: 13px;
  transition: border-color 160ms ease, background 160ms ease;
}

.login:hover {
  border-color: var(--ink-3);
  background: var(--hover);
}

.login[data-magnetic] {
  transition: border-color 160ms ease, background 160ms ease, translate 520ms var(--ease-out);
}

.login[data-magnetic][data-magnetic-active='true'] {
  transition: border-color 160ms ease, background 160ms ease, translate 0ms;
}

.command-btn {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 28px;
  padding: 0 9px;
  border: 1px solid var(--line);
  border-radius: 7px;
  color: var(--ink-3);
  transition: border-color 160ms ease, color 160ms ease, background 160ms ease;
}

.command-btn:hover {
  border-color: var(--line-strong);
  background: var(--hover);
  color: var(--ink-2);
}

.command-btn kbd {
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.06em;
}

.command-btn[data-magnetic] {
  transition:
    border-color 160ms ease,
    color 160ms ease,
    background 160ms ease,
    translate 520ms var(--ease-out);
}

.command-btn[data-magnetic][data-magnetic-active='true'] {
  transition:
    border-color 160ms ease,
    color 160ms ease,
    background 160ms ease,
    translate 0ms;
}

.login.is-disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.user {
  position: relative;
}

.user summary {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  list-style: none;
}

.user summary::-webkit-details-marker {
  display: none;
}

.avatar {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  object-fit: cover;
  border: 1px solid var(--line-strong);
  background: var(--surface-2);
}

.avatar-fallback {
  display: grid;
  place-items: center;
  font-size: 12px;
  color: var(--ink-2);
}

.user-menu {
  position: absolute;
  right: 0;
  top: calc(100% + 10px);
  min-width: 132px;
  padding: 6px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--bg-elevated);
  box-shadow: var(--shadow-md);
  animation: menu-in 180ms var(--ease-out);
}

.user summary:hover .avatar {
  border-color: var(--ink-3);
}

@keyframes menu-in {
  from {
    opacity: 0;
    transform: translateY(-6px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.user-menu a {
  display: block;
  padding: 7px 10px;
  border-radius: 6px;
  font-size: 13px;
  color: var(--ink-2);
}

.user-menu a:hover {
  background: var(--surface-2);
  color: var(--ink);
}

.user-menu-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 6px 10px 8px;
  margin-bottom: 4px;
  border-bottom: 1px solid var(--line);
  color: var(--ink-3);
  font-size: 11px;
}

.user-menu-head em {
  padding: 1px 5px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--accent) 16%, transparent);
  color: var(--accent);
  font-size: 8px;
  font-style: normal;
  letter-spacing: 0.08em;
}

.user-menu a.user-menu-admin {
  display: flex;
  align-items: center;
  justify-content: space-between;
  color: var(--accent);
  font-weight: 600;
}

.user-menu a.user-menu-admin:hover {
  background: color-mix(in srgb, var(--accent) 12%, transparent);
  color: var(--accent);
}

.mobile-admin {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-top: 10px;
  color: var(--accent);
}

.menu-btn {
  display: none;
  padding: 6px;
  border: 1px solid var(--line-strong);
  border-radius: 8px;
  color: var(--ink-2);
}

.mobile-nav {
  padding: 10px var(--gutter) 18px;
  border-bottom: 1px solid var(--line);
  background: var(--bg-elevated);
}

.mobile-link {
  display: block;
  padding: 12px 0;
  border-bottom: 1px solid var(--line);
  font-size: 15px;
}

.mobile-group {
  margin-top: 16px;
  font-size: 10px;
}

.mobile-sub {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  font-size: 14px;
  color: var(--ink-2);
}

.mobile-desc {
  font-size: 11px;
  color: var(--ink-3);
}

.mobile-meta {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding-top: 14px;
  font-size: 13px;
  color: var(--ink-2);
}

.pop-enter-active,
.pop-leave-active {
  transition: opacity 160ms ease, transform 200ms var(--ease-out);
}

.pop-enter-from,
.pop-leave-to {
  opacity: 0;
  transform: translateX(-50%) translateY(-6px) scale(0.98);
}

.drop-enter-active,
.drop-leave-active {
  transition: opacity 160ms ease, transform 200ms var(--ease-out);
}

.drop-enter-from,
.drop-leave-to {
  opacity: 0;
  transform: translateY(-8px);
}

@media (max-width: 1080px) {
  .now-pill {
    display: none;
  }
}

@media (max-width: 860px) {
  .nav {
    display: none;
  }

  .command-btn {
    display: none;
  }

  .actions {
    margin-left: auto;
  }

  .menu-btn {
    display: inline-flex;
  }
}

@media (max-width: 480px) {
  .portal,
  .user-name {
    display: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .dot {
    animation: none;
  }
}
</style>
