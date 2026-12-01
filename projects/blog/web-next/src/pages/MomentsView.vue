<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import Sidebar from '@/components/Sidebar.vue';
import MomentFeed from '@/components/islands/MomentFeed.vue';
import { collectTags, day, fetchArticles } from '@/lib/posts';

const posts = ref<Awaited<ReturnType<typeof fetchArticles>>>([]);

const tags = computed(() => collectTags(posts.value));
const since = computed(() => (posts.value.length ? day(posts.value[posts.value.length - 1].publishedAt ?? posts.value[posts.value.length - 1].createdAt) : ''));
const updatedAt = computed(() => (posts.value.length ? day(posts.value[0].publishedAt ?? posts.value[0].createdAt) : ''));

onMounted(async () => {
  posts.value = await fetchArticles();
});
</script>

<template>
  <div class="container layout page">
    <main class="main-col">
      <div class="page-head">
        <h1>动态</h1>
        <p class="lead">短一点的心情和碎片，像朋友圈那样。写下就出现在这里。</p>
      </div>

      <MomentFeed />
    </main>

    <Sidebar :post-count="posts.length" :tags="tags" :since="since" :updated-at="updatedAt" :recent="posts.slice(0, 2)" />
  </div>
</template>

<style scoped>
.page { padding-block: var(--sp-5) var(--sp-8); }
.page-head { display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; margin-bottom: var(--sp-5); }
.page-head h1 { font-size: var(--fs-h1); margin: 0; }
.lead { flex-basis: 100%; margin: 4px 0 0; color: var(--ink-2); font-family: var(--font-ui); font-size: var(--fs-small); }
</style>
