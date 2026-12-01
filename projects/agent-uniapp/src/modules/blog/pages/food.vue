<script setup lang="ts">
import { ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatCount, formatRelative } from '@/core/format'
import { navigate, routes } from '@/core/routes'
import {
  addFoodWant,
  foodCities,
  foodFeed,
  foodSpots,
  foodStats,
  likeFoodCheckin,
  myFoodWants,
  priceText,
  removeFoodWant,
  unlikeFoodCheckin,
  verdictLabel,
  type FoodCheckin,
  type FoodCity,
  type FoodSpotSummary,
  type FoodStats,
  type FoodVerdict,
} from '../api'
import { ensureSession, requireLogin } from '../store'

type TabKey = 'feed' | 'spots'

const tab = ref<TabKey>('feed')
const verdict = ref<FoodVerdict | 'all'>('all')
const sort = ref<'latest' | 'hot'>('latest')
const city = ref('')
const feed = ref<FoodCheckin[]>([])
const spots = ref<FoodSpotSummary[]>([])
const cities = ref<FoodCity[]>([])
const stats = ref<FoodStats | null>(null)
const loading = ref(true)
const error = ref('')
const page = ref(1)
const total = ref(0)
const loadingMore = ref(false)
const wantMap = ref<Record<string, string>>({})
const busyId = ref('')
const spotKeyword = ref('')

/** 我的“想去”按店铺索引，方便卡片上直接切换 */
async function loadWants() {
  if (!(await ensureSession())) return
  try {
    const list = await myFoodWants()
    const map: Record<string, string> = {}
    ;(list || []).forEach((item) => {
      map[item.spot.id] = item.id
    })
    wantMap.value = map
  } catch {
    /* 登录态异常时静默 */
  }
}

async function toggleLike(item: FoodCheckin) {
  if (!(await ensureSession())) {
    requireLogin('登录后才能点赞')
    return
  }
  if (busyId.value) return
  busyId.value = item.id
  try {
    if (item.liked) {
      await unlikeFoodCheckin(item.id)
      item.liked = false
      item.likeCount = Math.max(0, item.likeCount - 1)
    } else {
      await likeFoodCheckin(item.id)
      item.liked = true
      item.likeCount += 1
    }
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    busyId.value = ''
  }
}

async function toggleWant(item: FoodCheckin) {
  if (!(await ensureSession())) {
    requireLogin('登录后才能收藏想去')
    return
  }
  if (busyId.value) return
  busyId.value = item.id
  try {
    const wantId = wantMap.value[item.spot.id]
    if (item.wanted && wantId) {
      await removeFoodWant(wantId)
      delete wantMap.value[item.spot.id]
      item.wanted = false
      item.wantCount = Math.max(0, item.wantCount - 1)
    } else {
      const want = await addFoodWant({ spotId: item.spot.id })
      wantMap.value[item.spot.id] = want.id
      item.wanted = true
      item.wantCount += 1
    }
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    busyId.value = ''
  }
}

async function loadFeed(target = 1) {
  if (target === 1) {
    loading.value = true
    error.value = ''
  } else {
    loadingMore.value = true
  }
  try {
    const result = await foodFeed({
      verdict: verdict.value,
      city: city.value || undefined,
      page: target,
      size: 12,
      sort: sort.value,
    })
    total.value = result.total || 0
    feed.value = target === 1 ? result.items || [] : [...feed.value, ...(result.items || [])]
    page.value = target
  } catch (err) {
    if (target === 1) error.value = errorText(err)
  } finally {
    loading.value = false
    loadingMore.value = false
  }
}

