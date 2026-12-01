<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { API_BASE } from '@/lib/api';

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

/** 首页按「多久以前」展示，超过 30 天才退回具体日期 */
function relative(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return day(value);
  const minutes = Math.floor((Date.now() - date.getTime()) / 60000);
  if (minutes < 1) return '刚刚';
  if (minutes < 60) return `${minutes} 分钟前`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} 小时前`;
  // 按自然日计算「几天前」，避免 7 天零几小时被算成 8 天或退回日期
  const dayStart = (d: Date) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
  const days = Math.round((dayStart(new Date()) - dayStart(date)) / 86400000);
  if (days <= 30) return `${days} 天前`;
  return day(value);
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
  <p v-else-if="!items.length" class="empty">最近还没有动态，<RouterLink to="/moments">去记录一条 →</RouterLink></p>
  <template v-else>
    <RouterLink v-for="moment in items" :key="moment.id" class="card moment" to="/moments">
      <p class="moment-date">
        <time :datetime="moment.createdAt" :title="day(moment.createdAt)">{{ relative(moment.createdAt) }}</time><template v-if="moment.mood"> · {{ moment.mood }}</template>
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
    </RouterLink>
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
.empty a {
  color: var(--ink-2);
  text-decoration: none;
  border-bottom: 1px dashed var(--ink-3);
}
</style>
