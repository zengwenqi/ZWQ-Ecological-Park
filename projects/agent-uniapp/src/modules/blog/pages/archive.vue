<script setup lang="ts">
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import { navigate, routes } from '@/core/routes'
import { formatDate } from '@/core/format'
import { blogState, loadArticles } from '../store'
import { ARTICLE_TYPES } from '../api'

const type = ref('all')

const groups = computed(() => {
  const list = type.value === 'all'
    ? blogState.articles
    : blogState.articles.filter((article) => article.type === type.value)
  const map = new Map<string, { key: string; label: string; items: typeof blogState.articles }>()
  list.forEach((article) => {
    const date = new Date(article.publishedAt || article.createdAt || 0)
    const key = `${date.getFullYear()}-${date.getMonth() + 1}`
    const label = `${date.getFullYear()} 年 ${date.getMonth() + 1} 月`
    const group = map.get(key) || { key, label, items: [] }
    group.items.push(article)
    map.set(key, group)
  })
  return [...map.values()].sort((a, b) => b.key.localeCompare(a.key))
})

onShow(() => {
  loadArticles()
})

function openPost(slug: string) {
  navigate(`${routes.blog.post}?slug=${encodeURIComponent(slug)}`)
}
</script>

<template>
  <view class="ah-page">
    <AppLoading v-if="blogState.loading && !blogState.articles.length" />
    <AppError
      v-else-if="blogState.error && !blogState.articles.length"
      :message="blogState.error"
      @retry="loadArticles(true)"
    />
    <AppEmpty v-else-if="!blogState.articles.length" text="暂无归档内容" />

    <view v-else class="groups">
      <view class="types">
        <text class="type" :class="{ 'type--on': type === 'all' }" @tap="type = 'all'">全部</text>
        <text
          v-for="item in ARTICLE_TYPES"
          :key="item.key"
          class="type"
          :class="{ 'type--on': type === item.key }"
          @tap="type = item.key"
        >{{ item.label }}</text>
      </view>

      <AppEmpty v-if="!groups.length" :text="type === 'all' ? '暂无归档内容' : '这个类型下还没有文章'" />

      <view v-for="group in groups" :key="group.key" class="group">
        <text class="group__title">{{ group.label }}</text>
        <view class="group__list">
          <view
            v-for="article in group.items"
            :key="article.id || article.slug"
            class="row"
            hover-class="row--active"
            :hover-stay-time="60"
            @tap="openPost(article.slug)"
          >
            <text class="row__date">{{ formatDate(article.publishedAt || article.createdAt) }}</text>
            <text class="row__title ah-ellipsis">{{ article.title }}</text>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
.groups {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.types {
  display: flex;
  gap: 8px;
}

.type {
  padding: 4px 12px;
  border-radius: 999px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 12px;
  color: var(--ah-ink-2);
}

.type--on {
  background: var(--ah-brand-soft);
  border-color: transparent;
  color: var(--ah-brand);
}

.group {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.group__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--ah-ink);
}

.group__list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 10px 12px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 44px;
  padding: 4px 0;
}

.row--active {
  opacity: 0.7;
}

.row__date {
  flex: 0 0 74px;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.row__title {
  flex: 1;
  min-width: 0;
  font-size: 14px;
}
</style>
