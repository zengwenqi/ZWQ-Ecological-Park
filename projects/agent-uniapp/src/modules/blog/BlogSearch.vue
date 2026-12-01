<script setup lang="ts">
/** 全局搜索浮层：首页与各博客子页共用 */
import { computed, ref, watch } from 'vue'
import { navigate, routes } from '@/core/routes'
import { typeLabel } from './api'
import { blogState, loadArticles } from './store'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ (e: 'close'): void }>()

const keyword = ref('')

const results = computed(() => {
  const word = keyword.value.trim().toLowerCase()
  if (!word) return blogState.articles
  return blogState.articles.filter((article) => {
    const haystack = [article.title, article.description, ...(article.tags || [])].join(' ').toLowerCase()
    return haystack.includes(word)
  })
})

watch(
  () => props.open,
  (open) => {
    if (!open) return
    loadArticles()
    keyword.value = ''
  },
)

function close() {
  emit('close')
}

function pick(slug: string) {
  close()
  navigate(`${routes.blog.post}?slug=${encodeURIComponent(slug)}`)
}
</script>

<template>
  <view v-if="props.open" class="search-mask" @tap="close">
    <view class="search-panel" @tap.stop>
      <view class="search-panel__bar">
        <view class="ico-search" />
        <input
          v-model="keyword"
          class="search-panel__input"
          type="text"
          confirm-type="search"
          :focus="props.open"
          placeholder="搜索文章标题、简介或标签"
          placeholder-class="search-panel__placeholder"
        />
        <text class="search-panel__cancel" @tap="close">取消</text>
      </view>
      <scroll-view class="search-panel__list" scroll-y>
        <view
          v-for="article in results"
          :key="article.id || article.slug"
          class="search-panel__row"
          hover-class="search-panel__row--on"
          :hover-stay-time="60"
          @tap="pick(article.slug)"
        >
          <text class="search-panel__title">{{ article.title }}</text>
          <text class="search-panel__desc">{{ article.description || typeLabel(article.type) }}</text>
        </view>
        <view v-if="!results.length" class="search-panel__empty">没有匹配的文章</view>
      </scroll-view>
    </view>
  </view>
</template>

<style scoped lang="scss">
.search-mask {
  position: fixed;
  inset: 0;
  z-index: 1200;
  display: flex;
  justify-content: center;
  align-items: flex-start;
  padding: 12vh 16px 0;
  background: rgba(8, 10, 16, 0.45);
}

.search-panel {
  width: 100%;
  max-width: 520px;
  border-radius: 16px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.28);
  overflow: hidden;
}

.search-panel__bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 13px 14px;
  border-bottom: 1px solid var(--ah-line);
}

.ico-search {
  position: relative;
  width: 13px;
  height: 13px;
  flex-shrink: 0;
  border: 1.6px solid var(--ah-ink-2);
  border-radius: 50%;
}

.ico-search::after {
  content: '';
  position: absolute;
  right: -4px;
  bottom: -3px;
  width: 6px;
  height: 1.6px;
  border-radius: 1px;
  background: var(--ah-ink-2);
  transform: rotate(45deg);
}

.search-panel__input {
  flex: 1;
  height: 22px;
  font-size: 14px;
  color: var(--ah-ink);
}

.search-panel__placeholder {
  color: var(--ah-ink-3);
}

.search-panel__cancel {
  font-size: 13px;
  color: var(--ah-brand);
}

.search-panel__list {
  height: 52vh;
}

.search-panel__row {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 12px 14px;
  border-bottom: 1px solid var(--ah-line);
}

.search-panel__row--on {
  background: var(--ah-press);
}

.search-panel__title {
  font-size: 14px;
  font-weight: 500;
  color: var(--ah-ink);
}

.search-panel__desc {
  font-size: 11px;
  color: var(--ah-ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.search-panel__empty {
  padding: 28px 14px;
  text-align: center;
  font-size: 13px;
  color: var(--ah-ink-3);
}
</style>
