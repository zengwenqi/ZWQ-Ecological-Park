<script setup lang="ts">
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatDate, formatCount } from '@/core/format'
import { navigate, routes } from '@/core/routes'
import {
  MUSIC_CATEGORIES,
  createPlaylist,
  deleteArticle,
  musicCategoryLabel,
  myArticles,
  myMusic,
  myPlaylists,
  myProfile,
  updateMusic,
  type ArticleSummary,
  type MusicTrack,
  type Playlist,
  type Profile,
} from '../api'
import { blogAuth, ensureSession, logout, requireLogin } from '../store'

type TabKey = 'articles' | 'playlists' | 'music'

const ready = ref(false)
const loading = ref(true)
const error = ref('')
const manualLogout = ref(false)
const profile = ref<Profile | null>(null)
const tab = ref<TabKey>('articles')
const detailOpen = ref(false)

const articles = ref<ArticleSummary[]>([])
const playlists = ref<Playlist[]>([])
const tracks = ref<MusicTrack[]>([])
const listLoading = ref(false)
const newPlaylistName = ref('')

const editingTrack = ref<MusicTrack | null>(null)
const editTitle = ref('')
const editArtist = ref('')
const editCategory = ref('')
const editCover = ref('')
const editSaving = ref(false)

function openTrackEditor(item: MusicTrack) {
  editingTrack.value = item
  editTitle.value = item.title
  editArtist.value = item.artist
  editCategory.value = item.category
  editCover.value = ''
}

function pickCover() {
  uni.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    success: (res) => {
      editCover.value = (res.tempFilePaths || [])[0] || ''
    },
  })
}

