<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import BrandMark from '@/components/BrandMark.vue';
import Avatar from '@/components/Avatar.vue';
import { displayName, loadSession, logout, session } from '@/session';

const route = useRoute();
const router = useRouter();
const bare = computed(() => Boolean(route.meta.bare));
const isAdmin = computed(() => session.user?.role === 'admin');
const menuOpen = ref(false);

watch(() => route.fullPath, () => {
  menuOpen.value = false;
});

onMounted(() => {
  void loadSession();
});

async function signOut() {
  menuOpen.value = false;
  await logout();
  void router.push('/');
}
</script>

<template>
  <div class="app-frame">
    <header class="topbar">
      <RouterLink to="/" class="brand" aria-label="AgentHub 身份中心首页">
        <BrandMark :size="30" />
        <span class="brand-text">
          <strong>AgentHub</strong>
          <small>Identity Twin</small>
        </span>
      </RouterLink>

      <nav class="topbar-nav">
        <RouterLink to="/" :class="{ 'is-on': route.path === '/' }">首页</RouterLink>
        <template v-if="session.loggedIn">
          <RouterLink to="/account" :class="{ 'is-on': route.path === '/account' }">账号中心</RouterLink>
          <RouterLink v-if="isAdmin" to="/admin" :class="{ 'is-on': route.path.startsWith('/admin') }">管理台</RouterLink>
        </template>
      </nav>

      <div class="topbar-meta">
        <span><i /> 服务在线</span>
        <span>OIDC · PKCE</span>
      </div>

      <div class="topbar-actions">
        <template v-if="session.loggedIn && session.user">
          <RouterLink to="/account" class="user-pill">
            <Avatar :user="session.user" :size="22" />
            <span class="user-pill-name">{{ displayName }}</span>
          </RouterLink>
          <button type="button" class="btn topbar-logout" @click="signOut">退出</button>
        </template>
        <template v-else>
          <RouterLink class="btn" to="/login">登录</RouterLink>
          <RouterLink v-if="!bare" class="btn" to="/register">创建账号</RouterLink>
        </template>
      </div>

      <button
        type="button"
        class="topbar-toggle"
        :class="{ 'is-open': menuOpen }"
        :aria-expanded="menuOpen"
        aria-controls="topbar-drawer"
        aria-label="打开导航菜单"
        @click="menuOpen = !menuOpen"
      >
        <span /><span /><span />
      </button>

      <div v-if="menuOpen" id="topbar-drawer" class="topbar-drawer">
        <RouterLink to="/" :class="{ 'is-on': route.path === '/' }">首页</RouterLink>
        <template v-if="session.loggedIn">
          <RouterLink to="/account" :class="{ 'is-on': route.path === '/account' }">账号中心</RouterLink>
          <RouterLink v-if="isAdmin" to="/admin" :class="{ 'is-on': route.path.startsWith('/admin') }">管理台</RouterLink>
        </template>
        <div class="drawer-foot">
          <template v-if="session.loggedIn && session.user">
            <RouterLink to="/account" class="drawer-user">
              <Avatar :user="session.user" :size="28" />
              <span>{{ displayName }}</span>
            </RouterLink>
            <button type="button" class="btn drawer-logout" @click="signOut">退出登录</button>
          </template>
          <template v-else>
            <RouterLink class="btn drawer-primary" to="/login">登录</RouterLink>
            <RouterLink v-if="!bare" class="btn drawer-ghost" to="/register">创建账号</RouterLink>
          </template>
        </div>
      </div>
    </header>

    <main class="stage" :class="{ 'stage-wide': bare }">
      <RouterView v-slot="{ Component }">
        <transition name="page" mode="out-in">
          <component :is="Component" />
        </transition>
      </RouterView>
    </main>

    <footer class="footer">
      <span>AgentHub 身份中心 · OIDC 授权码 + PKCE</span>
      <span>
        <RouterLink to="/" class="footer-link">返回首页</RouterLink>
        <span class="dot" />
        登录一次，全站通行
        <span class="dot" />
        密码只在身份中心使用
      </span>
    </footer>
  </div>
