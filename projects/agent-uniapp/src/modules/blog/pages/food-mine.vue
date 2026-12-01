<script setup lang="ts">
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatRelative } from '@/core/format'
import { navigate, routes } from '@/core/routes'
import {
  deleteFoodCheckin,
  foodStats,
  myFoodCheckins,
  myFoodWants,
  priceText,
  removeFoodWant,
  verdictLabel,
  type FoodCheckin,
  type FoodStats,
  type FoodWant,
} from '../api'
import { ensureSession, requireLogin } from '../store'

type TabKey = 'checkins' | 'wants'

const ready = ref(false)
const loading = ref(true)
const error = ref('')
const tab = ref<TabKey>('checkins')
const stats = ref<FoodStats | null>(null)
const checkins = ref<FoodCheckin[]>([])
const wants = ref<FoodWant[]>([])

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
    ready.value = true
    const [statResult, page] = await Promise.all([foodStats().catch(() => null), myFoodCheckins({ size: 50 })])
    stats.value = statResult
    checkins.value = page.items || []
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

async function loadWants() {
  if (!ready.value) return
  try {
    wants.value = await myFoodWants()
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  }
}

function switchTab(key: TabKey) {
  tab.value = key
  if (key === 'wants') loadWants()
}

function openDetail(id: string) {
  navigate(`${routes.blog.foodDetail}?id=${encodeURIComponent(id)}`)
}

function edit(item: FoodCheckin) {
  navigate(`${routes.blog.foodPublish}?id=${encodeURIComponent(item.id)}`)
}

function remove(item: FoodCheckin) {
  uni.showModal({
    title: '删除食记',
    content: '删除后不可恢复，确定删除吗？',
    success: async (res) => {
      if (!res.confirm) return
      try {
        await deleteFoodCheckin(item.id)
        checkins.value = checkins.value.filter((row) => row.id !== item.id)
        uni.showToast({ title: '已删除', icon: 'none' })
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      }
    },
  })
}

function removeWant(item: FoodWant) {
  uni.showModal({
    title: '移除待打卡',
    content: `把「${item.spot.name}」从待打卡移除？`,
    success: async (res) => {
      if (!res.confirm) return
      try {
        await removeFoodWant(item.id)
        wants.value = wants.value.filter((row) => row.id !== item.id)
      } catch (err) {
        uni.showToast({ title: errorText(err), icon: 'none' })
      }
    },
  })
}

function publishFromWant(item: FoodWant) {
  const query = [
    `spotId=${encodeURIComponent(item.spot.id)}`,
    `name=${encodeURIComponent(item.spot.name)}`,
    `address=${encodeURIComponent(item.spot.address || '')}`,
    `city=${encodeURIComponent(item.spot.city || '')}`,
    `category=${encodeURIComponent(item.spot.category || '')}`,
    `price=${encodeURIComponent(String(item.spot.pricePerPerson || ''))}`,
  ].join('&')
  navigate(`${routes.blog.foodPublish}?${query}`)
}

function goLogin() {
  requireLogin('请先登录')
}

onShow(() => {
  if (!ready.value) load()
})
</script>

