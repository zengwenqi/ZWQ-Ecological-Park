<script setup lang="ts">
import { onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import MusicPlaza from '@/components/islands/MusicPlaza.vue';
import MusicHub from '@/components/islands/MusicHub.vue';
import { isDark } from '@/stores/theme';

/**
 * 音乐页双入口：
 * - 音乐广场：发现向，按单曲逛、点播、收藏、加歌单（默认页）
 * - 我的歌单：歌单库，管理自建/我喜欢/公开歌单
 */
const route = useRoute();
const router = useRouter();
const tab = ref<'plaza' | 'mine'>('plaza');

const tabs = [
  { key: 'plaza', label: '音乐广场' },
  { key: 'mine', label: '我的歌单' }
] as const;

function switchTab(key: 'plaza' | 'mine') {
  tab.value = key;
  router.replace({ query: { ...route.query, tab: key } });
}

watch(
  () => route.query.tab,
  (value) => {
    if (value === 'mine' || value === 'plaza') tab.value = value;
  },
  { immediate: true }
);

onMounted(() => {
  // 页面标题按页签联动
  watch(tab, (value) => {
    document.title = value === 'plaza' ? '音乐广场 · 小站' : '我的歌单 · 小站';
  }, { immediate: true });
});
</script>

<template>
  <div class="music-page" :data-theme="isDark ? 'dark' : 'light'">
    <header class="music-head">
      <p class="eyebrow">MUSIC</p>
      <div class="head-row">
        <h1>音乐</h1>
        <nav class="tab-bar" aria-label="音乐分区">
          <button
            v-for="item in tabs"
            :key="item.key"
            type="button"
            class="tab"
            :class="{ active: tab === item.key }"
            @click="switchTab(item.key)"
          >{{ item.label }}</button>
        </nav>
      </div>
      <p class="sub">
        {{ tab === 'plaza'
          ? '广场上架了全站可播的曲目：挑着听、点亮红心收藏，或把喜欢的歌收进自己的歌单。'
          : '按歌单管理：我喜欢的音乐、自建歌单与站长公开歌单，登录后可编辑。' }}
      </p>
    </header>

    <KeepAlive>
      <MusicPlaza v-if="tab === 'plaza'" />
      <MusicHub v-else />
    </KeepAlive>
  </div>
</template>

<style scoped>
.music-head {
  padding: var(--sp-2) 0 var(--sp-4);
}
.eyebrow {
  margin: 0 0 8px;
  font-family: var(--font-ui);
  font-size: 11px;
  letter-spacing: 6px;
  color: var(--ink-3);
}
.head-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-4);
  flex-wrap: wrap;
}
.head-row h1 {
  font-size: 34px;
  letter-spacing: 2px;
}
.tab-bar {
  display: inline-flex;
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
}
.tab {
  padding: 7px 20px;
  border: 0;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 13px;
  cursor: pointer;
  transition: background 140ms linear, color 140ms linear;
}
.tab:hover {
  color: var(--ink);
}
.tab.active {
  background: var(--ink);
  color: var(--surface);
}
.sub {
  margin: 10px 0 0;
  max-width: 720px;
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.8;
  color: var(--ink-2);
}
</style>