</template>

<style>
.topbar-nav {
  display: flex;
  align-items: center;
  gap: 2px;
  margin-left: 18px;
}

.topbar-nav a {
  height: 32px;
  display: inline-flex;
  align-items: center;
  padding: 0 13px;
  border-radius: 8px;
  font-size: 12.5px;
  color: var(--ink-3);
  transition: color 0.16s ease, background 0.16s ease;
}

.topbar-nav a:hover {
  color: var(--ink);
  background: var(--surface-2);
}

.topbar-nav a.is-on {
  color: var(--signal);
  background: var(--signal-soft);
  font-weight: 560;
}

.footer-link {
  color: var(--ink-3);
  border-bottom: 1px dashed var(--line-strong);
}

.footer-link:hover {
  color: var(--signal);
  border-bottom-color: var(--signal-line);
}

.user-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  height: 32px;
  padding: 0 11px 0 5px;
  border-radius: 999px;
  border: 1px solid var(--line);
  background: var(--surface-2);
  font-size: 12px;
  color: var(--ink-2);
  transition: border-color 0.16s ease, color 0.16s ease, background 0.16s ease;
}

.user-pill:hover {
  color: var(--ink);
  border-color: #c4ccd6;
  background: var(--surface);
}

.user-pill-name {
  max-width: 110px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.stage-wide {
  max-width: 1200px;
}

.topbar-toggle {
  display: none;
  flex-direction: column;
  justify-content: center;
  gap: 4px;
  width: 44px;
  height: 44px;
  padding: 0 11px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--surface-2);
  cursor: pointer;
}

.topbar-toggle span {
  display: block;
  height: 2px;
  border-radius: 2px;
  background: var(--ink-2);
  transition: transform 0.18s ease, opacity 0.18s ease;
}

.topbar-toggle.is-open span:nth-child(1) {
  transform: translateY(6px) rotate(45deg);
}

.topbar-toggle.is-open span:nth-child(2) {
  opacity: 0;
}

.topbar-toggle.is-open span:nth-child(3) {
  transform: translateY(-6px) rotate(-45deg);
}

.topbar-drawer {
  display: none;
}

@media (max-width: 760px) {
  .topbar .topbar-nav,
  .topbar .topbar-actions {
    display: none;
  }

  .topbar-toggle {
    display: inline-flex;
  }

  .topbar-drawer {
    display: flex;
    position: absolute;
    top: 100%;
    left: 0;
    right: 0;
    flex-direction: column;
    gap: 4px;
    padding: 10px 16px calc(14px + env(safe-area-inset-bottom));
    background: var(--surface);
    border-bottom: 1px solid var(--line);
    box-shadow: 0 18px 32px rgba(16, 24, 36, 0.12);
  }

  .topbar-drawer > a {
    display: flex;
    align-items: center;
    min-height: 46px;
    padding: 0 12px;
    border-radius: 10px;
    font-size: 14.5px;
    color: var(--ink-2);
  }

  .topbar-drawer > a.is-on {
    color: var(--signal);
    background: var(--signal-soft);
    font-weight: 560;
  }

  .drawer-foot {
    display: flex;
    flex-direction: column;
    gap: 8px;
    margin-top: 6px;
    padding-top: 10px;
    border-top: 1px solid var(--line);
  }

  .drawer-user {
    display: flex;
    align-items: center;
    gap: 10px;
    min-height: 44px;
    padding: 0 8px;
    font-size: 14px;
    color: var(--ink);
  }

  .drawer-logout,
  .drawer-primary,
  .drawer-ghost {
    width: 100%;
    justify-content: center;
  }

  .stage {
    padding-top: 18px;
    padding-bottom: 48px;
  }
}

.page-enter-active,
.page-leave-active {
  transition: opacity 0.18s ease, transform 0.18s ease;
}

.page-enter-from {
  opacity: 0;
  transform: translateY(5px);
}

.page-leave-to {
  opacity: 0;
}

@media (max-width: 600px) {
  .user-pill-name {
    display: none;
  }
}
</style>
