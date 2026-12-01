<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import { navigate, routes } from '@/core/routes'
import { formatDate } from '@/core/format'
import { articlesByTag, blogState, loadArticles } from '../store'

const name = ref('')
const articles = computed(() => (name.value ? articlesByTag(name.value) : []))

onLoad((query) => {
  name.value = (query?.name as string) || ''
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
    <text class="ah-subtitle">#{{ name }}</text>

    <AppLoading v-if="blogState.loading && !blogState.articles.length" />
    <AppError
      v-else-if="blogState.error && !blogState.articles.length"
      :message="blogState.error"
      @retry="loadArticles(true)"
    />
    <AppEmpty v-else-if="!articles.length" text="该标签下暂无文章" />

    <view v-else class="list">
      <view
        v-for="article in articles"
        :key="article.id || article.slug"
        class="item"
        hover-class="item--active"
        :hover-stay-time="60"
        @tap="openPost(article.slug)"
      >
        <text class="item__title">{{ article.title }}</text>
        <text class="item__meta">{{ formatDate(article.publishedAt || article.createdAt) }}</text>
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
.list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-top: 12px;
}

.item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.item--active {
  background: var(--ah-press);
}

.item__title {
  font-size: 15px;
  font-weight: 600;
  line-height: 1.5;
}

.item__meta {
  font-size: 12px;
  color: var(--ah-ink-3);
}
</style>
