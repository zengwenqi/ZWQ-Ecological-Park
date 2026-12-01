<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { call, message } from './useAdminAuth';
import type { StatsView } from './types';

const emit = defineEmits<{
  (
    e: 'jump',
    module: 'interaction' | 'music' | 'articles' | 'playlists' | 'checkins',
    status?: number | string,
    tab?: 'comments' | 'barrage' | 'moments'
  ): void;
}>();

const stats = ref<StatsView | null>(null);
const loading = ref(false);
const failed = ref(false);

async function load() {
  loading.value = true;
  failed.value = false;
  try {
    stats.value = (await call('/blog/v1/admin/stats')) as StatsView;
  } catch (e) {
    failed.value = true;
    console.warn(message(e, '概览加载失败'));
  } finally {
    loading.value = false;
  }
}

onMounted(load);

function num(value: number | undefined) {
  return loading.value || !stats.value ? '—' : value;
}
</script>

<template>
  <section class="a-stats">
    <div v-if="failed" class="a-empty">
      概览加载失败，
      <button type="button" class="a-link" @click="load">重试</button>
    </div>

    <div v-else class="a-stat-grid">
      <button type="button" class="a-stat-card" @click="emit('jump', 'interaction', undefined, 'moments')">
        <span class="a-stat-num">{{ num(stats?.moments) }}</span>
        <span class="a-stat-label">动态</span>
        <span
          v-if="stats?.hiddenMoments"
          class="a-stat-sub"
          @click.stop="emit('jump', 'interaction', 0, 'moments')"
        >隐藏 {{ stats.hiddenMoments }} 条</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'interaction', undefined, 'comments')">
        <span class="a-stat-num">{{ num(stats?.comments) }}</span>
        <span class="a-stat-label">评论</span>
        <span
          v-if="stats?.hiddenComments"
          class="a-stat-sub"
          @click.stop="emit('jump', 'interaction', 0, 'comments')"
        >隐藏 {{ stats.hiddenComments }} 条</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'interaction', undefined, 'barrage')">
        <span class="a-stat-num">{{ num(stats?.barrages) }}</span>
        <span class="a-stat-label">弹幕</span>
        <span
          v-if="stats?.hiddenBarrages"
          class="a-stat-sub"
          @click.stop="emit('jump', 'interaction', 0, 'barrage')"
        >隐藏 {{ stats.hiddenBarrages }} 条</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'articles')">
        <span class="a-stat-num">{{ num(stats?.articles) }}</span>
        <span class="a-stat-label">文章</span>
        <span
          v-if="stats?.pendingArticles"
          class="a-stat-sub"
          @click.stop="emit('jump', 'articles', 'review')"
        >待审 {{ stats.pendingArticles }} 篇</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'music')">
        <span class="a-stat-num">{{ num(stats?.musicTracks) }}</span>
        <span class="a-stat-label">曲库</span>
        <span
          v-if="stats?.pendingMusic"
          class="a-stat-sub"
          @click.stop="emit('jump', 'music', 0)"
        >待审 {{ stats.pendingMusic }} 首</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'playlists')">
        <span class="a-stat-num">{{ num(stats?.playlists) }}</span>
        <span class="a-stat-label">歌单</span>
      </button>

      <button type="button" class="a-stat-card" @click="emit('jump', 'checkins')">
        <span class="a-stat-num">{{ num(stats?.checkins) }}</span>
        <span class="a-stat-label">打卡</span>
      </button>

      <div class="a-stat-card a-stat-plain">
        <span class="a-stat-num">{{ num(stats?.likes) }}</span>
        <span class="a-stat-label">点赞</span>
      </div>

      <div class="a-stat-card a-stat-plain">
        <span class="a-stat-num">{{ num(stats?.follows) }}</span>
        <span class="a-stat-label">关注</span>
      </div>

      <button type="button" class="a-stat-card a-stat-plain" title="刷新概览" @click="load">
        <span class="a-stat-num">{{ loading ? '…' : '↻' }}</span>
        <span class="a-stat-label">刷新概览</span>
      </button>
    </div>

    <p class="a-stats-tip">数字点击可直接进入对应模块；「隐藏 N 条」「待审 N」进入该模块对应的筛选。</p>
  </section>
</template>
