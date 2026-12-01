<script setup lang="ts">
import { computed, ref } from 'vue'
import { onPageScroll, onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatCount } from '@/core/format'
import { navigate, routes } from '@/core/routes'
import MiniPlayer from '../MiniPlayer.vue'
import { cycleMode, modeText, next, player, prev, playTrack, syncScroll, togglePlay } from '../player'
import {
  MUSIC_CATEGORIES,
  addPlaylistTrack,
  createPlaylist,
  likeTrack,
  listMusic,
  musicCategoryLabel,
  myLikedTracks,
  myPlaylists,
  publicPlaylists,
  unlikeTrack,
  uploadMusic,
  type MusicTrack,
  type Playlist,
} from '../api'
import { ensureSession, hasSession } from '../store'

type TabKey = 'tracks' | 'playlists' | 'liked'

const tab = ref<TabKey>('tracks')
const category = ref('')
const keyword = ref('')
const tracks = ref<MusicTrack[]>([])
const playlists = ref<Playlist[]>([])
const likedIds = ref<string[]>([])
const loading = ref(true)
const error = ref('')
const likedLoading = ref(false)
const queueOpen = ref(false)

const uploadOpen = ref(false)
const uploadForm = ref({ title: '', artist: '', category: 'other' })
const audioPath = ref('')
const coverPath = ref('')
const uploading = ref(false)

const playlistSheet = ref(false)
const pendingTrack = ref<MusicTrack | null>(null)
const myPlaylistList = ref<Playlist[]>([])
const newPlaylistName = ref('')

const musicWord = computed(() => keyword.value.trim().toLowerCase())

const filteredTracks = computed(() => {
  const word = musicWord.value
  if (!word) return tracks.value
  return tracks.value.filter((track) => `${track.title} ${track.artist}`.toLowerCase().includes(word))
})