async function loadSpots() {
  loading.value = true
  error.value = ''
  try {
    spots.value = await foodSpots(city.value || undefined, spotKeyword.value.trim() || undefined)
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

async function loadMeta() {
  const [cityList, statResult] = await Promise.all([foodCities().catch(() => []), foodStats().catch(() => null)])
  cities.value = cityList || []
  stats.value = statResult
}

function switchTab(key: TabKey) {
  tab.value = key
  if (key === 'feed') loadFeed(1)
  else loadSpots()
}

function pickCity(value: string) {
  city.value = city.value === value ? '' : value
  if (tab.value === 'feed') loadFeed(1)
  else loadSpots()
}

function pickVerdict(value: FoodVerdict | 'all') {
  verdict.value = value
  loadFeed(1)
}

function pickSort(value: 'latest' | 'hot') {
  sort.value = value
  loadFeed(1)
}

function openDetail(id: string) {
  navigate(`${routes.blog.foodDetail}?id=${encodeURIComponent(id)}`)
}

function openSpot(item: FoodSpotSummary) {
  navigate(`${routes.blog.foodSpot}?id=${encodeURIComponent(item.id)}`)
}

function openPublish() {
  navigate(routes.blog.foodPublish)
}

onShow(() => {
  loadMeta()
  loadWants()
  if (tab.value === 'feed') loadFeed(1)
  else loadSpots()
})
</script>

<template>
  <view class="ah-page food">
    <view class="food__head">
      <view>
        <text class="ah-title">食记</text>
        <text class="ah-subtitle">吃过的都算数</text>
      </view>
      <view class="food__head-actions">
        <text class="food__link" @tap="navigate(routes.blog.foodMap)">地图</text>
        <text class="food__link" @tap="navigate(routes.blog.foodMine)">我的</text>
        <text class="food__link" @tap="navigate(routes.blog.foodAlbum)">相册</text>
        <AppButton label="记一笔" size="small" @tap="openPublish" />
      </view>
    </view>

    <view v-if="stats" class="stats">
      <view class="stat">
        <text class="stat__value">{{ stats.spotCount }}</text>
        <text class="stat__label">店铺</text>
      </view>
      <view class="stat">
        <text class="stat__value stat__value--good">{{ stats.goodCount }}</text>
        <text class="stat__label">推荐</text>
      </view>
      <view class="stat">
        <text class="stat__value stat__value--bad">{{ stats.badCount }}</text>
        <text class="stat__label">踩雷</text>
      </view>
      <view class="stat">
        <text class="stat__value">{{ stats.wantCount }}</text>
        <text class="stat__label">想去</text>
      </view>
    </view>

    <view class="tabs">
      <text class="tab" :class="{ 'tab--on': tab === 'feed' }" @tap="switchTab('feed')">广场</text>
      <text class="tab" :class="{ 'tab--on': tab === 'spots' }" @tap="switchTab('spots')">店铺</text>
    </view>

    <scroll-view class="cities" scroll-x :show-scrollbar="false">
      <view class="cities__inner">
        <text class="chip" :class="{ 'chip--on': city === '' }" @tap="pickCity('')">全部城市</text>
        <text
          v-for="item in cities"
          :key="item.city"
          class="chip"
          :class="{ 'chip--on': city === item.city }"
          @tap="pickCity(item.city)"
        >
          {{ item.city }} {{ item.count }}
        </text>
      </view>
    </scroll-view>

    <template v-if="tab === 'feed'">
      <view class="filters">
        <view class="filter-group">
          <text class="filter" :class="{ 'filter--on': verdict === 'all' }" @tap="pickVerdict('all')">全部</text>
          <text class="filter" :class="{ 'filter--on': verdict === 'good' }" @tap="pickVerdict('good')">推荐</text>
          <text class="filter" :class="{ 'filter--on': verdict === 'bad' }" @tap="pickVerdict('bad')">踩雷</text>
        </view>
        <view class="filter-group">
          <text class="filter" :class="{ 'filter--on': sort === 'latest' }" @tap="pickSort('latest')">最新</text>
          <text class="filter" :class="{ 'filter--on': sort === 'hot' }" @tap="pickSort('hot')">最热</text>
        </view>
      </view>

      <AppLoading v-if="loading" text="食记加载中…" />
      <AppError v-else-if="error" :message="error" @retry="loadFeed(1)" />
      <AppEmpty v-else-if="!feed.length" text="这个筛选下还没有食记" />

      <view v-else class="feed">
        <view v-for="item in feed" :key="item.id" class="card" @tap="openDetail(item.id)">
          <view v-if="item.media.length" class="card__media">
            <image
              v-if="item.media[0].type === 'image'"
              class="card__image"
              :src="item.media[0].url"
              mode="aspectFill"
            />
            <video v-else class="card__image" :src="item.media[0].url" :controls="false" object-fit="cover" />
            <text v-if="item.media.length > 1" class="card__count">{{ item.media.length }} 张</text>
            <text class="card__verdict" :class="`card__verdict--${item.verdict}`">{{ verdictLabel(item.verdict) }}</text>
          </view>
          <view class="card__body">
            <view class="card__row">
              <text class="card__name">{{ item.spot.name }}</text>
              <text v-if="item.rating" class="card__rating">{{ '★'.repeat(item.rating) }}</text>
            </view>
            <text class="card__meta">
              {{ item.spot.city }}{{ item.spot.category ? ` · ${item.spot.category}` : '' }}{{ priceText(item.spot.pricePerPerson) ? ` · ${priceText(item.spot.pricePerPerson)}` : '' }}
            </text>
            <text v-if="item.content" class="card__content ah-clamp-2">{{ item.content }}</text>
            <view class="card__foot">
              <text>{{ item.authorName }}</text>
              <text>· {{ formatRelative(item.createdAt) }}</text>
              <text>· {{ formatCount(item.viewCount) }} 次浏览</text>
            </view>
            <view class="card__actions">
              <text
                class="card__action"
                :class="{ 'card__action--on': item.liked }"
                @tap.stop="toggleLike(item)"
              >{{ item.liked ? '♥' : '♡' }} 点赞 {{ formatCount(item.likeCount) }}</text>
              <text
                class="card__action"
                :class="{ 'card__action--on': item.wanted }"
                @tap.stop="toggleWant(item)"
              >{{ item.wanted ? '★' : '☆' }} 想去 {{ formatCount(item.wantCount) }}</text>
            </view>
          </view>
        </view>

        <AppButton
          v-if="feed.length < total"
          label="加载更多"
          type="ghost"
          block
          :loading="loadingMore"
          @tap="loadFeed(page + 1)"
        />
      </view>
    </template>

    <template v-else>
      <view class="spot-search">
        <input
          v-model="spotKeyword"
          class="spot-search__input"
          type="text"
          confirm-type="search"
          placeholder="搜索店名或关键词"
          placeholder-class="spot-search__placeholder"
          @confirm="loadSpots()"
        />
        <text class="spot-search__btn" @tap="loadSpots()">搜索</text>
      </view>

      <AppLoading v-if="loading" text="店铺加载中…" />
      <AppError v-else-if="error" :message="error" @retry="loadSpots" />
      <AppEmpty v-else-if="!spots.length" text="还没有店铺记录" />

      <view v-else class="spot-list">
        <view v-for="item in spots" :key="item.id" class="spot" @tap="openSpot(item)">
          <image v-if="item.coverUrl && item.coverType === 'image'" class="spot__cover" :src="item.coverUrl" mode="aspectFill" />
          <view v-else class="spot__cover spot__cover--empty">
            <text>◍</text>
          </view>
          <view class="spot__body">
            <text class="spot__name">{{ item.name }}</text>
            <text class="spot__meta">{{ item.city }}{{ item.category ? ` · ${item.category}` : '' }}{{ priceText(item.pricePerPerson) ? ` · ${priceText(item.pricePerPerson)}` : '' }}</text>
            <view class="spot__stats">
              <text class="spot__good">推荐 {{ item.goodCount }}</text>
              <text class="spot__bad">踩雷 {{ item.badCount }}</text>
              <text v-if="item.avgRating">· {{ item.avgRating.toFixed(1) }} 分</text>
            </view>
          </view>
          <text class="spot__arrow">›</text>
        </view>
      </view>
    </template>
  </view>
</template>

<style scoped lang="scss">
.food {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.food__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-bottom: 12px;
}

.food__head-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.food__link {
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
  margin-bottom: 10px;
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

.cities {
  margin-bottom: 10px;
  white-space: nowrap;
}

.cities__inner {
  display: flex;
  gap: 8px;
}

.chip {
  padding: 5px 12px;
  border-radius: 999px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  color: var(--ah-ink-2);
  font-size: 12px;
}

.chip--on {
  background: var(--ah-brand-soft);
  border-color: transparent;
  color: var(--ah-brand);
}

.filters {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.filter-group {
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

.feed,
.spot-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.card {
  overflow: hidden;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.card__media {
  position: relative;
}

.card__image {
  width: 100%;
  height: 170px;
  display: block;
}

.card__count {
  position: absolute;
  right: 10px;
  top: 10px;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(0, 0, 0, 0.5);
  color: #fff;
  font-size: 11px;
}

.card__verdict {
  position: absolute;
  left: 10px;
  bottom: 10px;
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 11px;
  color: #fff;
}

.card__verdict--good {
  background: rgba(24, 160, 88, 0.9);
}

.card__verdict--bad {
  background: rgba(229, 72, 77, 0.9);
}

.card__body {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 12px;
}

.card__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.card__name {
  font-size: 15px;
  font-weight: 600;
}

.card__rating {
  font-size: 11px;
  color: #f5a623;
}

.card__meta {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.card__content {
  font-size: 13px;
  line-height: 1.6;
  color: var(--ah-ink-2);
}

.card__foot {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  font-size: 11px;
  color: var(--ah-ink-3);
}

.card__actions {
  display: flex;
  gap: 16px;
  padding-top: 6px;
  border-top: 1px solid var(--ah-line);
  margin-top: 4px;
}

.card__action {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.card__action--on {
  color: var(--ah-brand);
}

.spot-search {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 38px;
  padding: 0 12px;
  margin-bottom: 12px;
  border-radius: 10px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.spot-search__input {
  flex: 1;
  height: 100%;
  font-size: 13px;
}

.spot-search__placeholder {
  color: var(--ah-ink-3);
}

.spot-search__btn {
  font-size: 12px;
  color: var(--ah-brand);
}

.spot {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.spot__cover {
  width: 64px;
  height: 64px;
  border-radius: 10px;
  flex-shrink: 0;
}

.spot__cover--empty {
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--ah-fill);
  color: var(--ah-brand);
  font-size: 22px;
}

.spot__body {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.spot__name {
  font-size: 14px;
  font-weight: 600;
}

.spot__meta {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.spot__stats {
  display: flex;
  gap: 8px;
  font-size: 11px;
  color: var(--ah-ink-3);
}

.spot__good {
  color: var(--ah-success);
}

.spot__bad {
  color: var(--ah-danger);
}

.spot__arrow {
  color: var(--ah-ink-3);
}
</style>
