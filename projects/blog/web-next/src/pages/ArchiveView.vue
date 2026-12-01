<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import Sidebar from '@/components/Sidebar.vue';
import { collectTags, currentArticles, day, fetchArticles, POSTS_REFRESHED_EVENT, typeLabel, type ArticleSummary } from '@/lib/posts';

/**
 * 全站归档：时间轴视角记录整个小站的更新，
 * 不聚焦某个作者（个人作品在作者主页 /u/:id），强调站点整体的发布脉络。
 */
const posts = ref<ArticleSummary[]>([]);
const loading = ref(true);
const typeFilter = ref('all');

const tags = computed(() => collectTags(posts.value));
const since = computed(() => (posts.value.length ? day(posts.value[posts.value.length - 1].publishedAt ?? posts.value[posts.value.length - 1].createdAt) : ''));
const updatedAt = computed(() => (posts.value.length ? day(posts.value[0].publishedAt ?? posts.value[0].createdAt) : ''));

const authorCount = computed(() => new Set(posts.value.map((p) => p.authorUserId ?? p.authorName)).size);

const typeOptions = computed(() => {
  const counts = new Map<string, number>();
  for (const post of posts.value) counts.set(post.type, (counts.get(post.type) ?? 0) + 1);
  return [
    { key: 'all', label: '全部', count: posts.value.length },
    ...[...counts.entries()]
      .sort((a, b) => b[1] - a[1])
      .map(([key, count]) => ({ key, label: typeLabel(key), count }))
  ];
});

const filtered = computed(() =>
  typeFilter.value === 'all' ? posts.value : posts.value.filter((p) => p.type === typeFilter.value)
);

interface MonthGroup {
  key: string;
  label: string;
  items: ArticleSummary[];
}
interface YearGroup {
  year: number;
  count: number;
  months: MonthGroup[];
}

const years = computed(() => {
  const yearMap = new Map<number, Map<string, MonthGroup>>();
  for (const post of filtered.value) {
    const date = new Date(post.publishedAt ?? post.createdAt ?? 0);
    if (Number.isNaN(date.getTime())) continue;
    const year = date.getFullYear();
    const key = `${year}-${String(date.getMonth() + 1).padStart(2, '0')}`;
    let months = yearMap.get(year);
    if (!months) {
      months = new Map();
      yearMap.set(year, months);
    }
    let group = months.get(key);
    if (!group) {
      group = { key, label: `${date.getMonth() + 1} 月`, items: [] };
      months.set(key, group);
    }
    group.items.push(post);
  }
  return [...yearMap.entries()]
    .sort((a, b) => b[0] - a[0])
    .map(([year, months]) => ({
      year,
      count: [...months.values()].reduce((sum, g) => sum + g.items.length, 0),
      months: [...months.values()].sort((a, b) => b.key.localeCompare(a.key))
    }));
});

function postDay(post: ArticleSummary) {
  return day(post.publishedAt ?? post.createdAt).slice(5);
}

function authorLink(post: ArticleSummary) {
  return post.authorUserId ? `/u/${post.authorUserId}` : '';
}

function onPostsRefreshed() {
  posts.value = currentArticles();
  loading.value = false;
}

onMounted(async () => {
  addEventListener(POSTS_REFRESHED_EVENT, onPostsRefreshed);
  posts.value = await fetchArticles();
  loading.value = false;
});
</script>

<template>
  <div class="container layout page">
    <main class="main-col">
      <header class="page-head">
        <div class="head-block">
          <p class="eyebrow">SITE ARCHIVE</p>
          <h1>全站归档</h1>
          <p class="lead">小站的发布脉络：{{ posts.length }} 篇内容 · {{ authorCount }} 位作者 · 更新于 {{ updatedAt || '—' }}</p>
        </div>
        <dl class="stat-grid">
          <div class="stat">
            <dt>内容</dt>
            <dd>{{ posts.length }}</dd>
          </div>
          <div class="stat">
            <dt>作者</dt>
            <dd>{{ authorCount }}</dd>
          </div>
          <div class="stat">
            <dt>标签</dt>
            <dd>{{ tags.length }}</dd>
          </div>
          <div class="stat">
            <dt>起于</dt>
            <dd class="stat-date">{{ since || '—' }}</dd>
          </div>
        </dl>
      </header>

      <div class="filter-bar">
        <button
          v-for="opt in typeOptions"
          :key="opt.key"
          type="button"
          class="filter-chip"
          :class="{ active: typeFilter === opt.key }"
          @click="typeFilter = opt.key"
        >
          {{ opt.label }} <span class="chip-count">{{ opt.count }}</span>
        </button>
      </div>

      <p v-if="loading" class="empty">正在整理归档…</p>
      <p v-else-if="!years.length" class="empty">还没有内容。</p>

      <section v-for="group in years" :key="group.year" class="year">
        <div class="year-block">
          <span class="year-no">{{ group.year }}</span>
          <span class="year-count">{{ group.count }} 篇</span>
        </div>

        <div class="timeline">
          <section v-for="month in group.months" :key="month.key" class="month">
            <h3 class="month-label">
              <span class="month-dot" aria-hidden="true"></span>
              {{ month.label }}
              <span class="month-count">{{ month.items.length }}</span>
            </h3>
            <ul class="rows">
              <li v-for="post in month.items" :key="post.id || post.slug">
                <RouterLink class="row" :to="`/posts/${post.slug || post.id}`">
                  <time class="row-day">{{ postDay(post) }}</time>
                  <span class="row-title">{{ post.title }}</span>
                  <RouterLink
                    v-if="authorLink(post)"
                    class="row-author"
                    :to="authorLink(post)"
                    @click.stop
                  >{{ post.authorName }}</RouterLink>
                  <span class="tags">
                    <span v-for="tag in post.tags.slice(0, 2)" :key="tag" class="tag">#{{ tag }}</span>
                  </span>
                </RouterLink>
              </li>
            </ul>
          </section>
        </div>
      </section>
    </main>

    <Sidebar :post-count="posts.length" :tags="tags" :since="since" :updated-at="updatedAt" :recent="posts.slice(0, 2)" />
  </div>
