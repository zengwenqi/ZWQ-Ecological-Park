<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import Divider from '@/components/Divider.vue';
import { API_BASE } from '@/lib/api';
import { renderMarkdown } from '@/lib/markdown';

/** 管理台未维护时的内置默认文案 */
const DEFAULT_MD = [
  '这里是一个人的小站，记录技术、思考和一些没什么用的快乐。',
  '',
  '想做的事情很简单：把学到的东西写清楚，把喜欢的瞬间留下来。',
  '',
  '如果你也想留言、打卡、发弹幕，等我慢慢把这些做出来。'
].join('\n');

const loading = ref(true);
const contentMd = ref('');

/** 管理台维护过就以维护内容渲染，否则回退默认文案 */
const html = computed(() => renderMarkdown(contentMd.value.trim() ? contentMd.value : DEFAULT_MD).html);

onMounted(async () => {
  try {
    const res = await fetch(`${API_BASE}/blog/v1/pages/about`);
    const body = await res.json();
    if (body.code === 0 && typeof body.data?.contentMd === 'string') {
      contentMd.value = body.data.contentMd;
    }
  } catch {
    // 读取失败时静默回退默认文案
  } finally {
    loading.value = false;
  }
});
</script>

<template>
  <section class="container page">
    <h1>关于</h1>
    <Divider />
    <!-- eslint-disable-next-line vue/no-v-html -->
    <div v-if="!loading" class="prose about-prose" v-html="html"></div>
    <p v-else class="lead">正在加载…</p>
  </section>
</template>

<style scoped>
.page { padding-block: var(--sp-7) var(--sp-8); }
.lead { color: var(--ink-2); }
/* 首段作为导语展示，与旧版 lead 样式呼应 */
.about-prose :deep(> p:first-of-type) {
  color: var(--ink-2);
  font-size: 16px;
}
.about-prose :deep(img),
.about-prose :deep(video) {
  max-width: 100%;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
}
</style>
