<script setup lang="ts">
import { ref } from 'vue'
import { onLoad } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatCount, formatDate } from '@/core/format'
import { navigate, routes } from '@/core/routes'
import {
  follow,
  follows,
  unfollow,
  userArticles,
  userProfile,
  type AuthorArticle,
  type PublicProfile,
} from '../api'

const id = ref('')
const profile = ref<PublicProfile | null>(null)
const articles = ref<AuthorArticle[]>([])
const loading = ref(true)
const error = ref('')
const followed = ref(false)
const followBusy = ref(false)

async function load() {
  if (!id.value) return
  loading.value = true
  error.value = ''
  try {
    const [info, list, list2] = await Promise.all([
      userProfile(id.value),
      userArticles(id.value, 50),
      follows().catch(() => []),
    ])
    profile.value = info
    articles.value = list || []
    followed.value = (list2 || []).some((item) => String(item.followeeId) === String(info.id))
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

async function toggleFollow() {
  if (!profile.value || followBusy.value) return
  followBusy.value = true
  try {
    const state = followed.value ? await unfollow(profile.value.id) : await follow(profile.value.id)
    followed.value = state.followed
    profile.value.stats.followers = state.followers
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    followBusy.value = false
  }
}

function openPost(slug: string) {
  navigate(`${routes.blog.post}?slug=${encodeURIComponent(slug)}`)
}

onLoad((query) => {
  id.value = (query?.id as string) || ''
  if (!id.value) {
    error.value = '缺少作者标识'
    loading.value = false
    return
  }
  load()
})
</script>

<template>
  <view class="ah-page author">
    <AppLoading v-if="loading" text="作者主页加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />

    <template v-else-if="profile">
      <view class="card">
        <image v-if="profile.avatarUrl" class="card__avatar" :src="profile.avatarUrl" mode="aspectFill" />
        <view v-else class="card__avatar card__avatar--text">
          <text>{{ (profile.nickname || profile.username || '?').slice(0, 1) }}</text>
        </view>
        <view class="card__info">
          <text class="card__name">{{ profile.nickname || profile.username }}</text>
          <text class="card__meta">
            {{ profile.role === 'admin' ? '管理员' : '作者' }}
            <template v-if="profile.joinedAt"> · {{ formatDate(profile.joinedAt) }} 加入</template>
          </text>
          <view class="card__stats">
            <text>{{ formatCount(profile.stats.articles) }} 文章</text>
            <text>{{ formatCount(profile.stats.moments) }} 动态</text>
            <text>{{ formatCount(profile.stats.checkins) }} 打卡</text>
            <text>{{ formatCount(profile.stats.spots) }} 店铺</text>
            <text>{{ formatCount(profile.stats.tracks) }} 音乐</text>
            <text>{{ formatCount(profile.stats.followers) }} 关注者</text>
          </view>
        </view>
        <view class="card__action">
          <AppButton
            v-if="profile.self"
            label="我的博客"
            type="ghost"
            size="small"
            @tap="navigate(routes.blog.me)"
          />
          <AppButton
            v-else
            :label="followed ? '已关注' : '关注'"
            :type="followed ? 'ghost' : 'primary'"
            size="small"
            :loading="followBusy"
            @tap="toggleFollow"
          />
        </view>
      </view>

      <text class="ah-section-title">作者文章</text>
      <AppEmpty v-if="!articles.length" text="还没有发布文章" />
      <view v-else class="list">
        <view
          v-for="item in articles"
          :key="item.id"
          class="post"
          hover-class="post--active"
          :hover-stay-time="60"
          @tap="openPost(item.slug)"
        >
          <image v-if="item.cover" class="post__cover" :src="item.cover" mode="aspectFill" />
          <view class="post__body">
            <text class="post__title">{{ item.title }}</text>
            <text v-if="item.description" class="post__desc ah-clamp-2">{{ item.description }}</text>
            <text class="post__date">{{ formatDate(item.publishedAt) }}</text>
          </view>
        </view>
      </view>
    </template>
  </view>
</template>

<style scoped lang="scss">
.author {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.card {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px;
  border-radius: var(--ah-radius);
  background: linear-gradient(150deg, #2b3f73, #3b6ef5);
  color: #fff;
  margin-bottom: 8px;
}

.card__avatar {
  width: 58px;
  height: 58px;
  border-radius: 50%;
  flex-shrink: 0;
}

.card__avatar--text {
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(255, 255, 255, 0.22);
  font-size: 22px;
  font-weight: 600;
}

.card__info {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.card__name {
  font-size: 17px;
  font-weight: 600;
}

.card__meta {
  font-size: 11px;
  color: rgba(255, 255, 255, 0.75);
}

.card__stats {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  margin-top: 2px;
  font-size: 11px;
  color: rgba(255, 255, 255, 0.85);
}

.card__action {
  flex-shrink: 0;
}

.list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.post {
  display: flex;
  gap: 10px;
  padding: 12px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.post--active {
  background: var(--ah-press);
}

.post__cover {
  width: 80px;
  height: 60px;
  border-radius: 8px;
  flex-shrink: 0;
}

.post__body {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.post__title {
  font-size: 14px;
  font-weight: 600;
}

.post__desc {
  font-size: 12px;
  color: var(--ah-ink-2);
}

.post__date {
  font-size: 11px;
  color: var(--ah-ink-3);
}
</style>
