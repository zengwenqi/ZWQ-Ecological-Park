<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onPageScroll } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatCount } from '@/core/format'
import { back } from '@/core/routes'
import MiniPlayer from '../MiniPlayer.vue'
import { player, playTrack as play, syncScroll } from '../player'
import {
  deletePlaylist,
  musicCategoryLabel,
  playlistDetail,
  removePlaylistTrack,
  updatePlaylist,
  type MusicTrack,
  type PlaylistDetail,
} from '../api'

const id = ref('')
const detail = ref<PlaylistDetail | null>(null)
const loading = ref(true)
const error = ref('')

const editing = ref(false)
const name = ref('')
const description = ref('')
const saving = ref(false)

const tracks = computed(() => detail.value?.tracks || [])
const playlist = computed(() => detail.value?.playlist || null)

async function load() {
  if (!id.value) return
  loading.value = true
  error.value = ''
  try {
    detail.value = await playlistDetail(id.value)
    name.value = detail.value.playlist.name
    description.value = detail.value.playlist.description
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

function playTrack(track: MusicTrack) {
  play(track, tracks.value)
}

async function save() {
  if (!playlist.value || saving.value) return
  if (!name.value.trim()) {
    uni.showToast({ title: '歌单名不能为空', icon: 'none' })
    return
  }
  saving.value = true
  try {
    await updatePlaylist(playlist.value.id, {
      name: name.value.trim(),
      description: description.value.trim(),
    })
    await load()
    editing.value = false
    uni.showToast({ title: '已保存', icon: 'none' })
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    saving.value = false
  }
}

async function toggleVisibility() {
  if (!playlist.value) return
  try {
    await updatePlaylist(playlist.value.id, { visibility: playlist.value.visibility !== 1 })
    await load()
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  }
}

function removeTrack(track: MusicTrack) {
  if (!playlist.value) return
  uni.showModal({
    title: '移出歌单',
    content: `把「${track.title}」移出歌单？`,
    success: async (res) => {
      if (!res.confirm) return
      try {
        await removePlaylistTrack(playlist.value!.id, track.id)
        await load()
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      }
    },
  })
}

function removePlaylist() {
  if (!playlist.value) return
  uni.showModal({
    title: '删除歌单',
    content: '删除后不可恢复，确定删除吗？',
    success: async (res) => {
      if (!res.confirm) return
      try {
        await deletePlaylist(playlist.value!.id)
        uni.showToast({ title: '已删除', icon: 'none' })
        back()
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      }
    },
  })
}

onLoad((query) => {
  id.value = (query?.id as string) || ''
  if (!id.value) {
    error.value = '缺少歌单标识'
    loading.value = false
    return
  }
  load()
})

onPageScroll((event) => {
  syncScroll(event.scrollTop)
})
</script>

<template>
  <view class="ah-page playlist-page">
    <AppLoading v-if="loading" text="歌单加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />

    <template v-else-if="playlist">
      <view class="head">
        <view class="head__cover">
          <image v-if="playlist.coverUrl" class="head__image" :src="playlist.coverUrl" mode="aspectFill" />
          <text v-else class="head__icon">♪</text>
        </view>
        <view class="head__info">
          <template v-if="!editing">
            <text class="head__name">{{ playlist.name }}</text>
            <text class="head__meta">{{ playlist.trackCount }} 首 · {{ playlist.visibility === 1 ? '公开' : '私密' }}</text>
            <text v-if="playlist.description" class="head__desc">{{ playlist.description }}</text>
          </template>
          <template v-else>
            <input v-model="name" class="head__input" type="text" maxlength="40" placeholder="歌单名称" />
            <input v-model="description" class="head__input" type="text" maxlength="120" placeholder="歌单简介" />
          </template>
        </view>
      </view>

      <view v-if="playlist.editable" class="toolbar">
        <template v-if="editing">
          <AppButton label="保存" size="small" :loading="saving" @tap="save" />
          <AppButton label="取消" type="ghost" size="small" @tap="editing = false" />
        </template>
        <template v-else>
          <AppButton label="编辑" type="ghost" size="small" @tap="editing = true" />
          <AppButton :label="playlist.visibility === 1 ? '设为私密' : '设为公开'" type="ghost" size="small" @tap="toggleVisibility" />
          <AppButton label="删除" type="ghost" size="small" @tap="removePlaylist" />
        </template>
      </view>

      <AppEmpty v-if="!tracks.length" text="歌单还是空的" />
      <view v-else class="track-list">
        <view v-for="track in tracks" :key="track.id" class="track" :class="{ 'track--on': player.track?.id === track.id }">
          <image v-if="track.coverUrl" class="track__cover" :src="track.coverUrl" mode="aspectFill" />
          <view class="track__body" @tap="playTrack(track)">
            <text class="track__title">{{ track.title }}</text>
            <text class="track__meta">{{ track.artist }} · {{ musicCategoryLabel(track.category) }} · {{ formatCount(track.playCount) }} 次播放</text>
          </view>
          <text v-if="playlist.editable" class="track__remove" @tap="removeTrack(track)">×</text>
        </view>
      </view>

      <MiniPlayer />
    </template>
  </view>
</template>

<style scoped lang="scss">
.head {
  display: flex;
  gap: 14px;
  align-items: center;
  margin-bottom: 14px;
}

.head__cover {
  width: 84px;
  height: 84px;
  border-radius: 14px;
  background: linear-gradient(160deg, #3b6ef5, #6b8ff8);
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  flex-shrink: 0;
}

.head__image {
  width: 100%;
  height: 100%;
}

.head__icon {
  color: #fff;
  font-size: 32px;
}

.head__info {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.head__name {
  font-size: 18px;
  font-weight: 600;
}

.head__meta {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.head__desc {
  font-size: 12px;
  color: var(--ah-ink-2);
}

.head__input {
  height: 34px;
  padding: 0 8px;
  border-radius: 8px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 13px;
}

.toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 14px;
}

.track-list {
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
  width: 44px;
  height: 44px;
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

.track__remove {
  width: 28px;
  text-align: center;
  color: var(--ah-danger);
  font-size: 16px;
}
</style>
