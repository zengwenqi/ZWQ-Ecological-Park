<script setup lang="ts">
import { onMounted, ref } from 'vue';

interface Moment {
  id: string;
  content: string;
  images: string[];
  mood: string | null;
  createdAt: string;
}

interface MomentPage {
  total: number;
  items: Moment[];
}

const API_BASE = (import.meta.env.PUBLIC_BLOG_API ?? 'http://localhost:8090').replace(/\/$/, '');
const items = ref<Moment[]>([]);
const loading = ref(true);
const failed = ref(false);

/** 统一按本地日期展示，避免 toISOString 的时区偏移 */
function day(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value.slice(0, 10);
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const dateOfMonth = String(date.getDate()).padStart(2, '0');
  return `${date.getFullYear()}-${month}-${dateOfMonth}`;
}

onMounted(async () => {
  try {
    const response = await fetch(`${API_BASE}/blog/v1/moments?page=1&size=3`);
    const payload = await response.json().catch(() => ({}));
    if (!response.ok || payload.code !== 0) throw new Error(payload.message ?? '加载失败');
    items.value = payload.data.items ?? [];
  } catch {
    failed.value = true;
  } finally {
    loading.value = false;
  }
});
</script>

<template>
  <p v-if="loading" class="empty">正在捞最近的动态…</p>
  <p v-else-if="failed" class="empty">动态暂时没有接通，稍后再来看看。</p>
  <p v-else-if="!items.length" class="empty">还没有动态。</p>
  <template v-else>
    <a v-for="moment in items" :key="moment.id" class="card moment" href="/moments/">
      <p class="moment-date">
        {{ day(moment.createdAt) }}<template v-if="moment.mood"> · {{ moment.mood }}</template>
      </p>
      <p class="moment-body">{{ moment.content }}</p>
      <div v-if="moment.images.length" class="shots">
        <img
          v-for="(src, index) in moment.images.slice(0, 3)"
          :key="src + index"
          :src="src"
          alt="动态配图"
          loading="lazy"
        />
        <span v-if="moment.images.length > 3" class="more">+{{ moment.images.length - 3 }}</span>
      </div>
    </a>
  </template>
</template>

<style scoped>
.card {
  background: var(--surface);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-1);
}
.moment {
  display: block;
  padding: 14px 16px;
  color: var(--ink);
  transition: transform 200ms var(--ease-out), box-shadow 200ms var(--ease-out);
}
.moment:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-2);
}
.moment-date {
  margin: 0 0 6px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: var(--fs-caption);
}
.moment-body {
  margin: 0;
  font-size: 14px;
  line-height: 1.7;
  color: var(--ink-2);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.shots {
  display: flex;
  gap: 6px;
  margin-top: 10px;
  align-items: center;
}
.shots img {
  width: 56px;
  height: 56px;
  border-radius: var(--radius-sm);
  object-fit: cover;
}
.more {
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-3);
}
.empty {
  margin: 0;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: var(--fs-small);
}
</style>