</template>

<style scoped>
.page { padding-block: var(--sp-5) var(--sp-8); }

/* ---------- 页头：块状标题 + 统计四格 ---------- */
.page-head {
  display: flex;
  align-items: stretch;
  gap: var(--sp-4);
  flex-wrap: wrap;
  margin-bottom: var(--sp-4);
}
.head-block {
  flex: 1 1 320px;
  min-width: 0;
  padding: var(--sp-4) var(--sp-5);
  border: 1px solid var(--line);
  border-left: 3px solid var(--brand);
  border-radius: var(--radius-sm);
  background: var(--surface);
}
.eyebrow {
  margin: 0 0 6px;
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 4px;
  color: var(--ink-3);
}
.head-block h1 {
  margin: 0;
  font-size: var(--fs-h1);
  letter-spacing: 2px;
}
.lead {
  margin: 8px 0 0;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: var(--fs-small);
}
.stat-grid {
  flex: 0 0 auto;
  display: grid;
  grid-template-columns: repeat(4, minmax(64px, 1fr));
  gap: 10px;
  margin: 0;
}
.stat {
  display: grid;
  gap: 4px;
  place-items: center;
  padding: 12px 8px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--surface);
  text-align: center;
}
.stat dt {
  font-family: var(--font-ui);
  font-size: 11px;
  letter-spacing: 2px;
  color: var(--ink-3);
}
.stat dd {
  margin: 0;
  font-family: var(--font-mono);
  font-size: 20px;
  color: var(--ink);
}
.stat-date { font-size: 13px; }

/* ---------- 类型过滤条 ---------- */
.filter-bar {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: var(--sp-5);
}
.filter-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12.5px;
  cursor: pointer;
  transition: border-color 140ms linear, color 140ms linear, background 140ms linear;
}
.filter-chip:hover { border-color: var(--ink-3); }
.filter-chip.active {
  border-color: var(--brand);
  color: var(--brand-text);
  background: var(--surface-2);
}
.chip-count {
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--ink-3);
}

/* ---------- 年份块 + 时间轴 ---------- */
.year {
  display: grid;
  grid-template-columns: 108px 1fr;
  gap: var(--sp-4);
  margin-bottom: var(--sp-6);
}
.year-block {
  position: sticky;
  top: calc(var(--header-h) + 16px);
  display: grid;
  gap: 2px;
  align-content: start;
  padding: 14px 0;
  border-top: 2px solid var(--ink);
}
.year-no {
  font-family: var(--font-title);
  font-size: 30px;
  line-height: 1;
  color: var(--ink);
}
.year-count {
  font-family: var(--font-ui);
  font-size: 11px;
  letter-spacing: 1px;
  color: var(--ink-3);
}
.timeline {
  border-left: 1px solid var(--line);
  padding-left: var(--sp-4);
}
.month { margin-bottom: var(--sp-4); }
.month-label {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 8px;
  font-family: var(--font-ui);
  font-weight: 500;
  font-size: 13px;
  color: var(--ink-2);
}
.month-dot {
  position: absolute;
  left: calc(-1 * var(--sp-4) - 4.5px);
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--surface);
  border: 2px solid var(--brand);
}
.month-count {
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--ink-3);
}
.rows { list-style: none; margin: 0; padding: 0; }
.row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 8px 12px;
  border-radius: var(--radius-sm);
  color: var(--ink);
  text-decoration: none;
  transition: background 120ms linear;
}
.row:hover { background: var(--surface-2); }
.row-day {
  flex: 0 0 44px;
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 12px;
}
.row-title {
  flex: 1;
  min-width: 0;
  font-size: 15px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.row:hover .row-title { color: var(--brand-text); }
.row-author {
  flex: 0 0 auto;
  max-width: 96px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
  text-decoration: none;
  border-bottom: 1px dashed transparent;
}
.row-author:hover {
  color: var(--brand-text);
  border-bottom-color: var(--brand);
}
.tags { display: inline-flex; gap: 6px; flex: 0 0 auto; }
.tag {
  padding: 1px 7px;
  border-radius: 3px;
  background: var(--surface-2);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11px;
}
.empty { color: var(--ink-3); font-family: var(--font-ui); font-size: var(--fs-small); }

@media (max-width: 760px) {
  .page-head { flex-direction: column; }
  .stat-grid { grid-template-columns: repeat(4, 1fr); width: 100%; }
  .year { grid-template-columns: 1fr; }
  .year-block {
    position: static;
    flex-direction: row;
    display: flex;
    align-items: baseline;
    gap: 10px;
    padding: 6px 0;
    border-top: 1px solid var(--line);
  }
  .row-author, .tags { display: none; }
}
</style>
