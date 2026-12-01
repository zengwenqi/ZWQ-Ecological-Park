<script setup lang="ts">
import { ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import UserMenu from '@/components/islands/UserMenu.vue';
import DayNightSwitch from '@/components/DayNightSwitch.vue';
import HeaderSearch from '@/components/HeaderSearch.vue';
import WeatherChip from '@/components/WeatherChip.vue';
import { isDark } from '@/stores/theme';
import { openSearch } from '@/lib/headerSearch';

// 平移自 SiteHeader.astro；导航改为 RouterLink 以保证 SPA 内跳转不断播
// 背景恒定透明；ink 只切换文字明暗，不切背景，避免实底色块断层
defineProps<{ ink?: boolean }>();

const route = useRoute();

/** 移动端抽屉：≤768 用汉堡按钮开合，路由变化自动收起 */
const menuOpen = ref(false);
watch(
  () => route.fullPath,
  () => {
    menuOpen.value = false;
  }
);

// 生态门户地址：生产构建时用 VITE_PORTAL_URL 覆盖
const portalUrl = import.meta.env.VITE_PORTAL_URL ?? 'http://localhost:4334/';

const nav = [
  { href: '/', label: '首页', ico: '◆' },
  { href: '/moments', label: '动态', ico: '❖' },
  { href: '/food', label: '食记', ico: '◍' },
  { href: '/music', label: '音乐', ico: '♫' },
  { href: '/wall', label: '留言', ico: '✎' },
  { href: '/archive', label: '归档', ico: '▤' },
  { href: '/about', label: '关于', ico: '✿' }
];

const active = (href: string) =>
  href === '/' ? route.path === '/' : route.path.startsWith(href);
</script>

<template>
  <header class="head" :class="{ ink }">
    <div class="inner">
      <RouterLink class="brand" to="/">
        <span class="dot" aria-hidden="true"></span>
        <span>小站</span>
      </RouterLink>

      <button
        type="button"
        class="nav-toggle"
        :aria-expanded="menuOpen"
        aria-controls="head-nav"
        :aria-label="menuOpen ? '收起菜单' : '展开菜单'"
        @click="menuOpen = !menuOpen"
      >
        <span class="bars" :class="{ open: menuOpen }" aria-hidden="true">
          <i></i><i></i><i></i>
        </span>
      </button>

      <nav id="head-nav" :class="{ open: menuOpen }" aria-label="主导航">
        <div class="nav-links">
          <RouterLink
            v-for="item in nav"
            :key="item.href"
            :to="item.href"
            :class="{ active: active(item.href) }"
          >
            <span class="ico" aria-hidden="true">{{ item.ico }}</span>
            {{ item.label }}
          </RouterLink>
          <a :href="portalUrl" target="_blank" rel="noopener" title="生态门户">
            <span class="ico" aria-hidden="true">◎</span>
            生态
          </a>
        </div>

        <div class="nav-tools">
          <WeatherChip />
          <DayNightSwitch v-model="isDark" />
          <button type="button" class="search-trigger" aria-label="搜索" title="搜索" @click="openSearch()">
            <span aria-hidden="true">⌕</span>
          </button>
          <UserMenu />
        </div>
      </nav>
    </div>
  </header>
  <HeaderSearch />
</template>

<style scoped>
.head {
  position: fixed;
  inset: 0 0 auto;
  height: var(--header-h);
  z-index: 50;
  background: transparent;
  border-bottom: 1px solid transparent;
  --head-ink: #ffffff;
  --head-ink-2: rgba(255, 255, 255, 0.82);
  --head-line: rgba(255, 255, 255, 0.32);
  --head-hover: rgba(255, 255, 255, 0.14);
}
/* 遮罩只服务白字态；渐变淡出，不做背景实底切换，杜绝色块断层 */
.head::before {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(180deg, rgba(0, 0, 0, 0.5) 0%, rgba(0, 0, 0, 0) 100%);
  opacity: 1;
  transition: opacity 200ms linear;
  pointer-events: none;
}
/* ink 态：背景依旧全透明，仅文字转深色以适配浅色内容 */
.head.ink {
  --head-ink: var(--ink);
  --head-ink-2: var(--ink-2);
  --head-line: var(--line);
  --head-hover: rgba(0, 0, 0, 0.06);
}
.head.ink::before {
  opacity: 0;
}
.inner {
  position: relative;
  width: calc(100% - var(--gutter) * 2);
  max-width: var(--container);
  height: 100%;
  margin-inline: auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-5);
}
.brand {
  display: inline-flex;
  align-items: center;
  gap: 9px;
  font-family: var(--font-title);
  font-size: 20px;
  letter-spacing: 2px;
  color: var(--head-ink);
  transition: color 200ms linear;
}
.dot {
  width: 11px;
  height: 11px;
  border-radius: var(--radius-full);
  border: 1.5px solid var(--head-ink);
  transition: border-color 200ms linear;
}
nav {
  display: flex;
  align-items: center;
  gap: 4px;
  font-family: var(--font-ui);
  font-size: var(--fs-small);
}
.nav-links,
.nav-tools {
  display: flex;
  align-items: center;
  gap: 4px;
}
.nav-toggle {
  display: none;
}
nav a {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--head-ink-2);
  padding: 5px 10px;
  border-radius: var(--radius-full);
  transition: background 160ms linear, color 160ms linear;
}
nav a .ico {
  font-size: 11px;
  color: var(--head-ink);
}
nav a:hover,
nav a.active {
  color: var(--head-ink);
  background: var(--head-hover);
}
.search-trigger {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--head-ink-2);
  font-size: 15px;
  cursor: pointer;
  transition: background 160ms linear, color 160ms linear;
}
.search-trigger:hover {
  color: var(--head-ink);
  background: var(--head-hover);
}
@media (max-width: 768px) {
  .nav-toggle {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 44px;
    height: 44px;
    margin-right: -8px;
    padding: 0;
    border: 0;
    border-radius: var(--radius-full);
    background: transparent;
    color: var(--head-ink);
    cursor: pointer;
    -webkit-tap-highlight-color: transparent;
  }
  .nav-toggle:active {
    background: var(--head-hover);
  }
  .bars {
    display: flex;
    flex-direction: column;
    justify-content: space-between;
    width: 20px;
    height: 14px;
  }
  .bars i {
    display: block;
    height: 2px;
    border-radius: 2px;
    background: currentColor;
    transition: transform 200ms var(--ease-out), opacity 160ms linear;
  }
  .bars.open i:nth-child(1) {
    transform: translateY(6px) rotate(45deg);
  }
  .bars.open i:nth-child(2) {
    opacity: 0;
  }
  .bars.open i:nth-child(3) {
    transform: translateY(-6px) rotate(-45deg);
  }

  /* 抽屉是实底面板，文字变量在此切换为深色，不能沿用顶栏白字 */
  nav {
    --head-ink: var(--ink);
    --head-ink-2: var(--ink-2);
    --head-line: var(--line);
    --head-hover: rgba(0, 0, 0, 0.06);
    position: fixed;
    inset: var(--header-h) 0 auto;
    flex-direction: column;
    align-items: stretch;
    gap: 10px;
    padding: 12px 16px calc(16px + env(safe-area-inset-bottom));
    background: var(--surface);
    border-bottom: 1px solid var(--line);
    box-shadow: var(--shadow-2);
    max-height: calc(100dvh - var(--header-h));
    overflow-y: auto;
    opacity: 0;
    visibility: hidden;
    transform: translateY(-10px);
    transition: opacity 200ms linear, transform 240ms var(--ease-out), visibility 200ms;
  }
  nav.open {
    opacity: 1;
    visibility: visible;
    transform: none;
  }
  .nav-links {
    flex-direction: column;
    align-items: stretch;
    gap: 2px;
  }
  .nav-links a {
    min-height: 44px;
    padding: 11px 12px;
    border-radius: var(--radius-sm);
    font-size: 15px;
  }
  .nav-links a .ico {
    font-size: 13px;
  }
  .nav-tools {
    flex-wrap: wrap;
    gap: 10px;
    padding-top: 12px;
    border-top: 1px solid var(--line);
  }
  .nav-tools .search-trigger {
    width: 40px;
    height: 40px;
    font-size: 18px;
  }
}
@media (max-width: 600px) {
  .brand span:last-child {
    display: none;
  }
}
</style>
