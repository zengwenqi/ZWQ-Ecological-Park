<script setup lang="ts">
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import { marked } from 'marked'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppError from '@/core/ui/AppError.vue'
import { errorText } from '@/core/http/client'
import { navigate, routes } from '@/core/routes'
import { pageContent } from '../api'

const FALLBACK = `## 关于这个博客

这里记录技术、生活与一些不成熟的思考。

- 文章按标签与归档整理，方便回看
- 动态用更轻的方式记录日常
- 留言墙可以随手写一句话
- 食记把踩过的店和吃过的味道留档

如果内容对你有帮助，欢迎留言交流。`

const html = ref('')
const loading = ref(true)
const error = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    const page = await pageContent('about')
    const markdown = page.contentMd && page.contentMd.trim() ? page.contentMd : FALLBACK
    html.value = (marked.parse(markdown, { async: false }) as string).replace(
      /<img /g,
      '<img style="max-width:100%;height:auto;border-radius:8px;" ',
    )
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

onLoad(() => {
  load()
})
</script>

<template>
  <view class="ah-page about">
    <view class="hero">
      <text class="hero__title">关于</text>
      <text class="hero__desc">AgentHub 博客 · 记录与分享</text>
      <view class="hero__links">
        <text class="hero__link" @tap="navigate(routes.blog.archive)">归档</text>
        <text class="hero__link" @tap="navigate(routes.blog.tags)">标签</text>
        <text class="hero__link" @tap="navigate(routes.blog.wall)">留言墙</text>
      </view>
    </view>

    <AppLoading v-if="loading" text="内容加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />
    <view v-else class="content">
      <rich-text class="content__rich" :nodes="html" />
    </view>
  </view>
</template>

<style scoped lang="scss">
.about {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.hero {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 22px 18px;
  border-radius: var(--ah-radius);
  background: linear-gradient(150deg, #2b3f73, #3b6ef5);
  color: #fff;
  margin-bottom: 16px;
}

.hero__title {
  font-size: 24px;
  font-weight: 600;
}

.hero__desc {
  font-size: 13px;
  color: rgba(255, 255, 255, 0.8);
}

.hero__links {
  display: flex;
  gap: 10px;
  margin-top: 8px;
}

.hero__link {
  padding: 4px 12px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.18);
  font-size: 12px;
}

.content {
  padding: 16px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.content__rich {
  font-size: 14px;
  line-height: 1.8;
  color: var(--ah-ink);
  word-break: break-word;
}
</style>
