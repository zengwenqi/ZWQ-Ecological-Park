<script setup lang="ts">
import { onMounted, ref, watch } from 'vue';

interface Hit {
  url: string;
  title: string;
  excerpt: string;
  date?: string;
}

const props = withDefaults(
  defineProps<{
    variant?: 'sidebar' | 'page';
    placeholder?: string;
  }>(),
  { variant: 'sidebar', placeholder: '搜索文章…' }
);

const q = ref('');
const hits = ref<Hit[]>([]);
const total = ref(0);
const loading = ref(false);
const touched = ref(false);
const open = ref(false);
const error = ref('');

let mod: any = null;
let seq = 0;

/** 运行时加载构建产物里的 Pagefind 索引，避免 Vite 在打包阶段解析该路径 */
async function ensure() {
  if (mod) return mod;
  const importer = new Function('return import("/pagefind/pagefind.js")') as () => Promise<any>;
  mod = await importer();
  return mod;
}

async function run() {
  const term = q.value.trim();
  touched.value = true;
  if (!term) {
    hits.value = [];
    total.value = 0;
    open.value = false;
    return;
  }
  const current = ++seq;
  loading.value = true;
  error.value = '';
  try {
    const pagefind = await ensure();
    const search = await pagefind.search(term);
    if (current !== seq) return;
    const limit = props.variant === 'sidebar' ? 5 : 20;
    const data = await Promise.all(search.results.slice(0, limit).map((item: any) => item.data()));
    if (current !== seq) return;
    total.value = search.results.length;
    hits.value = data.map((item: any) => ({
      url: item.url,
      title: item.meta?.title ?? item.url,
      excerpt: item.excerpt ?? '',
      date: item.meta?.date ?? ''
    }));
    open.value = true;
  } catch {
    if (current !== seq) return;
    hits.value = [];
    total.value = 0;
    error.value = '搜索索引未生成：请先构建站点（npm run build）后用 preview 预览。';
    open.value = true;
  } finally {
    if (current === seq) loading.value = false;
  }
}

let timer: ReturnType<typeof setTimeout> | undefined;
watch(q, () => {
  clearTimeout(timer);
  timer = setTimeout(run, 200);
});

function clear() {
  q.value = '';
  hits.value = [];
  total.value = 0;
  open.value = false;
}

onMounted(() => {
  if (props.variant !== 'page') return;
  const preset = new URLSearchParams(location.search).get('q');
  if (preset) {
    q.value = preset;
    run();
  }
});
</script>

<template>
  <div class="search-box" :class="`v-${variant}`">
  <div class="field">
    <span class="ico" aria-hidden="true">⌕</span>
    <input
      v-model="q"
      type="search"
      :placeholder="placeholder"
      aria-label="搜索文章"
      @focus="hits.length && (open = true)"
      @keydown.enter="run"
      @keydown.esc="open = false"
    />
    <button v-if="q" class="clear" type="button" aria-label="清空" @click="clear">×</button>
  </div>

  <div v-if="variant === 'sidebar' && open" class="panel" @click="open = false">
    <p class="state" v-if="loading">搜索中…</p>
    <p class="state" v-else-if="error">{{ error }}</p>
    <p class="state" v-else-if="!hits.length">没有找到相关内容。</p>
    <template v-else>
      <a v-for="hit in hits" :key="hit.url" class="hit" :href="hit.url">
        <span class="hit-title" v-html="hit.title"></span>
        <span class="hit-excerpt" v-html="hit.excerpt"></span>
      </a>
      <a v-if="total > hits.length" class="more" :href="`/search?q=${encodeURIComponent(q)}`">
        共 {{ total }} 条结果，查看全部 »
      </a>
    </template>
  </div>

  <div v-else-if="variant === 'page'" class="results">
    <p class="state" v-if="loading">搜索中…</p>
    <p class="state" v-else-if="error">{{ error }}</p>
    <p class="state" v-else-if="touched && !hits.length">没有找到相关内容，换个关键词试试。</p>
    <p class="count" v-else-if="hits.length">共 {{ total }} 条结果</p>
    <a v-for="hit in hits" :key="hit.url" class="hit" :href="hit.url">
      <span class="hit-title" v-html="hit.title"></span>
      <span class="hit-excerpt" v-html="hit.excerpt"></span>
      <span v-if="hit.date" class="hit-date">{{ hit.date }}</span>
    </a>
  </div>
  </div>
</template>

<style scoped>
.search-box {
  position: relative;
}
.field {
  position: relative;
  display: flex;
  align-items: center;
}
.field input {
  width: 100%;
  height: 36px;
  padding: 0 34px 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: var(--fs-small);
  outline: none;
  transition: border-color 120ms linear, background 120ms linear;
}
.field input:focus {
  border-color: var(--brand);
  background: var(--surface);
}
.ico {
  position: absolute;
  right: 12px;
  color: var(--ink-3);
  font-size: 16px;
  pointer-events: none;
}
.clear {
  position: absolute;
  right: 32px;
  border: 0;
  background: transparent;
  color: var(--ink-3);
  font-size: 15px;
  cursor: pointer;
}
.v-page .field input {
  height: 46px;
  padding-inline: 16px 76px;
  font-size: 15px;
}
.v-page .ico {
  right: auto;
  left: 16px;
}
.v-page .clear {
  right: 14px;
}
.v-page .field input {
  padding-left: 42px;
}
.panel {
  position: absolute;
  z-index: 30;
  top: calc(100% + 6px);
  left: 0;
  right: 0;
  max-height: min(340px, 60vh);
  overflow: auto;
  padding: 6px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  box-shadow: var(--shadow-2, 0 8px 24px rgba(31, 31, 31, 0.12));
}
.hit {
  display: block;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  color: var(--ink);
}
.hit:hover {
  background: var(--surface-2);
}
.hit-title {
  display: block;
  font-size: 13px;
  line-height: 1.5;
}
.hit-excerpt {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  line-height: 1.6;
}
.hit-excerpt :deep(mark) {
  background: var(--surface-2);
  color: var(--brand-text);
  border-radius: 2px;
}
.more {
  display: block;
  padding: 8px 10px 6px;
  border-top: 1px dashed var(--line);
  color: var(--brand-text);
  font-family: var(--font-ui);
  font-size: 12px;
}
.results {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-top: 14px;
}
.results .hit {
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}
.results .hit-title {
  font-size: 16px;
  font-weight: 500;
}
.results .hit-excerpt {
  margin-top: 4px;
  font-size: 13px;
}
.hit-date {
  display: block;
  margin-top: 6px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
}
.state {
  margin: 0;
  padding: 10px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
  line-height: 1.7;
}
.count {
  margin: 0 0 8px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
}
</style>
