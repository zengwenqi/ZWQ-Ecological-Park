<script setup lang="ts">
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { navigate, routes } from '@/core/routes'
import { foodAlbum, verdictLabel, type FoodAlbumItem, type FoodMediaType } from '../api'
import { ensureSession, requireLogin } from '../store'

const ready = ref(false)
const loading = ref(true)
const loadingMore = ref(false)
const error = ref('')
const type = ref<FoodMediaType | 'all'>('all')
const items = ref<FoodAlbumItem[]>([])
const total = ref(0)
const page = ref(1)

const imageUrls = computed(() =>
  items.value.filter((item) => item.type === 'image').map((item) => item.url),
)

/** 按月份分组，和网页端相册的时间轴一致 */
const groups = computed(() => {
  const map = new Map<string, FoodAlbumItem[]>()
  items.value.forEach((item) => {
    const key = (item.createdAt || '').slice(0, 7)
    const label = key ? `${key.slice(0, 4)}年${Number(key.slice(5, 7))}月` : '更早'
    if (!map.has(label)) map.set(label, [])
    map.get(label)!.push(item)
  })
  return Array.from(map.entries()).map(([label, list]) => ({ label, list }))
})

async function load(target = 1) {
  if (target === 1) {
    loading.value = true
    error.value = ''
  } else {
    loadingMore.value = true
  }
  try {
    const ok = await ensureSession()
    if (!ok) {
      ready.value = true
      return
    }
    ready.value = true
    const result = await foodAlbum(type.value, target, 30)
    total.value = result.total || 0
    items.value = target === 1 ? result.items || [] : [...items.value, ...(result.items || [])]
    page.value = target
  } catch (err) {
    if (target === 1) error.value = errorText(err)
  } finally {
    loading.value = false
    loadingMore.value = false
  }
}

function pickType(value: FoodMediaType | 'all') {
  type.value = value
  load(1)
}

function open(id: string) {
  navigate(`${routes.blog.foodDetail}?id=${encodeURIComponent(id)}`)
}

function openMedia(item: FoodAlbumItem) {
  if (item.type !== 'image') {
    open(item.checkinId)
    return
  }
  uni.previewImage({ urls: imageUrls.value, current: item.url })
}

function goLogin() {
  requireLogin('请先登录')
}

onShow(() => {
  if (!ready.value) load()
})
</script>

<template>
  <view class="ah-page album">
    <AppLoading v-if="loading" text="相册加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />

    <view v-else-if="!ready" class="login-tip">
      <text class="login-tip__title">登录后查看食记相册</text>
      <text class="login-tip__desc">所有打卡图片与视频会汇总到这里</text>
      <AppButton label="去登录" @tap="goLogin" />
    </view>

    <template v-else>
      <view class="head">
        <text class="ah-title">食记相册</text>
        <view class="filters">
          <text class="filter" :class="{ 'filter--on': type === 'all' }" @tap="pickType('all')">全部</text>
          <text class="filter" :class="{ 'filter--on': type === 'image' }" @tap="pickType('image')">图片</text>
          <text class="filter" :class="{ 'filter--on': type === 'video' }" @tap="pickType('video')">视频</text>
        </view>
      </view>

      <text class="count">共 {{ total }} 项</text>

      <AppEmpty v-if="!items.length" text="还没有图片或视频" />
      <view v-else class="groups">
        <view v-for="group in groups" :key="group.label" class="group">
          <view class="group__head">
            <text class="group__label">{{ group.label }}</text>
            <text class="group__count">{{ group.list.length }} 项</text>
          </view>
          <view class="grid">
            <view v-for="item in group.list" :key="`${item.checkinId}-${item.url}`" class="cell" @tap="openMedia(item)">
              <image v-if="item.type === 'image'" class="cell__media" :src="item.url" mode="aspectFill" />
              <video v-else class="cell__media" :src="item.url" :controls="false" object-fit="cover" />
              <view class="cell__mask">
                <text class="cell__name">{{ item.spotName }}</text>
                <text class="cell__verdict" :class="`cell__verdict--${item.verdict}`">{{ verdictLabel(item.verdict) }}</text>
              </view>
              <text v-if="item.type === 'video'" class="cell__play">▶</text>
            </view>
          </view>
        </view>

        <AppButton
          v-if="items.length < total"
          label="加载更多"
          type="ghost"
          block
          :loading="loadingMore"
          @tap="load(page + 1)"
        />
      </view>
    </template>
  </view>
</template>

<style scoped lang="scss">
.album {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-bottom: 6px;
}

.filters {
  display: flex;
  gap: 6px;
}

.filter {
  padding: 4px 10px;
  border-radius: 8px;
  font-size: 12px;
  color: var(--ah-ink-3);
}

.filter--on {
  background: var(--ah-card);
  color: var(--ah-ink);
  border: 1px solid var(--ah-line);
}

.count {
  display: block;
  font-size: 11px;
  color: var(--ah-ink-3);
  margin-bottom: 12px;
}

.grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
}

.groups {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.group__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 8px;
}

.group__label {
  font-size: 13px;
  font-weight: 600;
}

.group__count {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.cell__play {
  position: absolute;
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.45);
  color: #fff;
  font-size: 12px;
  text-align: center;
  line-height: 28px;
}

.cell {
  position: relative;
  border-radius: 8px;
  overflow: hidden;
}

.cell__media {
  width: 100%;
  height: 110px;
  display: block;
  background: #000;
}

.cell__mask {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  padding: 4px 6px;
  background: linear-gradient(transparent, rgba(0, 0, 0, 0.55));
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 4px;
}

.cell__name {
  font-size: 10px;
  color: #fff;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cell__verdict {
  font-size: 9px;
  padding: 0 4px;
  border-radius: 3px;
  color: #fff;
}

.cell__verdict--good {
  background: rgba(24, 160, 88, 0.9);
}

.cell__verdict--bad {
  background: rgba(229, 72, 77, 0.9);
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
}
</style>
