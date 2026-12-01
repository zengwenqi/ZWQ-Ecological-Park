<script setup lang="ts">
import { computed } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import { navigate, routes } from '@/core/routes'
import { allTags, blogState, loadArticles } from '../store'

const tags = computed(() => allTags())

onShow(() => {
  loadArticles()
})

function openTag(name: string) {
  navigate(`${routes.blog.tag}?name=${encodeURIComponent(name)}`)
}
</script>

<template>
  <view class="ah-page">
    <AppLoading v-if="blogState.loading && !blogState.articles.length" />
    <AppError v-else-if="blogState.error && !blogState.articles.length" :message="blogState.error" @retry="loadArticles(true)" />
    <AppEmpty v-else-if="!tags.length" text="还没有标签" />

    <view v-else class="tags">
      <view
        v-for="tag in tags"
        :key="tag.name"
        class="tag"
        hover-class="tag--active"
        :hover-stay-time="60"
        @tap="openTag(tag.name)"
      >
        <text class="tag__name">#{{ tag.name }}</text>
        <text class="tag__count">{{ tag.count }}</text>
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
.tags {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.tag {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 44px;
  padding: 0 14px;
  border-radius: 999px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.tag--active {
  background: var(--ah-press);
}

.tag__name {
  font-size: 14px;
  color: var(--ah-ink);
}

.tag__count {
  font-size: 12px;
  color: var(--ah-ink-3);
}
</style>