/** 曲库三个分区：新歌速递、宝藏精选（点赞高）、广场榜单（播放高） */
const latestTracks = computed(() =>
  [...tracks.value].sort((a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime()).slice(0, 4),
)
const treasureTracks = computed(() =>
  [...tracks.value].sort((a, b) => (b.likeCount ?? 0) - (a.likeCount ?? 0)).slice(0, 4),
)
const chartTracks = computed(() =>
  [...tracks.value].sort((a, b) => (b.playCount ?? 0) - (a.playCount ?? 0)).slice(0, 5),
)

const showSections = computed(() => !musicWord.value)

async function loadTracks() {
  loading.value = true
  error.value = ''
  try {
    tracks.value = await listMusic(category.value || undefined)
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

async function loadPlaylists() {
  try {
    playlists.value = await publicPlaylists()
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  }
}

async function loadLikes(force = false) {
  if (!hasSession() && !(await ensureSession())) return
  if (likedIds.value.length && !force) return
  likedLoading.value = true
  try {
    likedIds.value = await myLikedTracks()
    for (const item of tracks.value) {
      if (!item.likeCount && likedIds.value.includes(item.id)) item.likeCount = 1
    }
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    likedLoading.value = false
  }
}

function pickCategory(key: string) {
  category.value = category.value === key ? '' : key
  loadTracks()
}

function startPlay(track: MusicTrack) {
  playTrack(track, filteredTracks.value)
}

async function toggleLike(track: MusicTrack) {
  if (!(await ensureSession())) {
    uni.showToast({ title: '登录后才能喜欢歌曲', icon: 'none' })
    return
  }
  const liked = likedIds.value.includes(track.id)
  try {
    if (liked) {
      await unlikeTrack(track.id)
      likedIds.value = likedIds.value.filter((id) => id !== track.id)
      track.likeCount = Math.max(0, track.likeCount - 1)
    } else {
      await likeTrack(track.id)
      likedIds.value = [...likedIds.value, track.id]
      track.likeCount += 1
    }
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  }
}

async function openPlaylistSheet(track: MusicTrack) {
  pendingTrack.value = track
  if (!(await ensureSession())) {
    uni.showToast({ title: '登录后才能收藏到歌单', icon: 'none' })
    return
  }
  try {
    myPlaylistList.value = await myPlaylists()
  } catch {
    myPlaylistList.value = []
  }
  playlistSheet.value = true
}

async function addToPlaylist(playlist: Playlist) {
  if (!pendingTrack.value) return
  try {
    await addPlaylistTrack(playlist.id, pendingTrack.value.id)
    uni.showToast({ title: `已加入「${playlist.name}」`, icon: 'none' })
    playlistSheet.value = false
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  }
}

async function createAndAdd() {
  const name = newPlaylistName.value.trim()
  if (!name) return
  try {
    const playlist = await createPlaylist({ name })
    newPlaylistName.value = ''
    myPlaylistList.value = [playlist, ...myPlaylistList.value]
    await addToPlaylist(playlist)
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  }
}

function openPlaylist(id: string) {
  navigate(`${routes.blog.playlist}?id=${encodeURIComponent(id)}`)
}

function chooseAudio() {
  const picker = (uni as unknown as { chooseFile?: (options: Record<string, unknown>) => void }).chooseFile
  if (!picker) {
    uni.showToast({ title: '当前端不支持选择音频，请用网页端上传', icon: 'none' })
    return
  }
  picker({
    count: 1,
    type: 'all',
    extension: ['mp3', 'm4a', 'wav', 'ogg', 'flac'],
    success: (res: { tempFilePaths?: string[] }) => {
      audioPath.value = res.tempFilePaths?.[0] || ''
    },
  })
}

function chooseCover() {
  uni.chooseImage({
    count: 1,
    sizeType: ['compressed'],
    success: (res) => {
      coverPath.value = (res.tempFilePaths || [])[0] || ''
    },
  })
}

async function submitUpload() {
  const form = uploadForm.value
  if (!form.title.trim() || !form.artist.trim()) {
    uni.showToast({ title: '填写曲名和歌手', icon: 'none' })
    return
  }
  if (!audioPath.value || !coverPath.value) {
    uni.showToast({ title: '选择音频与封面', icon: 'none' })
    return
  }
  if (!(await ensureSession())) {
    uni.showToast({ title: '登录后才能上传', icon: 'none' })
    return
  }
  uploading.value = true
  try {
    await uploadMusic(audioPath.value, coverPath.value, {
      title: form.title.trim(),
      artist: form.artist.trim(),
      category: form.category,
    })
    uni.showToast({ title: '已提交，等待审核', icon: 'none' })
    uploadOpen.value = false
    audioPath.value = ''
    coverPath.value = ''
    uploadForm.value = { title: '', artist: '', category: 'other' }
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    uploading.value = false
  }
}

onShow(() => {
  loadTracks()
  loadPlaylists()
  if (hasSession()) loadLikes()
})

onPageScroll((event) => {
  syncScroll(event.scrollTop)
})
</script>

<template>
  <view class="ah-page music">
    <view class="music__head">
      <view>
        <text class="ah-title">音乐</text>
        <text class="ah-subtitle">听点喜欢的</text>
      </view>
      <text class="music__upload" @tap="uploadOpen = !uploadOpen">上传</text>
    </view>

    <view v-if="uploadOpen" class="upload">
      <input v-model="uploadForm.title" class="upload__input" type="text" maxlength="60" placeholder="曲名" placeholder-class="upload__placeholder" />
      <input v-model="uploadForm.artist" class="upload__input" type="text" maxlength="60" placeholder="歌手" placeholder-class="upload__placeholder" />
      <view class="upload__categories">
        <text
          v-for="item in MUSIC_CATEGORIES"
          :key="item.key"
          class="chip"
          :class="{ 'chip--on': uploadForm.category === item.key }"
          @tap="uploadForm.category = item.key"
        >
          {{ item.label }}
        </text>
      </view>
      <view class="upload__files">
        <text class="upload__file" @tap="chooseAudio">{{ audioPath ? '已选音频' : '选择音频' }}</text>
        <text class="upload__file" @tap="chooseCover">{{ coverPath ? '已选封面' : '选择封面' }}</text>
      </view>
      <AppButton label="提交审核" block :loading="uploading" @tap="submitUpload" />
    </view>

    <view class="tabs">
      <text class="tab" :class="{ 'tab--on': tab === 'tracks' }" @tap="tab = 'tracks'">曲库</text>
      <text class="tab" :class="{ 'tab--on': tab === 'playlists' }" @tap="tab = 'playlists'">歌单</text>
      <text class="tab" :class="{ 'tab--on': tab === 'liked' }" @tap="tab = 'liked'; loadLikes()">喜欢</text>
    </view>

    <template v-if="tab === 'tracks'">
      <view class="search">
        <text class="search__icon">⌕</text>
        <input
          v-model="keyword"
          class="search__input"
          type="text"
          confirm-type="search"
          placeholder="搜歌名或歌手"
          placeholder-class="upload__placeholder"
        />
        <text v-if="keyword" class="search__clear" @tap="keyword = ''">清空</text>
      </view>

      <scroll-view class="categories" scroll-x :show-scrollbar="false">
        <view class="categories__inner">
          <text
            v-for="item in MUSIC_CATEGORIES"
            :key="item.key"
            class="chip"
            :class="{ 'chip--on': category === item.key }"
            @tap="pickCategory(item.key)"
          >
            {{ item.label }}
          </text>
        </view>
      </scroll-view>

      <template v-if="showSections && !loading && !error">
        <view v-if="latestTracks.length" class="section">
          <view class="ah-between">
            <text class="ah-section-title">新歌速递</text>
            <text class="ah-subtitle">刚刚收录</text>
          </view>
          <scroll-view class="section__scroll" scroll-x :show-scrollbar="false">
            <view class="section__row">
              <view v-for="track in latestTracks" :key="track.id" class="card" @tap="startPlay(track)">
                <image v-if="track.coverUrl" class="card__cover" :src="track.coverUrl" mode="aspectFill" />
                <text class="card__title">{{ track.title }}</text>
                <text class="card__meta">{{ track.artist }}</text>
              </view>
            </view>
          </scroll-view>
        </view>

        <view v-if="treasureTracks.length" class="section">
          <view class="ah-between">
            <text class="ah-section-title">宝藏精选</text>
            <text class="ah-subtitle">大家点过心</text>
          </view>
          <scroll-view class="section__scroll" scroll-x :show-scrollbar="false">
            <view class="section__row">
              <view v-for="track in treasureTracks" :key="track.id" class="card" @tap="startPlay(track)">
                <image v-if="track.coverUrl" class="card__cover" :src="track.coverUrl" mode="aspectFill" />
                <text class="card__title">{{ track.title }}</text>
                <text class="card__meta">♥ {{ formatCount(track.likeCount) }}</text>
              </view>
            </view>
          </scroll-view>
        </view>

        <view v-if="chartTracks.length" class="section">
          <view class="ah-between">
            <text class="ah-section-title">广场榜单</text>
            <text class="ah-subtitle">按播放量</text>
          </view>
          <view class="chart">
            <view v-for="(track, index) in chartTracks" :key="track.id" class="chart__row" @tap="startPlay(track)">
              <text class="chart__rank" :class="{ 'chart__rank--top': index < 3 }">{{ index + 1 }}</text>
              <text class="chart__title">{{ track.title }}</text>
              <text class="chart__artist">{{ track.artist }}</text>
              <text class="chart__count">{{ formatCount(track.playCount) }}</text>
            </view>
          </view>
        </view>
      </template>

      <view class="ah-between section">
        <text class="ah-section-title">{{ musicWord ? '搜索结果' : '全部曲目' }}</text>
        <text class="ah-subtitle">{{ filteredTracks.length }} 首</text>
      </view>

      <AppLoading v-if="loading" text="曲库加载中…" />
      <AppError v-else-if="error" :message="error" @retry="loadTracks" />
      <AppEmpty v-else-if="!filteredTracks.length" :text="musicWord ? '没有匹配的曲目' : '这个分类还没有曲目'" />

      <view v-else class="track-list">
        <view v-for="track in filteredTracks" :key="track.id" class="track" :class="{ 'track--on': player.track?.id === track.id }">
          <image v-if="track.coverUrl" class="track__cover" :src="track.coverUrl" mode="aspectFill" />
          <view class="track__body" @tap="startPlay(track)">
            <text class="track__title">{{ track.title }}</text>
            <text class="track__meta">{{ track.artist }} · {{ musicCategoryLabel(track.category) }} · {{ formatCount(track.playCount) }} 次播放</text>
          </view>
          <text
            class="track__like"
            :class="{ 'track__like--on': likedIds.includes(track.id) }"
            @tap="toggleLike(track)"
          >
            {{ likedIds.includes(track.id) ? '♥' : '♡' }}
          </text>
          <text class="track__add" @tap="openPlaylistSheet(track)">＋</text>
        </view>
      </view>
    </template>

    <template v-else-if="tab === 'playlists'">
      <AppEmpty v-if="!playlists.length" text="还没有公开歌单" />
      <view v-else class="playlist-list">
        <view v-for="item in playlists" :key="item.id" class="playlist" @tap="openPlaylist(item.id)">
          <view class="playlist__cover">
            <image v-if="item.coverUrl" class="playlist__image" :src="item.coverUrl" mode="aspectFill" />
            <text v-else class="playlist__icon">♪</text>
          </view>
          <view class="playlist__body">
            <text class="playlist__name">{{ item.name }}</text>
            <text class="playlist__meta">{{ item.trackCount }} 首{{ item.description ? ` · ${item.description}` : '' }}</text>
          </view>
          <text class="playlist__arrow">›</text>
        </view>
        <view class="playlist-actions">
          <AppButton label="我的歌单" type="ghost" size="small" @tap="navigate(routes.blog.me)" />
        </view>
      </view>
    </template>

    <template v-else>
      <AppLoading v-if="likedLoading" text="喜欢列表加载中…" />
      <AppEmpty v-else-if="!likedIds.length" text="还没有喜欢的歌，去曲库点个心" />
      <view v-else class="track-list">
        <view v-for="track in tracks.filter((item) => likedIds.includes(item.id))" :key="track.id" class="track" @tap="startPlay(track)">
          <image v-if="track.coverUrl" class="track__cover" :src="track.coverUrl" mode="aspectFill" />
          <view class="track__body">
            <text class="track__title">{{ track.title }}</text>
            <text class="track__meta">{{ track.artist }}</text>
          </view>
          <text class="track__like track__like--on" @tap.stop="toggleLike(track)">♥</text>
        </view>
      </view>
    </template>

    <view v-if="player.track" class="queue-entry">
      <text class="queue-entry__text">正在播放 · {{ player.track.title }}</text>
      <text class="queue-entry__btn" @tap="queueOpen = true">队列 {{ player.queue.length }}</text>
    </view>

    <MiniPlayer />

    <view v-if="queueOpen" class="mask" @tap="queueOpen = false">
      <view class="sheet" @tap.stop>
        <view class="ah-between">
          <text class="sheet__title">播放队列</text>
          <text class="sheet__mode" @tap="cycleMode()">{{ modeText(player.mode) }}循环</text>
        </view>
        <scroll-view class="queue" scroll-y>
          <view
            v-for="(item, index) in player.queue"
            :key="item.id"
            class="queue__item"
            :class="{ 'queue__item--on': player.track?.id === item.id }"
            @tap="startPlay(item)"
          >
            <text class="queue__index">{{ index + 1 }}</text>
            <view class="queue__body">
              <text class="queue__title">{{ item.title }}</text>
              <text class="queue__meta">{{ item.artist }}</text>
            </view>
          </view>
        </scroll-view>
        <view class="queue__foot">
          <AppButton label="上一首" type="ghost" size="small" @tap="prev" />
          <AppButton :label="player.playing ? '暂停' : '播放'" size="small" @tap="togglePlay" />
          <AppButton label="下一首" type="ghost" size="small" @tap="next" />
        </view>
      </view>
    </view>

    <view v-if="playlistSheet" class="mask" @tap="playlistSheet = false">
      <view class="sheet" @tap.stop>
        <text class="sheet__title">收藏到歌单</text>
        <view v-for="item in myPlaylistList" :key="item.id" class="sheet__item" @tap="addToPlaylist(item)">
          <text>{{ item.name }}</text>
          <text class="sheet__count">{{ item.trackCount }} 首</text>
        </view>
        <view v-if="!myPlaylistList.length" class="sheet__empty">
          <text>还没有自建歌单，先建一个</text>
        </view>
        <view class="sheet__create">
          <input v-model="newPlaylistName" class="sheet__input" type="text" maxlength="30" placeholder="新歌单名称" placeholder-class="upload__placeholder" />
          <AppButton label="新建" size="small" @tap="createAndAdd" />
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
.music__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-bottom: 14px;
}

.music__upload {
  font-size: 13px;
  color: var(--ah-brand);
}

.upload {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  margin-bottom: 14px;
}

.upload__input {
  height: 38px;
  font-size: 14px;
  border-bottom: 1px solid var(--ah-line);
}

.upload__placeholder {
  color: var(--ah-ink-3);
}

.upload__categories {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.upload__files {
  display: flex;
  gap: 16px;
}

.upload__file {
  font-size: 13px;
  color: var(--ah-brand);
}

.chip {
  padding: 5px 12px;
  border-radius: 999px;
  background: var(--ah-fill);
  color: var(--ah-ink-2);
  font-size: 12px;
  white-space: nowrap;
}

.chip--on {
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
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

.categories {
  margin-bottom: 12px;
  white-space: nowrap;
}

.categories__inner {
  display: flex;
  gap: 8px;
}

.featured {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  margin-bottom: 16px;
}

.featured__card {
  position: relative;
  height: 120px;
  border-radius: var(--ah-radius);
  overflow: hidden;
  background: linear-gradient(160deg, #3b6ef5, #6b8ff8);
}

.featured__card--1 {
  background: linear-gradient(160deg, #7b5cf0, #a58bf7);
}

.featured__card--2 {
  background: linear-gradient(160deg, #0f9b8e, #54c7bd);
}

.featured__cover {
  width: 100%;
  height: 100%;
  opacity: 0.75;
}

.featured__mask {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  padding: 8px;
  background: linear-gradient(transparent, rgba(0, 0, 0, 0.55));
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.featured__title {
  color: #fff;
  font-size: 13px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.featured__artist {
  color: rgba(255, 255, 255, 0.8);
  font-size: 11px;
}

.track-list,
.playlist-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.track {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.track--on {
  border-color: var(--ah-brand);
  background: var(--ah-brand-soft);
}

.track__cover {
  width: 46px;
  height: 46px;
  border-radius: 8px;
  flex-shrink: 0;
}

.track__body {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.track__title {
  font-size: 14px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.track__meta {
  font-size: 11px;
  color: var(--ah-ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.track__like,
.track__add {
  width: 32px;
  text-align: center;
  font-size: 17px;
  color: var(--ah-ink-3);
}

.track__like--on {
  color: var(--ah-danger);
}

.playlist {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.playlist__cover {
  width: 52px;
  height: 52px;
  border-radius: 10px;
  background: linear-gradient(160deg, #3b6ef5, #6b8ff8);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
}

.playlist__image {
  width: 100%;
  height: 100%;
}

.playlist__icon {
  color: #fff;
  font-size: 22px;
}

.playlist__body {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.playlist__name {
  font-size: 14px;
  font-weight: 600;
}

.playlist__meta {
  font-size: 11px;
  color: var(--ah-ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.playlist__arrow {
  color: var(--ah-ink-3);
}

.playlist-actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 4px;
}

.search {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 40px;
  padding: 0 12px;
  border-radius: 12px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  margin-bottom: 12px;
}

.search__icon {
  font-size: 15px;
  color: var(--ah-ink-3);
}

.search__input {
  flex: 1;
  height: 100%;
  font-size: 13px;
}

.search__clear {
  font-size: 12px;
  color: var(--ah-brand);
}

.section {
  margin-bottom: 16px;
}

.section__scroll {
  margin-top: 8px;
  white-space: nowrap;
}

.section__row {
  display: flex;
  gap: 8px;
}

.card {
  width: 104px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 8px;
  border-radius: 12px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.card__cover {
  width: 88px;
  height: 88px;
  border-radius: 8px;
}

.card__title {
  font-size: 12px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card__meta {
  font-size: 10px;
  color: var(--ah-ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chart {
  margin-top: 8px;
  border-radius: 12px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  overflow: hidden;
}

.chart__row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-bottom: 1px solid var(--ah-line);
}

.chart__row:last-child {
  border-bottom: 0;
}

.chart__rank {
  width: 20px;
  font-size: 13px;
  color: var(--ah-ink-3);
  text-align: center;
}

.chart__rank--top {
  color: var(--ah-brand);
  font-weight: 600;
}

.chart__title {
  flex: 1;
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chart__artist {
  font-size: 11px;
  color: var(--ah-ink-3);
  max-width: 90px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chart__count {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.queue-entry {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 8px 12px;
  margin: 12px 0;
  border-radius: 10px;
  background: var(--ah-brand-soft);
}

.queue-entry__text {
  font-size: 12px;
  color: var(--ah-brand);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.queue-entry__btn {
  font-size: 12px;
  color: var(--ah-brand);
}

.sheet__mode {
  font-size: 12px;
  color: var(--ah-brand);
}

.queue {
  max-height: 320px;
}

.queue__item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 8px;
  border-bottom: 1px solid var(--ah-line);
}

.queue__item--on {
  background: var(--ah-brand-soft);
  border-radius: 8px;
}

.queue__index {
  width: 18px;
  text-align: center;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.queue__body {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
}

.queue__title {
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.queue__meta {
  font-size: 10px;
  color: var(--ah-ink-3);
}

.queue__foot {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  padding-top: 4px;
}

.mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 20, 32, 0.5);
  display: flex;
  align-items: flex-end;
  z-index: 40;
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

.sheet__item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px;
  border-radius: 10px;
  background: var(--ah-fill);
  font-size: 14px;
}

.sheet__count {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.sheet__empty {
  font-size: 12px;
  color: var(--ah-ink-3);
  text-align: center;
  padding: 8px 0;
}

.sheet__create {
  display: flex;
  gap: 8px;
  align-items: center;
}

.sheet__input {
  flex: 1;
  height: 38px;
  padding: 0 10px;
  border-radius: 8px;
  background: var(--ah-fill);
  font-size: 13px;
}
</style>
