<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { apiGet } from '@/api/client';
import type { WritingPage } from '@/api/types';
import ArticleRow from '@/components/ArticleRow.vue';
import SkeletonBlock from '@/components/SkeletonBlock.vue';
import { linksState } from '@/stores/links';

// 博客地址由后端运行时下发，未配置则隐藏外链
const BLOG_URL = computed(() => linksState.data.blogUrl);
const SIZE = 10;

const route = useRoute();
const router = useRouter();

const data = ref<WritingPage | null>(null);
const loading = ref(true);
const error = ref<string | null>(null);

function firstQuery(value: unknown): string {
  if (Array.isArray(value)) {
    return typeof value[0] === 'string' ? value[0] : '';
  }
  return typeof value === 'string' ? value : '';
}

const page = ref(Math.max(1, Number(firstQuery(route.query.page)) || 1));

const totalPages = computed(() => {
  if (!data.value) {
    return 1;
  }
  return Math.max(1, Math.ceil(data.value.total / SIZE));
});

const staleText = computed(() => {
  if (!data.value?.stale) {
    return '';
  }
  return data.value.source === 'snapshot'
    ? '博客暂时不可用，展示的是打包快照，内容可能不是最新。'
    : '博客暂时不可用，展示的是最近一次缓存，内容可能不是最新。';
});

const fetchedLabel = computed(() => {
  const value = data.value?.fetchedAt;
  return value ? value.slice(0, 16).replace('T', ' ') : '';
});

async function load(target: number): Promise<void> {
  loading.value = true;
  error.value = null;
  try {
    const result = await apiGet<WritingPage>(`/writing?page=${target}&size=${SIZE}`);
    data.value = result;
    page.value = result.page || target;
  } catch (err) {
    error.value = err instanceof Error ? err.message : '文章列表加载失败';
  } finally {
    loading.value = false;
  }
}

function go(target: number): void {
  if (target < 1 || target > totalPages.value || target === page.value) {
    return;
  }
  void router.push({ query: { ...route.query, page: String(target) } });
}

watch(
  () => firstQuery(route.query.page),
  (raw) => {
    const next = Math.max(1, Number(raw) || 1);
    if (next !== page.value || !data.value) {
      void load(next);
    }
  }
);

onMounted(() => {
  void load(page.value);
});
</script>

<template>
  <div class="writing-page">
    <header class="container page-head">
      <p class="mono eyebrow">WRITING</p>
      <div class="head-row">
        <h1 class="heading">文章</h1>
        <a v-if="BLOG_URL" :href="BLOG_URL" class="blog-link" target="_blank" rel="noopener noreferrer">
          打开博客
          <span aria-hidden="true">↗</span>
        </a>
      </div>
      <p class="lead">
        来自小站博客的技术与生活记录。门户只做索引，正文与评论在博客里。
      </p>
    </header>

    <section class="container">
      <div v-if="staleText" class="notice stale-note">
        <span>
          {{ staleText }}
          <template v-if="fetchedLabel">（缓存于 {{ fetchedLabel }}）</template>
        </span>
        <a v-if="BLOG_URL" :href="BLOG_URL" class="inline-link" target="_blank" rel="noopener noreferrer">
          打开博客
        </a>
      </div>

      <div v-if="error" class="notice notice-error">
        <span>文章暂时取不到：{{ error }}</span>
        <button type="button" class="inline-link" @click="load(page)">重试</button>
      </div>

      <div v-if="loading" class="article-skeleton">
        <div v-for="n in 6" :key="n" class="article-skeleton-row">
          <SkeletonBlock width="64px" height="11px" />
          <div>
            <SkeletonBlock width="52%" height="17px" />
            <div class="skeleton-gap">
              <SkeletonBlock width="84%" height="12px" />
            </div>
          </div>
          <SkeletonBlock width="42px" height="11px" />
        </div>
      </div>

      <template v-else-if="data">
        <div v-if="data.items.length" class="article-list">
          <ArticleRow v-for="item in data.items" :key="item.id" :item="item" />
        </div>
        <div v-else class="empty">还没有发布文章。</div>

        <nav
          v-if="totalPages > 1 && data.source !== 'snapshot'"
          class="pager"
          aria-label="文章分页"
        >
          <button type="button" class="pager-btn" :disabled="page <= 1" @click="go(page - 1)">
            ← 上一页
          </button>
          <span class="mono pager-state">第 {{ page }} / {{ totalPages }} 页</span>
          <button
            type="button"
            class="pager-btn"
            :disabled="page >= totalPages"
            @click="go(page + 1)"
          >
            下一页 →
          </button>
        </nav>
      </template>

      <div v-else-if="!error" class="empty">文章暂时取不到。</div>
    </section>
  </div>
</template>

<style scoped>
.page-head {
  padding-block: clamp(56px, 7vw, 88px) 32px;
}

.eyebrow {
  font-size: 11px;
  margin-bottom: 14px;
}

.head-row {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 16px;
}

.heading {
  font-size: var(--fs-h1);
  letter-spacing: -0.03em;
}

.blog-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--ink-2);
  font-size: var(--fs-small);
  transition: color 160ms ease, gap 160ms ease;
}

.blog-link:hover {
  color: var(--ink);
  gap: 10px;
}

.lead {
  max-width: 58ch;
  margin-top: 16px;
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.8;
}

.stale-note {
  margin-bottom: 16px;
  border-color: color-mix(in srgb, var(--accent) 28%, transparent);
  background: var(--accent-weak);
  color: var(--ink-2);
}

.notice-error {
  margin-bottom: 16px;
}

.inline-link {
  color: inherit;
  font-size: 12px;
  text-decoration: underline;
  text-underline-offset: 3px;
}

.article-list {
  border-top: 1px solid var(--line);
}

.article-skeleton {
  padding-top: 8px;
  border-top: 1px solid var(--line);
}

.article-skeleton-row {
  display: grid;
  grid-template-columns: 92px minmax(0, 1fr) auto;
  gap: 20px;
  padding: 20px 6px;
  border-bottom: 1px solid var(--line);
}

.skeleton-gap {
  margin-top: 8px;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 24px;
  padding: 36px 0 clamp(48px, 7vw, 88px);
}

.pager-btn {
  padding: 7px 16px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-size: 13px;
  transition: color 160ms ease, border-color 160ms ease;
}

.pager-btn:hover:not(:disabled) {
  color: var(--ink);
  border-color: var(--ink-3);
}

.pager-btn:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.pager-state {
  font-size: 10px;
  color: var(--ink-3);
}

.empty {
  margin-bottom: 64px;
}

@media (max-width: 640px) {
  .article-skeleton-row {
    grid-template-columns: 1fr;
    gap: 8px;
  }

  .article-skeleton-row > :first-child,
  .article-skeleton-row > :last-child {
    display: none;
  }

  .pager {
    gap: 14px;
  }
}
</style>
