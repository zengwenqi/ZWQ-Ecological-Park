<script setup lang="ts">
import { computed, ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatCount, formatRelative } from '@/core/format'
import { navigate, routes } from '@/core/routes'
import { foodSpotCheckins, priceText, verdictLabel, type FoodCheckin, type FoodSpot } from '../api'

const id = ref('')
const items = ref<FoodCheckin[]>([])
const loading = ref(true)
const error = ref('')

const spot = computed<FoodSpot | null>(() => items.value[0]?.spot || null)
const goodCount = computed(() => items.value.filter((item) => item.verdict === 'good').length)
const badCount = computed(() => items.value.filter((item) => item.verdict === 'bad').length)

async function load() {
  if (!id.value) return
  loading.value = true
  error.value = ''
  try {
    items.value = await foodSpotCheckins(id.value)
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

function openDetail(checkinId: string) {
  navigate(`${routes.blog.foodDetail}?id=${encodeURIComponent(checkinId)}`)
}

function publishHere() {
  if (!spot.value) {
    navigate(routes.blog.foodPublish)
    return
  }
  const query = [
    `spotId=${encodeURIComponent(spot.value.id)}`,
    `name=${encodeURIComponent(spot.value.name)}`,
    `address=${encodeURIComponent(spot.value.address || '')}`,
    `city=${encodeURIComponent(spot.value.city || '')}`,
    `category=${encodeURIComponent(spot.value.category || '')}`,
    `price=${encodeURIComponent(String(spot.value.pricePerPerson || ''))}`,
  ].join('&')
  navigate(`${routes.blog.foodPublish}?${query}`)
}

onLoad((query) => {
  id.value = (query?.id as string) || ''
  if (!id.value) {
    error.value = '缺少店铺标识'
    loading.value = false
    return
  }
  load()
})

onShow(() => {
  if (id.value && !loading.value) load()
})
</script>

<template>
  <view class="ah-page food-spot">
    <AppLoading v-if="loading" text="店铺加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />

    <template v-else-if="spot">
      <view class="head">
        <text class="head__name">{{ spot.name }}</text>
        <text class="head__meta">
          {{ spot.city }}{{ spot.category ? ` · ${spot.category}` : '' }}{{ priceText(spot.pricePerPerson) ? ` · ${priceText(spot.pricePerPerson)}` : '' }}
        </text>
        <text v-if="spot.address" class="head__address">{{ spot.address }}</text>
        <view class="head__stats">
          <text class="head__good">推荐 {{ goodCount }}</text>
          <text class="head__bad">踩雷 {{ badCount }}</text>
          <text>共 {{ items.length }} 条食记</text>
        </view>
        <AppButton label="在这里记一笔" block @tap="publishHere" />
      </view>

      <AppEmpty v-if="!items.length" text="还没有人在这里打卡" />
      <view v-else class="list">
        <view v-for="item in items" :key="item.id" class="checkin" @tap="openDetail(item.id)">
          <view v-if="item.media.length" class="checkin__media">
            <image
              v-if="item.media[0].type === 'image'"
              class="checkin__image"
              :src="item.media[0].url"
              mode="aspectFill"
            />
            <video v-else class="checkin__image" :src="item.media[0].url" :controls="false" object-fit="cover" />
            <text class="checkin__verdict" :class="`checkin__verdict--${item.verdict}`">{{ verdictLabel(item.verdict) }}</text>
          </view>
          <view class="checkin__body">
            <view class="checkin__row">
              <text class="checkin__author">{{ item.authorName }}</text>
              <text v-if="item.rating" class="checkin__rating">{{ '★'.repeat(item.rating) }}</text>
            </view>
            <text v-if="item.content" class="checkin__content ah-clamp-2">{{ item.content }}</text>
            <view class="checkin__foot">
              <text>{{ formatRelative(item.createdAt) }}</text>
              <text>· ♥ {{ formatCount(item.likeCount) }}</text>
              <text>· 想去 {{ formatCount(item.wantCount) }}</text>
            </view>
          </view>
        </view>
      </view>
    </template>

    <AppEmpty v-else text="店铺还没有公开记录" />
  </view>
</template>

<style scoped lang="scss">
.food-spot {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.head {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 16px;
  border-radius: var(--ah-radius);
  background: linear-gradient(150deg, #2b3f73, #3b6ef5);
  color: #fff;
  margin-bottom: 14px;
}

.head__name {
  font-size: 20px;
  font-weight: 600;
}

.head__meta {
  font-size: 12px;
  color: rgba(255, 255, 255, 0.82);
}

.head__address {
  font-size: 11px;
  color: rgba(255, 255, 255, 0.68);
}

.head__stats {
  display: flex;
  gap: 10px;
  font-size: 11px;
  color: rgba(255, 255, 255, 0.82);
  margin-bottom: 4px;
}

.head__good {
  color: #b7f0cd;
}

.head__bad {
  color: #ffc9c9;
}

.list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.checkin {
  display: flex;
  gap: 10px;
  padding: 10px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.checkin__media {
  position: relative;
  flex-shrink: 0;
}

.checkin__image {
  width: 96px;
  height: 96px;
  border-radius: 8px;
  display: block;
}

.checkin__verdict {
  position: absolute;
  left: 4px;
  bottom: 4px;
  padding: 1px 6px;
  border-radius: 4px;
  font-size: 10px;
  color: #fff;
}

.checkin__verdict--good {
  background: rgba(24, 160, 88, 0.9);
}

.checkin__verdict--bad {
  background: rgba(229, 72, 77, 0.9);
}

.checkin__body {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.checkin__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.checkin__author {
  font-size: 13px;
  font-weight: 600;
}

.checkin__rating {
  font-size: 11px;
  color: #f5a623;
}

.checkin__content {
  font-size: 12px;
  line-height: 1.6;
  color: var(--ah-ink-2);
}

.checkin__foot {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  font-size: 11px;
  color: var(--ah-ink-3);
}
</style>
