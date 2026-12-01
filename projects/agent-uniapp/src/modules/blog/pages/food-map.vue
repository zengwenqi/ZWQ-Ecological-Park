<script setup lang="ts">
import { computed, ref } from 'vue'
import { onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppEmpty from '@/core/ui/AppEmpty.vue'
import AppError from '@/core/ui/AppError.vue'
import { errorText } from '@/core/http/client'
import { formatCount } from '@/core/format'
import { navigate, routes } from '@/core/routes'
import { foodCities, foodSpots, priceText, type FoodCity, type FoodSpotSummary } from '../api'

const cities = ref<FoodCity[]>([])
const spots = ref<FoodSpotSummary[]>([])
const city = ref('')
const keyword = ref('')
const loading = ref(true)
const error = ref('')

/** 有经纬度的按城市聚合，没有坐标的单独列出，避免地图信息被“吞掉” */
const groups = computed(() => {
  const map = new Map<string, FoodSpotSummary[]>()
  spots.value.forEach((spot) => {
    const key = spot.city || '其他城市'
    if (!map.has(key)) map.set(key, [])
    map.get(key)!.push(spot)
  })
  return Array.from(map.entries()).map(([label, list]) => ({ label, list }))
})

const locatedCount = computed(() => spots.value.filter((spot) => spot.latitude && spot.longitude).length)

async function load() {
  loading.value = true
  error.value = ''
  try {
    if (!cities.value.length) cities.value = (await foodCities().catch(() => [])) || []
    spots.value = await foodSpots(city.value || undefined, keyword.value.trim() || undefined)
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

function pickCity(value: string) {
  city.value = city.value === value ? '' : value
  load()
}

function openSpot(id: string) {
  navigate(`${routes.blog.foodSpot}?id=${encodeURIComponent(id)}`)
}

/** 有坐标走系统地图导航，没有坐标就复制地址 */
function navigateTo(spot: FoodSpotSummary) {
  if (spot.latitude && spot.longitude) {
    // H5 没有内置地图组件（需配 key），直接跳高德网页版；App/小程序走系统地图
    if (typeof window !== 'undefined') {
      const url = `https://uri.amap.com/marker?position=${spot.longitude},${spot.latitude}&name=${encodeURIComponent(spot.name)}&src=agenthub&coordinate=gaode&callnative=1`
      const opened = window.open(url, '_blank')
      if (!opened) window.location.href = url
      return
    }
    uni.openLocation({
      latitude: spot.latitude,
      longitude: spot.longitude,
      name: spot.name,
      address: spot.address || spot.city,
      fail: () => uni.showToast({ title: '无法打开地图', icon: 'none' }),
    })
    return
  }
  const text = spot.address || `${spot.city} ${spot.name}`
  uni.setClipboardData({
    data: text,
    success: () => uni.showToast({ title: '地址已复制', icon: 'none' }),
  })
}

onShow(() => {
  load()
})
</script>

<template>
  <view class="ah-page map">
    <view class="map__head">
      <view>
        <text class="ah-title">味觉地图</text>
        <text class="ah-subtitle">{{ spots.length }} 家店 · {{ locatedCount }} 家有坐标</text>
      </view>
      <text class="map__back" @tap="navigate(routes.blog.food)">食记广场</text>
    </view>

    <view class="search">
      <input
        v-model="keyword"
        class="search__input"
        type="text"
        confirm-type="search"
        placeholder="搜索店名、地址或关键词"
        placeholder-class="search__placeholder"
        @confirm="load()"
      />
      <text class="search__btn" @tap="load()">搜索</text>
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
        >{{ item.city }} {{ item.count }}</text>
      </view>
    </scroll-view>

    <AppLoading v-if="loading" text="地图数据加载中…" />
    <AppError v-else-if="error" :message="error" @retry="load" />
    <AppEmpty v-else-if="!spots.length" text="这个筛选下还没有店铺" />

    <view v-else class="groups">
      <view v-for="group in groups" :key="group.label" class="group">
        <view class="group__head">
          <text class="group__title">{{ group.label }}</text>
          <text class="group__count">{{ group.list.length }} 家</text>
        </view>
        <view class="list">
          <view v-for="spot in group.list" :key="spot.id" class="spot" @tap="openSpot(spot.id)">
            <image v-if="spot.coverUrl && spot.coverType === 'image'" class="spot__cover" :src="spot.coverUrl" mode="aspectFill" />
            <view v-else class="spot__cover spot__cover--empty"><text>◍</text></view>
            <view class="spot__body">
              <text class="spot__name">{{ spot.name }}</text>
              <text class="spot__address ah-ellipsis">
                {{ spot.address || spot.city }}{{ priceText(spot.pricePerPerson) ? ` · ${priceText(spot.pricePerPerson)}` : '' }}
              </text>
              <view class="spot__meta">
                <text class="spot__good">推荐 {{ formatCount(spot.goodCount) }}</text>
                <text class="spot__bad">踩雷 {{ formatCount(spot.badCount) }}</text>
                <text v-if="spot.avgRating">· {{ spot.avgRating.toFixed(1) }} 分</text>
                <text v-if="!spot.latitude || !spot.longitude" class="spot__noloc">未定位</text>
              </view>
            </view>
            <text class="spot__go" @tap.stop="navigateTo(spot)">导航</text>
          </view>
        </view>
      </view>
    </view>
  </view>
</template>

<style scoped lang="scss">
.map {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.map__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-bottom: 12px;
}

.map__back {
  font-size: 12px;
  color: var(--ah-brand);
}

.search {
  display: flex;
  align-items: center;
  gap: 10px;
  height: 40px;
  padding: 0 12px;
  margin-bottom: 10px;
  border-radius: 12px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.search__input {
  flex: 1;
  height: 100%;
  font-size: 13px;
}

.search__placeholder {
  color: var(--ah-ink-3);
}

.search__btn {
  font-size: 12px;
  color: var(--ah-brand);
}

.cities {
  margin-bottom: 12px;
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

.group__title {
  font-size: 14px;
  font-weight: 600;
}

.group__count {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.spot {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.spot__cover {
  width: 56px;
  height: 56px;
  border-radius: 10px;
  flex-shrink: 0;
}

.spot__cover--empty {
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--ah-fill);
  color: var(--ah-brand);
  font-size: 20px;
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

.spot__address {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.spot__meta {
  display: flex;
  flex-wrap: wrap;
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

.spot__noloc {
  color: #d68a17;
}

.spot__go {
  padding: 5px 12px;
  border-radius: 999px;
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
  font-size: 12px;
}
</style>
