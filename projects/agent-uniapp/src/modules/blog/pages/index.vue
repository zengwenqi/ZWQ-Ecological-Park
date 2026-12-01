<script setup lang="ts">
import { computed, ref } from 'vue'
import { onPageScroll, onShow } from '@dcloudio/uni-app'
import TabPage from '@/shell/TabPage.vue'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import { navigate, routes } from '@/core/routes'
import { formatDate, formatCount, formatRelative } from '@/core/format'
import { allTags, blogState, loadArticles } from '../store'
import { listMoments, typeLabel, weather, type Moment, type WeatherView } from '../api'
import MiniPlayer from '../MiniPlayer.vue'
import { syncScroll } from '../player'
import ThemeSwitch from '@/core/theme/ThemeSwitch.vue'
import BlogSearch from '../BlogSearch.vue'

const articles = computed(() => blogState.articles)
const searchOpen = ref(false)
const weatherView = ref<WeatherView | null>(null)
const moments = ref<Moment[]>([])

function openSearch() {
  searchOpen.value = true
}

function closeSearch() {
  searchOpen.value = false
}

const columns = computed(() => allTags().slice(0, 6))

const hotList = computed(() =>
  [...articles.value].sort((a, b) => (b.viewCount ?? 0) - (a.viewCount ?? 0)).slice(0, 5),
)

const siteStats = computed(() => {
  const years = articles.value
    .map((item) => new Date(item.publishedAt || item.createdAt || 0).getFullYear())
    .filter((year) => year > 1970)
  const since = years.length ? Math.min(...years) : null
  const latest = articles.value[0]?.publishedAt || articles.value[0]?.createdAt || null
  return {
    articles: articles.value.length,
    tags: allTags().length,
    since,
    updated: latest,
  }
})

const entries = [
  { label: '动态', icon: '◍', url: routes.blog.moments },
  { label: '留言墙', icon: '✎', url: routes.blog.wall },
  { label: '音乐', icon: '♪', url: routes.blog.music },
  { label: '食记', icon: '⌘', url: routes.blog.food },
  { label: '标签', icon: '#', url: routes.blog.tags },
  { label: '归档', icon: '▤', url: routes.blog.archive },
  { label: '关于', icon: '◔', url: routes.blog.about },
  { label: '投稿', icon: '✐', url: routes.blog.write },
  { label: '我的博客', icon: '☺', url: routes.blog.me },
]

onShow(() => {
  loadArticles()
  loadWeather()
  loadMoments()
})

onPageScroll((event) => {
  syncScroll(event.scrollTop)
})

async function loadMoments() {
  if (moments.value.length) return
  try {
    const result = await listMoments(1, 3)
    moments.value = result.items || []
  } catch {
    moments.value = []
  }
}

async function loadWeather() {
  if (weatherView.value) return
  try {
    weatherView.value = await weather()
  } catch {
    weatherView.value = null
  }
}

function openPost(slug: string) {
  navigate(`${routes.blog.post}?slug=${encodeURIComponent(slug)}`)
}
</script>

