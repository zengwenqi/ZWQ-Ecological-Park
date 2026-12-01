<script setup lang="ts">
import { ref } from 'vue'
import { onLoad, onShow } from '@dcloudio/uni-app'
import AppLoading from '@/core/ui/AppLoading.vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { redirect, routes } from '@/core/routes'
import {
  FOOD_CATEGORIES,
  createFoodCheckin,
  foodDetail,
  updateFoodCheckin,
  uploadFoodMedia,
  type FoodCheckinPayload,
  type FoodMedia,
  type FoodVerdict,
  type FoodVisibility,
} from '../api'
import { ensureSession, hasSession, requireLogin } from '../store'

const ready = ref(false)
const loading = ref(false)
const saving = ref(false)
const error = ref('')

const checkinId = ref('')
const spotId = ref('')
const name = ref('')
const city = ref('')
const address = ref('')
const category = ref('')
const price = ref('')
const verdict = ref<FoodVerdict>('good')
const rating = ref(5)
const content = ref('')
const visibility = ref<FoodVisibility>('public')
const media = ref<FoodMedia[]>([])
const uploading = ref(false)
const latitude = ref<number | null>(null)
const longitude = ref<number | null>(null)

async function init() {
  const ok = await ensureSession()
  ready.value = true
  if (!ok) return
  if (checkinId.value) {
    loading.value = true
    try {
      const detail = await foodDetail(checkinId.value)
      spotId.value = detail.spot.id
      name.value = detail.spot.name
      city.value = detail.spot.city
      address.value = detail.spot.address
      category.value = detail.spot.category
      price.value = detail.spot.pricePerPerson ? String(detail.spot.pricePerPerson) : ''
      latitude.value = detail.spot.latitude
      longitude.value = detail.spot.longitude
      verdict.value = detail.verdict
      rating.value = detail.rating || 5
      content.value = detail.content
      visibility.value = detail.visibility
      media.value = [...detail.media]
    } catch (err) {
      error.value = errorText(err)
    } finally {
      loading.value = false
    }
  }
}

function pickLocation() {
  try {
    uni.chooseLocation({
      success: (res) => {
        if (res.name && !name.value) name.value = res.name
        if (res.address) address.value = res.address
        latitude.value = res.latitude ?? null
        longitude.value = res.longitude ?? null
      },
      fail: () => {
        uni.showToast({ title: '未选择位置，可手动填写地址', icon: 'none' })
      },
    })
  } catch {
    uni.showToast({ title: '当前端不支持选点，请手动填写地址', icon: 'none' })
  }
}

function chooseMedia() {
  const remain = 9 - media.value.length
  if (remain <= 0) return
  uni.chooseImage({
    count: remain,
    sizeType: ['compressed'],
    success: async (res) => {
      const paths = (res.tempFilePaths || []) as string[]
      await uploadFiles(paths, 'image')
    },
  })
}

function chooseVideo() {
  if (media.value.length >= 9) return
  uni.chooseVideo({
    sourceType: ['album', 'camera'],
    compressed: true,
    success: async (res) => {
      const path = (res as unknown as { tempFilePath?: string }).tempFilePath
      if (path) await uploadFiles([path], 'video')
    },
  })
}

async function uploadFiles(paths: string[], type: 'image' | 'video') {
  if (!(await ensureSession())) {
    requireLogin('请先登录后上传')
    return
  }
  uploading.value = true
  try {
    for (const path of paths) {
      const uploaded = await uploadFoodMedia(path)
      media.value = [...media.value, { type, url: uploaded.url }]
    }
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    uploading.value = false
  }
}

function removeMedia(index: number) {
  media.value = media.value.filter((_, i) => i !== index)
}

