<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import Sidebar from '@/components/Sidebar.vue';
import { collectTags, day, fetchArticles, groupByTag, type ArticleSummary } from '@/lib/posts';

const posts = ref<ArticleSummary[]>([]);
const loading = ref(true);

const tagGroups = computed(() => groupByTag(posts.value));
const tags = computed(() => collectTags(posts.value));
const since = computed(() => (posts.value.length ? day(posts.value[posts.value.length - 1].publishedAt ?? posts.value[posts.value.length - 1].createdAt) : ''));
const updatedAt = computed(() => (posts.value.length ? day(posts.value[0].publishedAt ?? posts.value[0].createdAt) : ''));

const href = (tag: string) => `/tags/${encodeURIComponent(tag)}`;

onMounted(async () => {
  posts.value = await fetchArticles();
  loading.value = false;
});
</script>

<template>
  <div class="container layout page">
    <main class="main-col">
      <div class="page-head">
        <h1>标签</h1>
        <span class="count">{{ tags.length }} 个</span>
        <p class="lead">一共 {{ posts.length }} 篇文章，散在这些标签里。</p>
      </div>

      <p v-if="loading" class="empty">正在收集标签…</p>
      <p v-else-if="!tagGroups.length" class="empty">还没有标签。</p>

      <div class="tag-grid">
        <section v-for="[tag, items] in tagGroups" :key="tag" class="tag-card card">
          <div class="tag-head">
            <RouterLink class="tag-name" :to="href(tag)">#{{ tag }}</RouterLink>
            <span class="tag-count">{{ items.length }} 篇</span>
          </div>
          <ul class="tag-posts">
            <li v-for="post in items.slice(0, 3)" :key="post.id || post.slug">
              <RouterLink :to="`/posts/${post.slug || post.id}`">
                <span class="t">{{ post.title }}</span>
                <time :datetime="day(post.publishedAt ?? post.createdAt)">{{ day(post.publishedAt ?? post.createdAt).slice(5) }}</time>
              </RouterLink>
            </li>
          </ul>
          <RouterLink v-if="items.length > 3" class="more" :to="href(tag)">还有 {{ items.length - 3 }} 篇 »</RouterLink>
        </section>
      </div>
    </main>

    <Sidebar :post-count="posts.length" :tags="tags" :since="since" :updated-at="updatedAt" :recent="posts.slice(0, 2)" />
  </div>
</template>

<style scoped>
.page { padding-block: var(--sp-5) var(--sp-8); }
.page-head { display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; margin-bottom: var(--sp-5); }
.page-head h1 { font-size: var(--fs-h1); margin: 0; }
.count { padding: 1px 9px; border-radius: var(--radius-full); background: var(--surface-2); color: var(--brand-text); font-family: var(--font-ui); font-size: var(--fs-caption); }
.lead { flex-basis: 100%; margin: 4px 0 0; color: var(--ink-2); font-family: var(--font-ui); font-size: var(--fs-small); }
.tag-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 16px; }
.tag-card { padding: 14px 16px 12px; }
.tag-head { display: flex; align-items: baseline; gap: 8px; margin-bottom: 8px; padding-bottom: 8px; border-bottom: 1px dashed var(--line); }
.tag-name { font-family: var(--font-title); font-size: 17px; color: var(--ink); text-decoration: none; }
.tag-name:hover { color: var(--brand-text); }
.tag-count { margin-left: auto; color: var(--ink-3); font-family: var(--font-mono); font-size: 11px; }
.tag-posts { list-style: none; margin: 0; padding: 0; }
.tag-posts a { display: flex; align-items: center; gap: 10px; padding: 4px 0; color: var(--ink-2); font-size: 13px; text-decoration: none; }
.tag-posts a:hover .t { color: var(--brand-text); }
.t { flex: 1; min-width: 0; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.tag-posts time { flex: 0 0 auto; color: var(--ink-3); font-family: var(--font-mono); font-size: 11px; }
.more { display: inline-block; margin-top: 6px; color: var(--ink-3); font-family: var(--font-ui); font-size: 11px; text-decoration: none; }
.more:hover { color: var(--brand-text); }
.empty { color: var(--ink-3); font-family: var(--font-ui); font-size: var(--fs-small); }
@media (max-width: 640px) { .tag-grid { grid-template-columns: 1fr; } }
</style>