<template>
  <TabPage active="blog">
    <view class="ah-page blog">
      <view class="blog__nav">
        <view class="blog__brand">
          <text class="blog__name">博客</text>
          <text class="blog__slogan">记录、思考与生活</text>
        </view>
        <view class="blog__tools">
          <view class="nav-btn" hover-class="nav-btn--on" :hover-stay-time="60" @tap="openSearch">
            <view class="ico-search" />
          </view>
          <ThemeSwitch />
        </view>
      </view>

      <view v-if="weatherView" class="weather">
        <text class="weather__temp">{{ Math.round(weatherView.temperature) }}°</text>
        <text class="weather__desc">{{ weatherView.city }} · {{ weatherView.description }}</text>
      </view>

      <view class="entries">
        <view
          v-for="entry in entries"
          :key="entry.label"
          class="entry"
          hover-class="entry--active"
          :hover-stay-time="60"
          @tap="navigate(entry.url)"
        >
          <text class="entry__icon">{{ entry.icon }}</text>
          <text class="entry__label">{{ entry.label }}</text>
        </view>
      </view>

      <view class="stats-strip">
        <view class="stats-strip__item">
          <text class="stats-strip__value">{{ siteStats.articles }}</text>
          <text class="stats-strip__label">文章</text>
        </view>
        <view class="stats-strip__item">
          <text class="stats-strip__value">{{ siteStats.tags }}</text>
          <text class="stats-strip__label">标签</text>
        </view>
        <view class="stats-strip__item">
          <text class="stats-strip__value">{{ siteStats.since || '—' }}</text>
          <text class="stats-strip__label">起始年</text>
        </view>
        <view class="stats-strip__item">
          <text class="stats-strip__value stats-strip__value--small">{{ siteStats.updated ? formatDate(siteStats.updated) : '—' }}</text>
          <text class="stats-strip__label">最近更新</text>
        </view>
      </view>

      <view v-if="columns.length" class="block">
        <view class="ah-between">
          <text class="ah-section-title">主题专栏</text>
          <text class="block__more" @tap="navigate(routes.blog.tags)">全部标签</text>
        </view>
        <view class="columns">
          <view
            v-for="column in columns"
            :key="column.name"
            class="column"
            @tap="navigate(`${routes.blog.tag}?name=${encodeURIComponent(column.name)}`)"
          >
            <text class="column__name"># {{ column.name }}</text>
            <text class="column__count">{{ column.count }} 篇</text>
          </view>
        </view>
      </view>

      <view v-if="hotList.length" class="block">
        <view class="ah-between">
          <text class="ah-section-title">热榜</text>
          <text class="block__more">按阅读量</text>
        </view>
        <view class="hot">
          <view
            v-for="(article, index) in hotList"
            :key="article.id || article.slug"
            class="hot__row"
            @tap="openPost(article.slug)"
          >
            <text class="hot__rank" :class="{ 'hot__rank--top': index < 3 }">{{ index + 1 }}</text>
            <text class="hot__title">{{ article.title }}</text>
            <text class="hot__count">{{ formatCount(article.viewCount) }}</text>
          </view>
        </view>
      </view>

      <view v-if="moments.length" class="block">
        <view class="ah-between">
          <text class="ah-section-title">动态精选</text>
          <text class="block__more" @tap="navigate(routes.blog.moments)">全部动态</text>
        </view>
        <view class="moments">
          <view v-for="item in moments" :key="item.id" class="moment" @tap="navigate(routes.blog.moments)">
            <text class="moment__content ah-clamp-2">{{ item.content || '分享了一张图片' }}</text>
            <view v-if="item.images.length" class="moment__images">
              <image
                v-for="url in item.images.slice(0, 3)"
                :key="url"
                class="moment__image"
                :src="url"
                mode="aspectFill"
              />
            </view>
            <view class="moment__meta">
              <text>{{ formatRelative(item.createdAt) }}</text>
              <text>· ♥ {{ formatCount(item.likeCount) }}</text>
              <text>· 评论 {{ formatCount(item.commentCount) }}</text>
            </view>
          </view>
        </view>
      </view>

      <view class="ah-between blog__section">
        <text class="ah-section-title">最新文章</text>
        <text class="ah-subtitle">{{ articles.length }} 篇</text>
      </view>

      <AppLoading v-if="blogState.loading && !articles.length" />
      <AppError v-else-if="blogState.error && !articles.length" :message="blogState.error" @retry="loadArticles(true)" />
      <AppEmpty v-else-if="!articles.length" text="还没有发布文章" />

      <view v-else class="list">
        <view
          v-for="article in articles"
          :key="article.id || article.slug"
          class="post"
          hover-class="post--active"
          :hover-stay-time="60"
          @tap="openPost(article.slug)"
        >
          <image v-if="article.cover" class="post__cover" :src="article.cover" mode="aspectFill" />
          <view class="post__body">
            <text class="post__title">{{ article.title }}</text>
            <text v-if="article.description" class="post__desc ah-clamp-2">{{ article.description }}</text>
            <view class="post__meta">
              <text class="post__tag">{{ typeLabel(article.type) }}</text>
              <text>{{ formatDate(article.publishedAt || article.createdAt) }}</text>
              <text v-if="article.authorName">· {{ article.authorName }}</text>
              <text v-if="article.viewCount">· {{ formatCount(article.viewCount) }} 阅读</text>
            </view>
            <view v-if="article.tags && article.tags.length" class="post__tags">
              <text v-for="tag in article.tags.slice(0, 3)" :key="tag" class="post__tag post__tag--soft">#{{ tag }}</text>
            </view>
          </view>
        </view>
      </view>
      <MiniPlayer docked />

      <BlogSearch :open="searchOpen" @close="closeSearch" />
    </view>
  </TabPage>