async function submit() {
  if (!ready.value) return
  if (!(await ensureSession())) {
    requireLogin('请先登录后发布')
    return
  }
  if (!name.value.trim()) {
    uni.showToast({ title: '填写店名', icon: 'none' })
    return
  }
  const priceValue = price.value.trim() ? Number(price.value.trim()) : null
  if (priceValue !== null && (Number.isNaN(priceValue) || priceValue < 0)) {
    uni.showToast({ title: '人均价格填写数字', icon: 'none' })
    return
  }
  const payload: FoodCheckinPayload = {
    spot: {
      id: spotId.value || undefined,
      name: name.value.trim(),
      address: address.value.trim() || undefined,
      city: city.value.trim() || undefined,
      latitude: latitude.value,
      longitude: longitude.value,
      category: category.value || undefined,
      pricePerPerson: priceValue,
    },
    verdict: verdict.value,
    rating: rating.value,
    content: content.value.trim(),
    media: media.value,
    visibility: visibility.value,
  }
  saving.value = true
  try {
    const result = checkinId.value
      ? await updateFoodCheckin(checkinId.value, payload)
      : await createFoodCheckin(payload)
    uni.showToast({ title: checkinId.value ? '已保存' : '已发布', icon: 'none' })
    setTimeout(() => {
      redirect(`${routes.blog.foodDetail}?id=${encodeURIComponent(result.id)}`)
    }, 400)
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    saving.value = false
  }
}

function goLogin() {
  requireLogin('请先登录')
}

onLoad((query) => {
  checkinId.value = (query?.id as string) || ''
  spotId.value = (query?.spotId as string) || ''
  name.value = (query?.name as string) || ''
  city.value = (query?.city as string) || ''
  address.value = (query?.address as string) || ''
  category.value = (query?.category as string) || ''
  price.value = (query?.price as string) || ''
})

onShow(() => {
  if (!ready.value) init()
})
</script>

<template>
  <view class="ah-page publish">
    <AppLoading v-if="!ready || loading" text="准备中…" />

    <view v-else-if="!hasSession()" class="login-tip">
      <text class="login-tip__title">登录后记录食记</text>
      <text class="login-tip__desc">推荐或踩雷，都值得留档</text>
      <AppButton label="去登录" @tap="goLogin" />
    </view>

    <template v-else>
      <view class="verdict">
        <view class="verdict__option" :class="{ 'verdict__option--good': verdict === 'good' }" @tap="verdict = 'good'">
          <text class="verdict__icon">◎</text>
          <text>推荐</text>
        </view>
        <view class="verdict__option" :class="{ 'verdict__option--bad': verdict === 'bad' }" @tap="verdict = 'bad'">
          <text class="verdict__icon">×</text>
          <text>踩雷</text>
        </view>
      </view>

      <view class="field">
        <text class="field__label">店名</text>
        <input v-model="name" class="field__input" type="text" maxlength="80" placeholder="店铺名称" placeholder-class="field__placeholder" />
      </view>

      <view class="field-row">
        <view class="field field--half">
          <text class="field__label">城市</text>
          <input v-model="city" class="field__input" type="text" maxlength="40" placeholder="城市" placeholder-class="field__placeholder" />
        </view>
        <view class="field field--half">
          <text class="field__label">人均</text>
          <input v-model="price" class="field__input" type="number" placeholder="价格" placeholder-class="field__placeholder" />
        </view>
      </view>

      <view class="field">
        <view class="field__head">
          <text class="field__label">地址</text>
          <text class="field__pick" @tap="pickLocation">选择位置</text>
        </view>
        <input v-model="address" class="field__input" type="text" maxlength="120" placeholder="详细地址（选填）" placeholder-class="field__placeholder" />
      </view>

      <view class="field">
        <text class="field__label">分类</text>
        <view class="chips">
          <text
            v-for="item in FOOD_CATEGORIES"
            :key="item"
            class="chip"
            :class="{ 'chip--on': category === item }"
            @tap="category = category === item ? '' : item"
          >
            {{ item }}
          </text>
        </view>
      </view>

      <view class="field">
        <text class="field__label">评分</text>
        <view class="rating">
          <text
            v-for="star in 5"
            :key="star"
            class="rating__star"
            :class="{ 'rating__star--on': star <= rating }"
            @tap="rating = star"
          >
            ★
          </text>
        </view>
      </view>

      <view class="field">
        <text class="field__label">感受</text>
        <textarea
          v-model="content"
          class="editor"
          maxlength="500"
          placeholder="味道、环境、服务…"
          placeholder-class="field__placeholder"
          :show-confirm-bar="false"
        />
      </view>

      <view class="field">
        <view class="field__head">
          <text class="field__label">图片 / 视频</text>
          <view class="field__actions">
            <text class="field__action" @tap="chooseMedia">{{ uploading ? '上传中…' : '选图片' }}</text>
            <text class="field__action" @tap="chooseVideo">选视频</text>
          </view>
        </view>
        <view v-if="media.length" class="media">
          <view v-for="(item, index) in media" :key="item.url" class="media__item">
            <image v-if="item.type === 'image'" class="media__image" :src="item.url" mode="aspectFill" />
            <video v-else class="media__image" :src="item.url" :controls="false" object-fit="cover" />
            <text class="media__remove" @tap="removeMedia(index)">×</text>
          </view>
        </view>
      </view>

      <view class="field field--row">
        <text class="field__label">可见性</text>
        <view class="chips">
          <text class="chip" :class="{ 'chip--on': visibility === 'public' }" @tap="visibility = 'public'">公开</text>
          <text class="chip" :class="{ 'chip--on': visibility === 'private' }" @tap="visibility = 'private'">仅自己</text>
        </view>
      </view>

      <AppButton :label="checkinId ? '保存修改' : '发布食记'" block :loading="saving || uploading" @tap="submit" />
    </template>
  </view>
