<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatCount, formatDateTime } from '@/core/format'
import { navigate, routes } from '@/core/routes'
import {
  addFoodWant,
  deleteFoodCheckin,
  foodDetail,
  likeFoodCheckin,
  myFoodWants,
  priceText,
  removeFoodWant,
  unlikeFoodCheckin,
  verdictLabel,
  type FoodCheckin,
} from '../api'
import { ensureSession } from '../store'

const id = ref('')
const detail = ref<FoodCheckin | null>(null)
const loading = ref(true)
const error = ref('')
const likeBusy = ref(false)
const wantBusy = ref(false)
const wantId = ref('')

const spot = computed(() => detail.value?.spot || null)

async function load() {
  if (!id.value) return
  loading.value = true
  error.value = ''
  try {
    detail.value = await foodDetail(id.value)
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

async function loadWantId() {
  if (!detail.value?.wanted) {
    wantId.value = ''
    return
  }
  try {
    const wants = await myFoodWants()
    wantId.value = wants.find((item) => item.sourceCheckinId === detail.value?.id)?.id || ''
  } catch {
    wantId.value = ''
  }
}

async function toggleLike() {
  if (!detail.value || likeBusy.value) return
  if (!(await ensureSession())) {
    uni.showToast({ title: '登录后才能点赞', icon: 'none' })
    return
  }
  likeBusy.value = true
  try {
    const result = detail.value.liked
      ? await unlikeFoodCheckin(detail.value.id)
      : await likeFoodCheckin(detail.value.id)
    detail.value.liked = result.liked
    detail.value.likeCount = result.likeCount
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    likeBusy.value = false
  }
}

async function toggleWant() {
  if (!detail.value || wantBusy.value) return
  if (!(await ensureSession())) {
    uni.showToast({ title: '登录后才能收藏待打卡', icon: 'none' })
    return
  }
  wantBusy.value = true
  try {
    if (detail.value.wanted) {
      if (!wantId.value) await loadWantId()
      if (wantId.value) {
        await removeFoodWant(wantId.value)
      }
      detail.value.wanted = false
      detail.value.wantCount = Math.max(0, detail.value.wantCount - 1)
    } else {
      await addFoodWant({ checkinId: detail.value.id })
      detail.value.wanted = true
      detail.value.wantCount += 1
      await loadWantId()
    }
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    wantBusy.value = false
  }
}

function edit() {
  if (!detail.value) return
  navigate(`${routes.blog.foodPublish}?id=${encodeURIComponent(detail.value.id)}`)
}

function remove() {
  if (!detail.value) return
  uni.showModal({
    title: '删除食记',
    content: '删除后不可恢复，确定删除吗？',
    success: async (res) => {
      if (!res.confirm) return
      try {
        await deleteFoodCheckin(detail.value!.id)
        uni.showToast({ title: '已删除', icon: 'none' })
        setTimeout(() => uni.navigateBack(), 300)
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      }
    },
  })
}

function openSpot() {
  if (!spot.value) return
  navigate(`${routes.blog.foodSpot}?id=${encodeURIComponent(spot.value.id)}`)
}

onLoad((query) => {
  id.value = (query?.id as string) || ''
  if (!id.value) {
    error.value = '缺少食记标识'
    loading.value = false
    return
  }
  load()
})

onShow(() => {
  if (detail.value) loadWantId()
})
</script>

<template>
  <view class="ah-page food-detail">
    <AppLoading v-if="loading" text="加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />

    <template v-else-if="detail">
      <view v-if="detail.media.length" class="gallery">
        <scroll-view class="gallery__scroll" scroll-x>
          <view class="gallery__inner">
            <view v-for="(item, index) in detail.media" :key="index" class="gallery__item">
              <image v-if="item.type === 'image'" class="gallery__media" :src="item.url" mode="aspectFill" />
              <video v-else class="gallery__media" :src="item.url" :controls="true" object-fit="cover" />
            </view>
          </view>
        </scroll-view>
      </view>

      <view class="head">
        <view class="head__row">
          <text class="head__name">{{ detail.spot.name }}</text>
          <text class="head__verdict" :class="`head__verdict--${detail.verdict}`">{{ verdictLabel(detail.verdict) }}</text>
        </view>
        <text v-if="detail.rating" class="head__rating">{{ '★'.repeat(detail.rating) }}</text>
        <text class="head__meta" @tap="openSpot">
          {{ detail.spot.city }}{{ detail.spot.category ? ` · ${detail.spot.category}` : '' }}{{ priceText(detail.spot.pricePerPerson) ? ` · ${priceText(detail.spot.pricePerPerson)}` : '' }}
        </text>
        <text v-if="detail.spot.address" class="head__address">{{ detail.spot.address }}</text>
        <view class="head__foot">
          <text>{{ detail.authorName }}</text>
          <text>· {{ formatDateTime(detail.createdAt) }}</text>
          <text v-if="detail.visibility === 'private'">· 仅自己可见</text>
        </view>
      </view>

      <text v-if="detail.content" class="content">{{ detail.content }}</text>

      <view class="actions">
        <view class="action" :class="{ 'action--on': detail.liked }" @tap="toggleLike">
          <text class="action__icon">♥</text>
          <text>{{ detail.likeCount }} 赞</text>
        </view>
        <view class="action" :class="{ 'action--on': detail.wanted }" @tap="toggleWant">
          <text class="action__icon">☆</text>
          <text>{{ detail.wantCount }} 想去</text>
        </view>
        <text class="action__views">{{ formatCount(detail.viewCount) }} 浏览</text>
      </view>

      <view v-if="detail.mine" class="owner">
        <AppButton label="编辑" type="ghost" size="small" @tap="edit" />
        <AppButton label="删除" type="ghost" size="small" @tap="remove" />
      </view>

      <text class="more" @tap="openSpot">查看这家店的其他食记 ›</text>
    </template>
  </view>
</template>

<style scoped lang="scss">
.food-detail {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.gallery {
  margin-bottom: 14px;
}

.gallery__scroll {
  width: 100%;
  white-space: nowrap;
}

.gallery__inner {
  display: flex;
  gap: 8px;
}

.gallery__item {
  flex-shrink: 0;
  width: 78%;
}

.gallery__media {
  width: 100%;
  height: 220px;
  border-radius: var(--ah-radius);
  display: block;
  background: #000;
}

.head {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--ah-line);
}

.head__row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.head__name {
  font-size: 20px;
  font-weight: 600;
  flex: 1;
}

.head__verdict {
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 11px;
  color: #fff;
}

.head__verdict--good {
  background: var(--ah-success);
}

.head__verdict--bad {
  background: var(--ah-danger);
}

.head__rating {
  font-size: 13px;
  color: #f5a623;
}

.head__meta {
  font-size: 12px;
  color: var(--ah-brand);
}

.head__address {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.head__foot {
  display: flex;
  gap: 4px;
  font-size: 11px;
  color: var(--ah-ink-3);
  margin-top: 2px;
}

.content {
  display: block;
  padding: 14px 0;
  font-size: 14px;
  line-height: 1.8;
  white-space: pre-wrap;
  word-break: break-word;
}

.actions {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 0;
  border-top: 1px solid var(--ah-line);
}

.action {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 8px 14px;
  border-radius: 999px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 13px;
  color: var(--ah-ink-2);
}

.action--on {
  border-color: var(--ah-brand);
  color: var(--ah-brand);
  background: var(--ah-brand-soft);
}

.action__icon {
  font-size: 15px;
}

.action__views {
  margin-left: auto;
  font-size: 11px;
  color: var(--ah-ink-3);
}

.owner {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
}

.more {
  display: block;
  padding: 14px 0;
  text-align: center;
  font-size: 13px;
  color: var(--ah-brand);
}
</style>
