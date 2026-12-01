<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import PostCard from '@/components/PostCard.vue';
import Sidebar from '@/components/Sidebar.vue';
import { collectTags, day, fetchArticles, type ArticleSummary } from '@/lib/posts';

const route = useRoute();
const tag = computed(() => String(route.params.tag ?? ''));

const all = ref<ArticleSummary[]>([]);
const loading = ref(true);

const posts = computed(() => all.value.filter((post) => post.tags.includes(tag.value)));
const tags = computed(() => collectTags(all.value));
const since = computed(() => (all.value.length ? day(all.value[all.value.length - 1].publishedAt ?? all.value[all.value.length - 1].createdAt) : ''));
const updatedAt = computed(() => (all.value.length ? day(all.value[0].publishedAt ?? all.value[0].createdAt) : ''));

const lead = computed(() =>
  posts.value.length
    ? `最早 ${day(posts.value[posts.value.length - 1].publishedAt ?? posts.value[posts.value.length - 1].createdAt)}，最新 ${day(posts.value[0].publishedAt ?? posts.value[0].createdAt)}。`
    : '这个标签下还没有文章。'
);

onMounted(async () => {
  all.value = await fetchArticles();
  loading.value = false;
});
watch(tag, async () => {
  loading.value = true;
  all.value = await fetchArticles();
  loading.value = false;
});
</script>

<template>
  <div class="container layout page">
    <main class="main-col">
      <div class="page-head">
        <RouterLink class="back" to="/tags">← 全部标签</RouterLink>
        <h1>#{{ tag }}</h1>
        <span class="count">{{ posts.length }} 篇</span>
        <p class="lead">{{ lead }}</p>
      </div>

      <p v-if="loading" class="empty">正在整理文章…</p>
      <p v-else-if="!posts.length" class="empty">这个标签下还没有文章。</p>
      <div v-else class="cards">
        <PostCard v-for="post in posts" :key="post.id || post.slug" :post="post" />
      </div>
    </main>

    <Sidebar :post-count="all.length" :tags="tags" :since="since" :updated-at="updatedAt" :recent="all.slice(0, 2)" />
  </div>
</template>

<style scoped>
.page { padding-block: var(--sp-5) var(--sp-8); }
.page-head { display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; margin-bottom: var(--sp-5); }
.back { flex-basis: 100%; margin-bottom: 2px; color: var(--ink-3); font-family: var(--font-ui); font-size: 12px; text-decoration: none; }
.back:hover { color: var(--brand-text); }
.page-head h1 { font-size: var(--fs-h1); margin: 0; }
.count { padding: 1px 9px; border-radius: var(--radius-full); background: var(--surface-2); color: var(--brand-text); font-family: var(--font-ui); font-size: var(--fs-caption); }
.lead { flex-basis: 100%; margin: 4px 0 0; color: var(--ink-2); font-family: var(--font-ui); font-size: var(--fs-small); }
.cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 20px; }
.empty { color: var(--ink-3); font-family: var(--font-ui); font-size: var(--fs-small); }
@media (max-width: 640px) { .cards { grid-template-columns: 1fr; } }
</style>
