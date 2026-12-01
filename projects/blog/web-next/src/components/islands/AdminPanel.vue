<script setup lang="ts">
import { onMounted, provide, ref } from 'vue';
import { useRouter } from 'vue-router';
import AdminSidebar from './admin/AdminSidebar.vue';
import StatsModule from './admin/StatsModule.vue';
import ListModule from './admin/ListModule.vue';
import CheckinModule from './admin/CheckinModule.vue';
import MusicModule from './admin/MusicModule.vue';
import ArticlesModule from './admin/ArticlesModule.vue';
import AboutModule from './admin/AboutModule.vue';
import InteractionModule from './admin/InteractionModule.vue';
import PlaylistModule from './admin/PlaylistModule.vue';
import FoodModule from './admin/FoodModule.vue';
import AppearanceModule from './admin/AppearanceModule.vue';
import UsersPlaceholder from './admin/UsersPlaceholder.vue';
import { admin, authed, booting, bootstrap, devMode, loggedIn, logout, user } from './admin/useAdminAuth';
import { NOTIFY_KEY } from './admin/types';
import type { AdminModule, InteractionTab } from './admin/types';
import './admin/admin.css';

const router = useRouter();
const module = ref<AdminModule>('overview');
const articleStatus = ref<string | null>(null);
const interactionTab = ref<InteractionTab>('comments');
const interactionStatus = ref<number | null>(null);
const musicStatus = ref<number | null>(null);

const TITLES: Record<AdminModule, string> = {
  overview: '数据概览',
  articles: '文章管理',
  about: '关于页维护',
  interaction: '互动管理',
  music: '曲库管理',
  playlists: '歌单管理',
  food: '食记管理',
  appearance: '背景管理',
  checkins: '打卡记录',
  users: '用户管理'
};

const loginHref = `/login?next=${encodeURIComponent('/admin')}`;

// 全局 toast：各模块通过 inject 汇报操作结果
const toast = ref('');
const toastKind = ref<'ok' | 'err'>('ok');
let toastTimer: ReturnType<typeof setTimeout> | null = null;

function notify(kind: 'ok' | 'err', text: string) {
  toastKind.value = kind;
  toast.value = text;
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => {
    toast.value = '';
  }, 3200);
}
provide(NOTIFY_KEY, notify);

/** 概览卡片跳转：数字状态进入隐藏筛选，文章/曲库可预置待审筛选 */
function jump(target: AdminModule, status?: number | string, tab?: InteractionTab) {
  if (target === 'articles') {
    articleStatus.value = typeof status === 'string' ? status : null;
  }
  if (target === 'interaction') {
    interactionTab.value = tab ?? 'comments';
    interactionStatus.value = typeof status === 'number' ? status : null;
  }
  if (target === 'music') {
    musicStatus.value = typeof status === 'number' ? status : null;
  }
  module.value = target;
}

function selectModule(target: AdminModule) {
  if (target === 'articles') articleStatus.value = null;
  if (target === 'interaction') {
    interactionTab.value = 'comments';
    interactionStatus.value = null;
  }
  if (target === 'music') musicStatus.value = null;
  module.value = target;
}

function handleLogout() {
  logout();
  router.push(loginHref);
}

onMounted(() => {
  void bootstrap();
});
</script>

<template>
  <div v-if="booting" class="a-boot">正在进入管理台…</div>

  <div v-else-if="!authed" class="a-gate">
    <div class="a-gate-card">
      <h1>站长管理台</h1>
      <p v-if="!loggedIn" class="a-gate-lead">
        管理台面向管理员账号开放。普通用户也可以登录站点，发布文章、上传音乐并管理自己的歌单。
      </p>
      <p v-else class="a-gate-lead">
        当前账号「{{ user?.nickname || user?.username }}」没有管理员权限，请切换管理员账号后再进入。
      </p>
      <div class="a-gate-ops">
        <RouterLink v-if="!loggedIn" class="a-btn a-btn-main" :to="loginHref">去登录</RouterLink>
        <button v-else type="button" class="a-btn a-btn-main" @click="handleLogout">切换账号</button>
        <RouterLink class="a-btn-ghost" to="/">返回站点</RouterLink>
      </div>
      <p class="a-gate-tip">本地开启 <code>BLOG_ADMIN_DEV_BYPASS</code> 时会自动进入免审核模式。</p>
    </div>
  </div>

  <div v-else class="a-shell">
    <AdminSidebar
      :module="module"
      :username="admin?.username"
      :dev-mode="devMode"
      @select="selectModule"
      @logout="handleLogout"
    />

    <main class="a-main">
      <header class="a-topbar">
        <div class="a-topbar-left">
          <h1 class="a-title">{{ TITLES[module] }}</h1>
          <span class="a-topbar-sub">小站内容与数据统一管理</span>
        </div>
        <div class="a-who">
          <span class="a-who-name">{{ admin?.username }}</span>
          <span v-if="devMode" class="a-dev">免审核</span>
          <RouterLink class="a-btn-ghost" to="/">返回站点</RouterLink>
        </div>
      </header>

      <StatsModule v-if="module === 'overview'" @jump="jump" />
      <ArticlesModule
        v-else-if="module === 'articles'"
        :key="articleStatus ?? 'all'"
        :preset-status="articleStatus"
      />
      <AboutModule v-else-if="module === 'about'" />
      <InteractionModule
        v-else-if="module === 'interaction'"
        :key="`${interactionTab}-${interactionStatus ?? 'all'}`"
        :preset-tab="interactionTab"
        :preset-status="interactionStatus"
      />
      <MusicModule
        v-else-if="module === 'music'"
        :key="musicStatus ?? 'all'"
        :preset-status="musicStatus"
      />
      <PlaylistModule v-else-if="module === 'playlists'" />
      <FoodModule v-else-if="module === 'food'" />
      <AppearanceModule v-else-if="module === 'appearance'" />
      <CheckinModule v-else-if="module === 'checkins'" />
      <UsersPlaceholder v-else-if="module === 'users'" />

      <div v-if="toast" class="a-toast" :class="'a-toast-' + toastKind">{{ toast }}</div>
    </main>
  </div>
</template>
