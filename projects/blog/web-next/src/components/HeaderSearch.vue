<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { collectTags, day, fetchArticles, searchArticles, type ArticleSummary } from '@/lib/posts';
import { closeSearch, searchOpen, searchQuery } from '@/lib/headerSearch';

/**
 * 顶栏搜索浮层：替代独立搜索页。
 * - 空词聚焦：智能推荐（热门文章 + 热门标签）
 * - 输入词：本地加权实时匹配（标题 > 描述 > 标签）
 */
const router = useRouter();
const inputEl = ref<HTMLInputElement | null>(null);
const articles = ref<ArticleSummary[]>([]);
const loaded = ref(false);

const query = computed(() => searchQuery.value.trim());
const results = computed(() => {
  if (!query.value) return [];
  return searchArticles(articles.value, query.value).slice(0, 8);
});
const hotPosts = computed(() => articles.value.slice(0, 6));
const hotTags = computed(() => collectTags(articles.value).slice(0, 10));

const isQuery = computed(() => query.value.length > 0);
const hasResults = computed(() => results.value.length > 0);

let ensureTimer: ReturnType<typeof setTimeout> | undefined;

/** 打开时预载文章索引（有缓存时即时命中） */
async function ensureArticles() {
  if (loaded.value) return;
  loaded.value = true;
  try {
    articles.value = await fetchArticles();
  } catch {
    loaded.value = false;
  }
}

watch(searchOpen, async (open) => {
  if (open) {
    await nextTick();
    inputEl.value?.focus();
    ensureArticles();
  }
});

function go(url: string) {
  closeSearch();
  router.push(url);
}

function goTag(tag: string) {
  go(`/tags/${encodeURIComponent(tag)}`);
}

function onInput(event: Event) {
  searchQuery.value = (event.target as HTMLInputElement).value;
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    closeSearch();
  } else if (event.key === 'Enter' && results.value.length) {
    go(`/posts/${results.value[0].slug || results.value[0].id}`);
  }
}

function onBackdropKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') closeSearch();
}

onMounted(() => {
  document.addEventListener('keydown', onBackdropKeydown);
});

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onBackdropKeydown);
  clearTimeout(ensureTimer);
});
</script>

<template>
  <Teleport to="body">
    <Transition name="search-pop">
      <div v-if="searchOpen" class="search-layer" @click.self="closeSearch()">
        <div class="search-panel" role="dialog" aria-label="站内搜索">
          <div class="search-bar">
            <svg viewBox="0 0 24 24" width="17" height="17" aria-hidden="true">
              <circle cx="11" cy="11" r="7" fill="none" stroke="currentColor" stroke-width="1.7"></circle>
              <path d="m16.5 16.5 4 4" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"></path>
            </svg>
            <input
              ref="inputEl"
              :value="searchQuery"
              type="search"
              placeholder="搜索文章、标签…"
              autocomplete="off"
              @input="onInput"
              @keydown="onKeydown"
            />
            <kbd class="key">ESC</kbd>
          </div>

          <!-- 输入词：实时智能推荐 -->
          <div v-if="isQuery" class="search-body">
            <p v-if="hasResults" class="sec-label">匹配结果</p>
            <button
              v-for="post in results"
              :key="post.id || post.slug"
              type="button"
              class="hit"
              @click="go(`/posts/${post.slug || post.id}`)"
            >
              <span class="hit-title">{{ post.title }}</span>
              <span class="hit-excerpt">{{ post.description || post.tags.map((t) => `#${t}`).join(' ') }}</span>
              <span class="hit-date">{{ day(post.publishedAt ?? post.createdAt) }}</span>
            </button>
            <p v-if="!hasResults" class="empty">没有找到「{{ query }}」相关的内容，换个关键词试试。</p>
          </div>

          <!-- 空词：智能推荐 -->
          <div v-else class="search-body">
            <p class="sec-label">最近更新</p>
            <button
              v-for="post in hotPosts"
              :key="post.id || post.slug"
              type="button"
              class="hit"
              @click="go(`/posts/${post.slug || post.id}`)"
            >
              <span class="hit-title">{{ post.title }}</span>
              <span class="hit-excerpt">{{ post.description || post.tags.map((t) => `#${t}`).join(' ') }}</span>
              <span class="hit-date">{{ day(post.publishedAt ?? post.createdAt) }}</span>
            </button>
            <template v-if="hotTags.length">
              <p class="sec-label">热门标签</p>
              <div class="tag-row">
                <button
                  v-for="tag in hotTags"
                  :key="tag"
                  type="button"
                  class="tag-chip"
                  @click="goTag(tag)"
                >#{{ tag }}</button>
              </div>
            </template>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.search-layer {
  position: fixed;
  inset: 0;
  z-index: 90;
  display: flex;
  justify-content: center;
  padding: calc(var(--header-h) + 40px) 20px 20px;
  background: rgba(0, 0, 0, 0.34);
  backdrop-filter: blur(4px);
}
.search-panel {
  width: min(620px, 94vw);
  max-height: min(560px, 78vh);
  display: flex;
  flex-direction: column;
  align-self: flex-start;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface);
  box-shadow: 0 24px 64px rgba(0, 0, 0, 0.28);
  overflow: hidden;
}
.search-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 15px 18px;
  border-bottom: 1px solid var(--line);
}
.search-bar svg {
  flex: 0 0 auto;
  color: var(--ink-3);
}
.search-bar input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 15px;
}
.search-bar input::placeholder {
  color: var(--ink-3);
}
.key {
  flex: 0 0 auto;
  padding: 2px 8px;
  border: 1px solid var(--line);
  border-radius: 5px;
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 11px;
}
.search-body {
  overflow: auto;
  padding: 10px 12px 14px;
  scrollbar-width: thin;
}
.sec-label {
  margin: 8px 6px 6px;
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 2px;
}
.hit {
  display: grid;
  gap: 3px;
  width: 100%;
  padding: 9px 12px;
  border: 0;
  border-radius: var(--radius-md);
  background: transparent;
  text-align: left;
  cursor: pointer;
  transition: background 120ms linear;
}
.hit:hover {
  background: var(--surface-2);
}
.hit-title {
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 14px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.hit-excerpt {
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 1;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.hit-date {
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 11px;
}
.tag-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 2px 6px 6px;
}
.tag-chip {
  padding: 4px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
  transition: border-color 120ms linear, color 120ms linear, background 120ms linear;
}
.tag-chip:hover {
  border-color: var(--brand);
  color: var(--brand-text);
  background: var(--surface-2);
}
.empty {
  margin: 16px 6px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.7;
}
.search-pop-enter-active,
.search-pop-leave-active {
  transition: opacity 160ms ease;
}
.search-pop-enter-active .search-panel,
.search-pop-leave-active .search-panel {
  transition: transform 200ms var(--ease-out), opacity 200ms ease;
}
.search-pop-enter-from,
.search-pop-leave-to {
  opacity: 0;
}
.search-pop-enter-from .search-panel,
.search-pop-leave-to .search-panel {
  transform: translateY(-12px) scale(0.98);
  opacity: 0;
}
</style>
