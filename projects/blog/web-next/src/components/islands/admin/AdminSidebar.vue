<script setup lang="ts">
import type { AdminModule } from './types';

defineProps<{ module: AdminModule; username?: string; devMode?: boolean }>();
defineEmits<{
  (e: 'select', value: AdminModule): void;
  (e: 'logout'): void;
}>();

interface NavItem {
  key: AdminModule;
  icon: string;
  label: string;
  hint?: string;
}

// 图标用 font-mono 文本字符，不用 emoji
const groups: { title: string; items: NavItem[] }[] = [
  {
    title: '站点',
    items: [
      { key: 'overview', icon: '▦', label: '数据概览' },
      { key: 'appearance', icon: '▧', label: '背景管理' }
    ]
  },
  { title: '内容', items: [{ key: 'articles', icon: '▤', label: '文章管理' }, { key: 'about', icon: '◈', label: '关于页维护' }] },
  {
    title: '互动',
    items: [
      { key: 'interaction', icon: '❝', label: '互动管理' },
      { key: 'checkins', icon: '✓', label: '打卡记录' }
    ]
  },
  {
    title: '音乐',
    items: [
      { key: 'music', icon: '♫', label: '曲库管理' },
      { key: 'playlists', icon: '≡', label: '歌单管理' }
    ]
  },
  {
    title: '生活',
    items: [{ key: 'food', icon: '◍', label: '食记管理' }]
  },
  {
    title: '系统',
    items: [{ key: 'users', icon: '○', label: '用户管理', hint: 'OIDC 后开放' }]
  }
];
</script>

<template>
  <aside class="a-side" aria-label="管理模块">
    <RouterLink class="a-side-logo" to="/">
      <span class="a-side-dot" aria-hidden="true"></span>
      <span>小站管理台</span>
    </RouterLink>

    <nav class="a-side-nav">
      <div v-for="group in groups" :key="group.title" class="a-side-group">
        <p class="a-side-group-title">{{ group.title }}</p>
        <button
          v-for="item in group.items"
          :key="item.key"
          type="button"
          class="a-side-item"
          :class="{ active: module === item.key }"
          @click="$emit('select', item.key)"
        >
          <span class="a-side-icon" aria-hidden="true">{{ item.icon }}</span>
          <span class="a-side-label">{{ item.label }}</span>
          <span v-if="item.hint" class="a-side-hint">{{ item.hint }}</span>
        </button>
      </div>
    </nav>

    <div class="a-side-foot">
      <span class="a-side-who">
        <span class="a-side-name">{{ username || '未登录' }}</span>
        <span v-if="devMode" class="a-dev">免审核</span>
      </span>
      <button v-if="!devMode" type="button" class="a-side-logout" @click="$emit('logout')">退出登录</button>
    </div>
  </aside>
</template>