</template>

<style scoped lang="scss">
/* 自定义导航栏：标题与主题开关、搜索同排，滚动时吸顶 */
.blog {
  padding-top: calc(var(--status-bar-height, 0px) + 62px);
}

.blog__nav {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  z-index: 30;
  padding: calc(var(--status-bar-height, 0px) + 10px) var(--ah-gutter) 10px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  background: var(--ah-chrome);
  backdrop-filter: blur(14px);
  border-bottom: 1px solid var(--ah-line);
}

.blog__brand {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.blog__name {
  font-size: 22px;
  font-weight: 700;
  letter-spacing: 0.5px;
  color: var(--ah-ink);
}

.blog__slogan {
  font-size: 11px;
  color: var(--ah-ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.blog__tools {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}

.nav-btn {
  width: 32px;
  height: 32px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.nav-btn--on {
  background: var(--ah-press);
}

.ico-search {
  position: relative;
  width: 13px;
  height: 13px;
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

.weather {
  display: flex;
  align-items: center;
  gap: 6px;
  width: fit-content;
  padding: 6px 10px;
  border-radius: 999px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  margin-bottom: 12px;
}

.weather__temp {
  font-size: 15px;
  font-weight: 600;
  color: var(--ah-brand);
}

.weather__desc {
  font-size: 11px;
  color: var(--ah-ink-3);
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.entries {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-bottom: 4px;
}

.entry {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 12px 6px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.entry--active {
  background: var(--ah-press);
}

.entry__icon {
  font-size: 20px;
  line-height: 1;
  color: var(--ah-brand);
}

.entry__label {
  font-size: 12px;
  color: var(--ah-ink-2);
}

.blog__section {
  align-items: flex-end;
}

.stats-strip {
  display: flex;
  justify-content: space-between;
  padding: 10px 12px;
  margin: 12px 0;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.stats-strip__item {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  flex: 1;
}

.stats-strip__value {
  font-size: 14px;
  font-weight: 600;
  color: var(--ah-brand);
}

.stats-strip__value--small {
  font-size: 11px;
  font-weight: 500;
}

.stats-strip__label {
  font-size: 10px;
  color: var(--ah-ink-3);
}

.block {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 18px;
}

.block__more {
  font-size: 12px;
  color: var(--ah-brand);
}

.columns {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}

.column {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 10px;
  border-radius: 10px;
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.column__name {
  font-size: 13px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.column__count {
  font-size: 10px;
  color: var(--ah-ink-3);
}

.hot {
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
  overflow: hidden;
}

.hot__row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-bottom: 1px solid var(--ah-line);
}

.hot__row:last-child {
  border-bottom: 0;
}

.hot__rank {
  width: 18px;
  text-align: center;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.hot__rank--top {
  color: var(--ah-brand);
  font-weight: 600;
}

.hot__title {
  flex: 1;
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.hot__count {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.moments {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.moment {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.moment__content {
  font-size: 13px;
  line-height: 1.6;
}

.moment__images {
  display: flex;
  gap: 6px;
}

.moment__image {
  width: 76px;
  height: 76px;
  border-radius: 8px;
}

.moment__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  font-size: 11px;
  color: var(--ah-ink-3);
}

.list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.post {
  overflow: hidden;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  box-shadow: var(--ah-shadow);
}

.post--active {
  background: var(--ah-press);
}

.post__cover {
  width: 100%;
  height: 150px;
  display: block;
}

.post__body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 14px;
}

.post__title {
  font-size: 16px;
  font-weight: 600;
  line-height: 1.45;
}

.post__desc {
  font-size: 13px;
  color: var(--ah-ink-2);
}

.post__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.post__tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.post__tag {
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
  font-size: 11px;
}

.post__tag--soft {
  background: var(--ah-fill);
  color: var(--ah-ink-2);
}
</style>