<template>
  <view class="ah-page food-mine">
    <AppLoading v-if="loading" text="加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />

    <view v-else-if="!ready" class="login-tip">
      <text class="login-tip__title">登录后查看我的食记</text>
      <text class="login-tip__desc">打卡、待打卡和相册都在这里</text>
      <AppButton label="去登录" @tap="goLogin" />
    </view>

    <template v-else>
      <view class="head">
        <text class="ah-title">我的食记</text>
        <view class="head__actions">
          <text class="head__link" @tap="navigate(routes.blog.foodAlbum)">相册</text>
          <AppButton label="记一笔" size="small" @tap="navigate(routes.blog.foodPublish)" />
        </view>
      </view>

      <view class="stats">
        <view class="stat">
          <text class="stat__value stat__value--good">{{ stats?.mineGood ?? 0 }}</text>
          <text class="stat__label">推荐</text>
        </view>
        <view class="stat">
          <text class="stat__value stat__value--bad">{{ stats?.mineBad ?? 0 }}</text>
          <text class="stat__label">踩雷</text>
        </view>
        <view class="stat">
          <text class="stat__value">{{ stats?.mineWant ?? 0 }}</text>
          <text class="stat__label">待打卡</text>
        </view>
      </view>

      <view class="tabs">
        <text class="tab" :class="{ 'tab--on': tab === 'checkins' }" @tap="switchTab('checkins')">我的打卡</text>
        <text class="tab" :class="{ 'tab--on': tab === 'wants' }" @tap="switchTab('wants')">待打卡</text>
      </view>

      <template v-if="tab === 'checkins'">
        <AppEmpty v-if="!checkins.length" text="还没有打卡记录" action-text="去记一笔" @action="navigate(routes.blog.foodPublish)" />
        <view v-else class="list">
          <view v-for="item in checkins" :key="item.id" class="item">
            <view class="item__tap" @tap="openDetail(item.id)">
              <view class="item__row">
                <text class="item__name">{{ item.spot.name }}</text>
                <text class="item__verdict" :class="`item__verdict--${item.verdict}`">{{ verdictLabel(item.verdict) }}</text>
              </view>
              <text class="item__meta">
                {{ item.spot.city }}{{ priceText(item.spot.pricePerPerson) ? ` · ${priceText(item.spot.pricePerPerson)}` : '' }}
                · {{ formatRelative(item.createdAt) }}
                <template v-if="item.visibility === 'private'"> · 私密</template>
              </text>
              <text v-if="item.content" class="item__content ah-clamp-2">{{ item.content }}</text>
            </view>
            <view class="item__actions">
              <text class="item__action" @tap="edit(item)">编辑</text>
              <text class="item__action item__action--danger" @tap="remove(item)">删除</text>
            </view>
          </view>
        </view>
      </template>

      <template v-else>
        <AppEmpty v-if="!wants.length" text="还没有待打卡的店" />
        <view v-else class="list">
          <view v-for="item in wants" :key="item.id" class="item">
            <view class="item__row">
              <text class="item__name">{{ item.spot.name }}</text>
              <text v-if="item.note" class="item__note">{{ item.note }}</text>
            </view>
            <text class="item__meta">
              {{ item.spot.city }}{{ item.spot.category ? ` · ${item.spot.category}` : '' }}
              <template v-if="item.sourceAuthor"> · 来自 {{ item.sourceAuthor }}</template>
            </text>
            <text class="item__content">{{ item.spot.address }}</text>
            <view class="item__actions">
              <text class="item__action" @tap="publishFromWant(item)">去打卡</text>
              <text class="item__action item__action--danger" @tap="removeWant(item)">移除</text>
            </view>
          </view>
        </view>
      </template>
    </template>
  </view>
</template>

<style scoped lang="scss">
.food-mine {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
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

.head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-bottom: 12px;
}

.head__actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.head__link {
  font-size: 12px;
  color: var(--ah-brand);
}

.stats {
  display: flex;
  justify-content: space-between;
  padding: 12px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  margin-bottom: 12px;
}

.stat {
  display: flex;
  flex-direction: column;
  align-items: center;
  flex: 1;
  gap: 2px;
}

.stat__value {
  font-size: 16px;
  font-weight: 600;
  color: var(--ah-brand);
}

.stat__value--good {
  color: var(--ah-success);
}

.stat__value--bad {
  color: var(--ah-danger);
}

.stat__label {
  font-size: 11px;
  color: var(--ah-ink-3);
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
  flex-direction: column;
  gap: 6px;
  padding: 12px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.item__row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.item__name {
  font-size: 14px;
  font-weight: 600;
}

.item__verdict {
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 10px;
  color: #fff;
}

.item__verdict--good {
  background: var(--ah-success);
}

.item__verdict--bad {
  background: var(--ah-danger);
}

.item__note {
  font-size: 11px;
  color: var(--ah-brand);
}

.item__meta {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.item__content {
  font-size: 12px;
  line-height: 1.6;
  color: var(--ah-ink-2);
}

.item__actions {
  display: flex;
  gap: 14px;
}

.item__action {
  font-size: 12px;
  color: var(--ah-brand);
}

.item__action--danger {
  color: var(--ah-danger);
}
</style>