</template>

<style scoped lang="scss">
.publish {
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

.verdict {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
  margin-bottom: 14px;
}

.verdict__option {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 52px;
  border-radius: 12px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 14px;
  color: var(--ah-ink-2);
}

.verdict__option--good {
  border-color: var(--ah-success);
  background: rgba(24, 160, 88, 0.08);
  color: var(--ah-success);
  font-weight: 600;
}

.verdict__option--bad {
  border-color: var(--ah-danger);
  background: rgba(229, 72, 77, 0.08);
  color: var(--ah-danger);
  font-weight: 600;
}

.verdict__icon {
  font-size: 16px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 14px;
}

.field-row {
  display: flex;
  gap: 10px;
}

.field--half {
  flex: 1;
}

.field--row {
  flex-direction: row;
  align-items: center;
  gap: 12px;
}

.field__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.field__actions {
  display: flex;
  gap: 12px;
}

.field__action {
  font-size: 12px;
  color: var(--ah-brand);
}

.field__label {
  font-size: 13px;
  font-weight: 600;
  color: var(--ah-ink-2);
}

.field__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.field__pick {
  font-size: 12px;
  color: var(--ah-brand);
}

.field__input {
  height: 42px;
  padding: 0 12px;
  border-radius: 10px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 14px;
}

.field__placeholder {
  color: var(--ah-ink-3);
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.chip {
  padding: 5px 12px;
  border-radius: 999px;
  background: var(--ah-fill);
  color: var(--ah-ink-2);
  font-size: 12px;
}

.chip--on {
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
}

.rating {
  display: flex;
  gap: 6px;
}

.rating__star {
  font-size: 22px;
  color: var(--ah-line);
}

.rating__star--on {
  color: #f5a623;
}

.editor {
  width: 100%;
  height: 110px;
  padding: 12px;
  border-radius: 10px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 14px;
  line-height: 1.6;
}

.media {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 6px;
}

.media__item {
  position: relative;
}

.media__image {
  width: 100%;
  height: 88px;
  border-radius: 8px;
  display: block;
  background: #000;
}

.media__remove {
  position: absolute;
  top: 4px;
  right: 6px;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-size: 13px;
  line-height: 20px;
  text-align: center;
}
</style>