async function saveTrack() {
  const item = editingTrack.value
  if (!item || editSaving.value) return
  if (!editTitle.value.trim()) {
    uni.showToast({ title: '曲名不能为空', icon: 'none' })
    return
  }
  editSaving.value = true
  try {
    const updated = await updateMusic(item.id, {
      title: editTitle.value.trim(),
      artist: editArtist.value.trim(),
      category: editCategory.value || undefined,
      coverPath: editCover.value || undefined,
    })
    tracks.value = tracks.value.map((row) => (row.id === item.id ? updated : row))
    editingTrack.value = null
    uni.showToast({ title: '已保存，等待重新审核', icon: 'none' })
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    editSaving.value = false
  }
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const ok = await ensureSession()
    if (!ok) {
      ready.value = true
      loading.value = false
      return
    }
    profile.value = await myProfile()
    ready.value = true
    await loadList(tab.value)
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

async function loadList(key: TabKey) {
  if (!profile.value) return
  tab.value = key
  listLoading.value = true
  try {
    if (key === 'articles') articles.value = await myArticles()
    if (key === 'playlists') playlists.value = await myPlaylists()
    if (key === 'music') tracks.value = await myMusic()
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    listLoading.value = false
  }
}

function goLogin() {
  manualLogout.value = false
  requireLogin('请先登录')
}

function openPost(slug: string) {
  navigate(`${routes.blog.post}?slug=${encodeURIComponent(slug)}`)
}

function editArticle(id: string) {
  navigate(`${routes.blog.write}?id=${encodeURIComponent(id)}`)
}

function removeArticle(item: ArticleSummary) {
  uni.showModal({
    title: '删除文章',
    content: `确定删除「${item.title}」吗？`,
    success: async (res) => {
      if (!res.confirm) return
      try {
        await deleteArticle(item.id)
        articles.value = articles.value.filter((row) => row.id !== item.id)
        uni.showToast({ title: '已删除', icon: 'none' })
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      }
    },
  })
}

async function addPlaylist() {
  const name = newPlaylistName.value.trim()
  if (!name) return
  try {
    const created = await createPlaylist({ name })
    playlists.value = [created, ...playlists.value]
    newPlaylistName.value = ''
    uni.showToast({ title: '歌单已创建', icon: 'none' })
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  }
}

function openPlaylist(id: string) {
  navigate(`${routes.blog.playlist}?id=${encodeURIComponent(id)}`)
}

function doLogout() {
  uni.showModal({
    title: '退出博客',
    content: '只退出博客登录，统一身份仍保持登录',
    success: (res) => {
      if (!res.confirm) return
      logout()
      manualLogout.value = true
      ready.value = false
      profile.value = null
      uni.showToast({ title: '已退出', icon: 'none' })
    },
  })
}

function statusText(status: number) {
  if (status === 1) return '已通过'
  if (status === 2) return '未通过'
  return '审核中'
}

onShow(() => {
  if (manualLogout.value) return
  if (!blogAuth.user || !ready.value) load()
})
</script>

<template>
  <view class="ah-page me">
    <AppLoading v-if="loading" text="加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />

    <view v-else-if="!profile" class="login-tip">
      <text class="login-tip__title">登录后查看我的博客</text>
      <text class="login-tip__desc">统一身份登录，文章、歌单、食记都归到这里</text>
      <AppButton label="去登录" @tap="goLogin" />
    </view>

    <template v-else>
      <view class="profile">
        <image v-if="profile.avatarUrl" class="profile__avatar" :src="profile.avatarUrl" mode="aspectFill" />
        <view v-else class="profile__avatar profile__avatar--text">
          <text>{{ (profile.nickname || profile.username || '?').slice(0, 1) }}</text>
        </view>
        <view class="profile__info">
          <text class="profile__name">{{ profile.nickname || profile.username }}</text>
          <text class="profile__meta">
            {{ profile.role === 'admin' ? '管理员' : '作者' }}
            <template v-if="profile.joinedAt"> · {{ formatDate(profile.joinedAt) }} 加入</template>
          </text>
          <text v-if="!profile.ssoBound" class="profile__tip">未绑定统一身份，部分功能受限</text>
        </view>
        <text class="profile__logout" @tap="doLogout">退出</text>
      </view>

      <view class="stats">
        <view class="stat">
          <text class="stat__value">{{ formatCount(profile.stats.articles) }}</text>
          <text class="stat__label">文章</text>
        </view>
        <view class="stat">
          <text class="stat__value">{{ formatCount(profile.stats.moments) }}</text>
          <text class="stat__label">动态</text>
        </view>
        <view class="stat">
          <text class="stat__value">{{ formatCount(profile.stats.checkins) }}</text>
          <text class="stat__label">打卡</text>
        </view>
        <view class="stat">
          <text class="stat__value">{{ formatCount(profile.stats.spots) }}</text>
          <text class="stat__label">店铺</text>
        </view>
        <view class="stat">
          <text class="stat__value">{{ formatCount(profile.stats.tracks) }}</text>
          <text class="stat__label">曲目</text>
        </view>
        <view class="stat" @tap="profile && navigate(`${routes.blog.author}?id=${profile.id}`)">
          <text class="stat__value">{{ formatCount(profile.stats.followers) }}</text>
          <text class="stat__label">粉丝</text>
        </view>
      </view>

      <view class="detail">
        <view class="ah-between" @tap="detailOpen = !detailOpen">
          <text class="detail__title">账号资料</text>
          <text class="detail__toggle">{{ detailOpen ? '收起' : '展开' }}</text>
        </view>
        <view v-if="detailOpen" class="detail__body">
          <view class="detail__row">
            <text class="detail__label">邮箱</text>
            <text class="detail__value">{{ profile.email || '未填写' }}</text>
          </view>
          <view class="detail__row">
            <text class="detail__label">统一身份</text>
            <text class="detail__value">{{ profile.ssoBound ? '已绑定' : '未绑定' }}</text>
          </view>
          <view class="detail__row">
            <text class="detail__label">加入时间</text>
            <text class="detail__value">{{ profile.joinedAt ? formatDate(profile.joinedAt) : '—' }}</text>
          </view>
          <view class="detail__row">
            <text class="detail__label">最近登录</text>
            <text class="detail__value">{{ profile.lastLoginAt ? formatDate(profile.lastLoginAt) : '—' }}</text>
          </view>
        </view>
      </view>

      <view class="shortcuts">
        <text class="shortcut" @tap="navigate(routes.blog.write)">投稿</text>
        <text class="shortcut" @tap="navigate(routes.blog.foodMine)">我的食记</text>
        <text class="shortcut" @tap="navigate(routes.blog.foodAlbum)">食记相册</text>
        <text class="shortcut" @tap="navigate(routes.blog.wall)">留言墙</text>
      </view>

      <view class="tabs">
        <text class="tab" :class="{ 'tab--on': tab === 'articles' }" @tap="loadList('articles')">文章</text>
        <text class="tab" :class="{ 'tab--on': tab === 'playlists' }" @tap="loadList('playlists')">歌单</text>
        <text class="tab" :class="{ 'tab--on': tab === 'music' }" @tap="loadList('music')">上传</text>
      </view>

      <AppLoading v-if="listLoading" />

      <template v-else-if="tab === 'articles'">
        <AppEmpty v-if="!articles.length" text="还没有投稿" action-text="去写一篇" @action="navigate(routes.blog.write)" />
        <view v-else class="list">
          <view v-for="item in articles" :key="item.id" class="item">
            <view class="item__body" @tap="openPost(item.slug)">
              <text class="item__title">{{ item.title }}</text>
              <text class="item__meta">
                {{ formatDate(item.publishedAt || item.createdAt) }}
                <template v-if="item.viewCount"> · {{ formatCount(item.viewCount) }} 阅读</template>
                <template v-if="item.likeCount"> · {{ formatCount(item.likeCount) }} 赞</template>
              </text>
            </view>
            <view class="item__actions">
              <text class="item__action" @tap="editArticle(item.id)">编辑</text>
              <text class="item__action item__action--danger" @tap="removeArticle(item)">删除</text>
            </view>
          </view>
        </view>
      </template>

      <template v-else-if="tab === 'playlists'">
        <view class="create">
          <input
            v-model="newPlaylistName"
            class="create__input"
            type="text"
            maxlength="30"
            placeholder="新建歌单名称"
            placeholder-class="create__placeholder"
          />
          <AppButton label="创建" size="small" @tap="addPlaylist" />
        </view>
        <AppEmpty v-if="!playlists.length" text="还没有自建歌单" />
        <view v-else class="list">
          <view v-for="item in playlists" :key="item.id" class="item" @tap="openPlaylist(item.id)">
            <view class="item__body">
              <text class="item__title">{{ item.name }}</text>
              <text class="item__meta">{{ item.trackCount }} 首 · {{ item.visibility === 1 ? '公开' : '私密' }}</text>
            </view>
            <text class="item__arrow">›</text>
          </view>
        </view>
      </template>

      <template v-else>
        <AppEmpty v-if="!tracks.length" text="还没有上传音乐" />
        <view v-else class="list">
          <view v-for="item in tracks" :key="item.id" class="item">
            <image v-if="item.coverUrl" class="item__cover" :src="item.coverUrl" mode="aspectFill" />
            <view class="item__body">
              <text class="item__title">{{ item.title }}</text>
              <text class="item__meta">{{ item.artist }} · {{ musicCategoryLabel(item.category) }}</text>
            </view>
            <text class="item__status" :class="{ 'item__status--bad': item.status === 2 }">{{ statusText(item.status) }}</text>
            <text class="item__action" @tap="openTrackEditor(item)">编辑</text>
          </view>
        </view>
      </template>

      <view v-if="editingTrack" class="mask" @tap="editingTrack = null">
        <view class="sheet" @tap.stop>
          <view class="ah-between">
            <text class="sheet__title">编辑曲目</text>
            <text class="sheet__close" @tap="editingTrack = null">关闭</text>
          </view>
          <view class="sheet__field">
            <text class="sheet__label">曲名</text>
            <input v-model="editTitle" class="sheet__input" type="text" maxlength="80" placeholder="曲名" placeholder-class="sheet__placeholder" />
          </view>
          <view class="sheet__field">
            <text class="sheet__label">艺人</text>
            <input v-model="editArtist" class="sheet__input" type="text" maxlength="60" placeholder="艺人" placeholder-class="sheet__placeholder" />
          </view>
          <view class="sheet__field">
            <text class="sheet__label">分类</text>
            <scroll-view class="sheet__chips" scroll-x :show-scrollbar="false">
              <view class="sheet__chips-inner">
                <text
                  v-for="item in MUSIC_CATEGORIES"
                  :key="item.key"
                  class="chip"
                  :class="{ 'chip--on': editCategory === item.key }"
                  @tap="editCategory = item.key"
                >{{ item.label }}</text>
              </view>
            </scroll-view>
          </view>
          <view class="sheet__field">
            <text class="sheet__label">封面</text>
            <view class="sheet__cover-row">
              <image v-if="editCover" class="sheet__cover" :src="editCover" mode="aspectFill" />
              <AppButton label="更换封面" type="ghost" size="small" @tap="pickCover" />
            </view>
          </view>
          <AppButton label="保存" block :loading="editSaving" @tap="saveTrack" />
        </view>
      </view>
    </template>
  </view>
</template>

<style scoped lang="scss">
.me {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.detail {
  margin: 12px 0;
  padding: 12px 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.detail__title {
  font-size: 13px;
  font-weight: 600;
}

.detail__toggle {
  font-size: 12px;
  color: var(--ah-brand);
}

.detail__body {
  margin-top: 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.detail__row {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
}

.detail__label {
  color: var(--ah-ink-3);
}

.detail__value {
  color: var(--ah-ink-2);
}

.mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 20, 32, 0.5);
  display: flex;
  align-items: flex-end;
  z-index: 50;
}

.sheet {
  width: 100%;
  padding: 18px 16px calc(18px + var(--ah-safe-bottom));
  border-radius: 16px 16px 0 0;
  background: var(--ah-card);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.sheet__title {
  font-size: 16px;
  font-weight: 600;
}

.sheet__close {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.sheet__field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.sheet__label {
  font-size: 12px;
  color: var(--ah-ink-2);
}

.sheet__input {
  height: 38px;
  padding: 0 12px;
  border-radius: 10px;
  background: var(--ah-fill);
  font-size: 13px;
}

.sheet__placeholder {
  color: var(--ah-ink-3);
}

.sheet__chips {
  white-space: nowrap;
}

.sheet__chips-inner {
  display: flex;
  gap: 8px;
}

.chip {
  padding: 5px 12px;
  border-radius: 999px;
  background: #f3f5fa;
  font-size: 12px;
  color: var(--ah-ink-2);
}

.chip--on {
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
}

.sheet__cover-row {
  display: flex;
  align-items: center;
  gap: 10px;
}

.sheet__cover {
  width: 48px;
  height: 48px;
  border-radius: 8px;
}

.login-tip {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 48px 16px;
}

.login-tip__title {
  font-size: 16px;
  font-weight: 600;
}

.login-tip__desc {
  font-size: 12px;
  color: var(--ah-ink-3);
  text-align: center;
}

.profile {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px;
  border-radius: var(--ah-radius);
  background: linear-gradient(150deg, #2b3f73, #3b6ef5);
  color: #fff;
}

.profile__avatar {
  width: 56px;
  height: 56px;
  border-radius: 50%;
  flex-shrink: 0;
}

.profile__avatar--text {
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(255, 255, 255, 0.22);
  font-size: 22px;
  font-weight: 600;
}

.profile__info {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.profile__name {
  font-size: 17px;
  font-weight: 600;
}

.profile__meta {
  font-size: 11px;
  color: rgba(255, 255, 255, 0.75);
}

.profile__tip {
  font-size: 11px;
  color: #ffd7a8;
}

.profile__logout {
  font-size: 12px;
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.18);
}

.stats {
  display: flex;
  justify-content: space-between;
  padding: 14px 12px;
  margin: 12px 0;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.stat {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  flex: 1;
}

.stat__value {
  font-size: 16px;
  font-weight: 600;
  color: var(--ah-brand);
}

.stat__label {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.shortcuts {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  margin-bottom: 14px;
}

.shortcut {
  padding: 10px 4px;
  text-align: center;
  border-radius: 10px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 12px;
  color: var(--ah-ink-2);
}

.tabs {
  display: flex;
  gap: 18px;
  margin-bottom: 12px;
}

.tab {
  font-size: 15px;
  color: var(--ah-ink-3);
  padding-bottom: 4px;
}

.tab--on {
  color: var(--ah-ink);
  font-weight: 600;
  border-bottom: 2px solid var(--ah-brand);
}

.list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.item__cover {
  width: 44px;
  height: 44px;
  border-radius: 8px;
  flex-shrink: 0;
}

.item__body {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.item__title {
  font-size: 14px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.item__meta {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.item__actions {
  display: flex;
  gap: 12px;
}

.item__action {
  font-size: 12px;
  color: var(--ah-brand);
}

.item__action--danger {
  color: var(--ah-danger);
}

.item__arrow {
  color: var(--ah-ink-3);
}

.item__status {
  font-size: 11px;
  color: var(--ah-success);
}

.item__status--bad {
  color: var(--ah-danger);
}

.create {
  display: flex;
  gap: 8px;
  align-items: center;
  margin-bottom: 12px;
}

.create__input {
  flex: 1;
  height: 38px;
  padding: 0 10px;
  border-radius: 8px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 13px;
}

.create__placeholder {
  color: var(--ah-ink-3);
}
</style>
