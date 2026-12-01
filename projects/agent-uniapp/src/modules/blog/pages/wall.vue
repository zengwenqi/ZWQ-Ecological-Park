<script setup lang="ts">
import { computed, ref } from 'vue'
import { onHide, onShow, onUnload } from '@dcloudio/uni-app'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { formatRelative } from '@/core/format'
import { createStorage } from '@/core/storage'
import { blogAuth } from '../store'
import { checkin, checkinState, listBarrage, sendBarrage, type Barrage, type CheckinState } from '../api'

type Identity = 'anonymous' | 'account' | 'custom'

interface Shot {
  uid: number
  nickname: string
  content: string
  color: string
  top: number
  duration: number
}

/** 弹幕舞台参数：5 条轨道铺在留言板内 */
const LANES = 5
const LANE_H = 42
/** 弹幕匀速移动速度（px/s），越长越快到对岸，避免同轨叠字 */
const SPEED = 92
/** 同轨上一条弹幕完全进场后再留出的安全间距（ms） */
const LANE_GAP = 600

const barrages = ref<Barrage[]>([])
const shots = ref<Shot[]>([])
const stageWidth = ref(0)
const state = ref<CheckinState | null>(null)
const loading = ref(true)
const error = ref('')
const sending = ref(false)
const checking = ref(false)
const content = ref('')
const profile = createStorage('blog-comment')
const nickname = ref(profile.get<string>('nickname') || '')
const identity = ref<Identity>((profile.get<string>('identity') as Identity) || (nickname.value ? 'custom' : 'anonymous'))
let timer: ReturnType<typeof setInterval> | null = null
let spawnTimer: ReturnType<typeof setInterval> | null = null
let cursor = 0
let laneCursor = 0
let uid = 0
/** 每条轨道上一条弹幕“完全进场”的时间点，用于避免同轨撞车 */
let laneBusyUntil: number[] = []

const accountName = computed(() => blogAuth.user?.nickname || blogAuth.user?.username || '')

/** 实际提交用的昵称：匿名留空由后端补默认值 */
const effectiveName = computed(() => {
  if (identity.value === 'anonymous') return ''
  if (identity.value === 'account') return accountName.value
  return nickname.value.trim()
})

const checkedToday = computed(() => !!state.value?.checkedToday)

function pickIdentity(next: Identity) {
  if (next === 'account' && !accountName.value) {
    uni.showToast({ title: '请先登录博客账号', icon: 'none' })
    return
  }
  identity.value = next
  profile.set('identity', next)
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [list, checkinResult] = await Promise.all([listBarrage(60), checkinState()])
    barrages.value = list || []
    state.value = checkinResult
    if (barrages.value.length && !spawnTimer) {
      measureStage()
      startShots()
    }
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}

/** 量取舞台宽度，弹幕按真实宽度飞出，避免用 100vw 导致飞出距离不准 */
function measureStage() {
  const query = uni.createSelectorQuery()
  query.select('.board__stage').boundingClientRect()
  query.exec((res) => {
    const rect = res?.[0] as { width: number } | null
    stageWidth.value = rect?.width ? Math.round(rect.width) : 0
  })
}

/** 估算气泡宽度：头像 + 昵称 + 文本，用于定速和轨道避让 */
function estimateWidth(nickname: string, text: string) {
  const nameWidth = nickname ? Math.min(76, nickname.length * 11 + 6) : 0
  return Math.min(320, 20 + 6 + nameWidth + text.length * 12.5 + 20)
}

/** 弹幕：从右向左匀速循环飘过，与网页端 MessageWall 的滑动效果一致 */
function pushShot() {
  if (!barrages.value.length) return
  const now = Date.now()
  let lane = -1
  for (let i = 0; i < LANES; i += 1) {
    const index = (laneCursor + i) % LANES
    if ((laneBusyUntil[index] || 0) <= now) {
      lane = index
      break
    }
  }
  // 所有轨道都在进场中，这一轮先不发，等下一次 tick
  if (lane === -1) return
  laneCursor = (lane + 1) % LANES

  const msg = barrages.value[cursor % barrages.value.length]
  cursor += 1
  uid += 1
  const nickname = msg.nickname || ''
  const text = msg.content || ''
  const width = estimateWidth(nickname, text)
  const stage = stageWidth.value || 375
  const duration = Math.min(18, Math.max(6, (stage + width) / SPEED))
  laneBusyUntil[lane] = now + (width / SPEED) * 1000 + LANE_GAP
  shots.value.push({
    uid,
    nickname,
    content: text,
    color: msg.color || '#dbe4ff',
    top: 12 + lane * LANE_H,
    duration: Number(duration.toFixed(2)),
  })
  if (shots.value.length > 18) shots.value.shift()
}

function removeShot(target: number) {
  shots.value = shots.value.filter((shot) => shot.uid !== target)
}

function startShots() {
  stopShots()
  pushShot()
  spawnTimer = setInterval(pushShot, 1100)
}

function stopShots() {
  if (spawnTimer) clearInterval(spawnTimer)
  spawnTimer = null
  laneBusyUntil = []
  shots.value = []
}

/** 定时静默刷新弹幕，模拟网页端的实时感 */
async function refreshBarrage() {
  try {
    barrages.value = (await listBarrage(60)) || []
  } catch {
    /* 静默失败，等下一轮 */
  }
}

async function send() {
  const text = content.value.trim()
  if (!text) {
    uni.showToast({ title: '写下想说的话', icon: 'none' })
    return
  }
  if (sending.value) return
  sending.value = true
  try {
    await sendBarrage({ nickname: effectiveName.value || undefined, content: text })
    if (identity.value === 'custom') profile.set('nickname', nickname.value.trim())
    content.value = ''
    barrages.value = await listBarrage(60)
    uni.showToast({ title: '已上墙', icon: 'none' })
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    sending.value = false
  }
}

async function doCheckin() {
  if (checking.value || checkedToday.value) return
  checking.value = true
  try {
    state.value = await checkin(effectiveName.value || undefined)
    uni.showToast({ title: '打卡成功', icon: 'none' })
  } catch (err) {
    uni.showToast({ title: errorText(err), icon: 'none' })
  } finally {
    checking.value = false
  }
}

onShow(() => {
  load()
  setTimeout(measureStage, 60)
  if (timer) clearInterval(timer)
  timer = setInterval(refreshBarrage, 30000)
})

onHide(() => {
  if (timer) clearInterval(timer)
  timer = null
  stopShots()
})

onUnload(() => {
  if (timer) clearInterval(timer)
  timer = null
  stopShots()
})
</script>

<template>
  <view class="ah-page wall">
    <view class="wall__head">
      <view class="wall__head-main">
        <text class="ah-title">留言墙</text>
        <text class="ah-subtitle">说点什么，让它飘起来</text>
      </view>
      <text class="wall__refresh" @tap="load">刷新</text>
    </view>

    <view class="board">
      <view class="board__glow" />
      <view class="board__stage" :style="{ '--stage-w': (stageWidth || 375) + 'px' }">
        <view
          v-for="shot in shots"
          :key="shot.uid"
          class="shot"
          :style="{ top: shot.top + 'px', animationDuration: shot.duration + 's', borderColor: shot.color }"
          @animationend="removeShot(shot.uid)"
        >
          <text class="shot__avatar">{{ (shot.nickname || '匿').slice(0, 1).toUpperCase() }}</text>
          <text v-if="shot.nickname" class="shot__name">{{ shot.nickname }}</text>
          <text class="shot__text">{{ shot.content }}</text>
        </view>
        <text v-if="loading" class="board__state">留言加载中…</text>
        <text v-else-if="error" class="board__state" @tap="load">{{ error }}</text>
        <text v-else-if="!barrages.length" class="board__state">墙上还空着，占个位置吧</text>
      </view>
    </view>

    <view v-if="barrages.length" class="latest">
      <view class="ah-between">
        <text class="ah-section-title">最新留言</text>
        <text class="wall__count">{{ barrages.length }} 条</text>
      </view>
      <view class="latest__list">
        <view v-for="item in barrages.slice(0, 10)" :key="item.id" class="latest__item">
          <view class="latest__head">
            <text class="latest__name">{{ item.nickname }}</text>
            <text class="latest__time">{{ formatRelative(item.createdAt) }}</text>
          </view>
          <text class="latest__text">{{ item.content }}</text>
        </view>
      </view>
    </view>

    <view class="compose">
      <view class="compose__identity">
        <text
          class="compose__chip"
          :class="{ 'compose__chip--on': identity === 'anonymous' }"
          @tap="pickIdentity('anonymous')"
        >匿名</text>
        <text
          class="compose__chip"
          :class="{ 'compose__chip--on': identity === 'account' }"
          @tap="pickIdentity('account')"
        >{{ accountName ? accountName : '账号名（未登录）' }}</text>
        <text
          class="compose__chip"
          :class="{ 'compose__chip--on': identity === 'custom' }"
          @tap="pickIdentity('custom')"
        >自定义昵称</text>
      </view>
      <input
        v-if="identity === 'custom'"
        v-model="nickname"
        class="compose__nickname"
        type="text"
        maxlength="20"
        placeholder="昵称（选填）"
        placeholder-class="compose__placeholder"
      />
      <textarea
        v-model="content"
        class="compose__text"
        maxlength="60"
        placeholder="一句话留言（最多 60 字）"
        placeholder-class="compose__placeholder"
        :show-confirm-bar="false"
      />
      <view class="compose__foot">
        <text class="compose__count">{{ content.length }}/60</text>
        <AppButton label="发上墙" size="small" :loading="sending" @tap="send" />
      </view>
    </view>

    <view class="checkin">
      <view class="checkin__stats">
        <view class="checkin__stat">
          <text class="checkin__value">{{ state?.todayCount ?? 0 }}</text>
          <text class="checkin__label">今日打卡</text>
        </view>
        <view class="checkin__stat">
          <text class="checkin__value">{{ state?.totalCount ?? 0 }}</text>
          <text class="checkin__label">累计</text>
        </view>
        <view class="checkin__stat">
          <text class="checkin__value">{{ state?.streak ?? 0 }}</text>
          <text class="checkin__label">连续天数</text>
        </view>
      </view>
      <AppButton
        :label="checkedToday ? '今天已打卡' : '今日打卡'"
        block
        :disabled="checkedToday"
        :loading="checking"
        @tap="doCheckin"
      />
    </view>
  </view>
</template>

<style scoped lang="scss">
.wall {
  padding-bottom: calc(32px + var(--ah-safe-bottom));
}

.wall__head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  margin-bottom: 14px;
}

.wall__head-main {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}

.wall__refresh {
  font-size: 13px;
  color: var(--ah-brand);
}

.wall__count {
  font-size: 11px;
  color: var(--ah-ink-3);
}

.board {
  position: relative;
  height: 250px;
  border-radius: var(--ah-radius);
  background: linear-gradient(160deg, #1f2b4d, #2b3f73);
  overflow: hidden;
  margin-bottom: 14px;
}

.board__glow {
  position: absolute;
  top: -60px;
  right: -40px;
  width: 160px;
  height: 160px;
  border-radius: 50%;
  background: rgba(120, 160, 255, 0.28);
}

/* 弹幕舞台：从右向左滑过，和网页端一致的循环效果 */
.board__stage {
  position: absolute;
  inset: 0;
  overflow: hidden;
  -webkit-mask-image: linear-gradient(90deg, transparent 0, #000 26px);
  mask-image: linear-gradient(90deg, transparent 0, #000 26px);
}

.shot {
  position: absolute;
  left: 100%;
  display: flex;
  align-items: center;
  gap: 6px;
  /* left:100% 时自动宽度会被压成最小宽度，显式按内容撑开 */
  width: max-content;
  max-width: 82%;
  padding: 5px 12px 5px 5px;
  border-radius: 999px;
  border: 1px solid rgba(255, 255, 255, 0.6);
  background: rgba(255, 255, 255, 0.94);
  color: #111;
  font-size: 12px;
  line-height: 1.5;
  white-space: nowrap;
  box-shadow: 0 6px 16px rgba(0, 0, 0, 0.24);
  animation-name: danmaku-fly;
  animation-timing-function: linear;
  animation-fill-mode: forwards;
  will-change: transform;
}

@keyframes danmaku-fly {
  from {
    transform: translateX(0);
  }
  to {
    transform: translateX(calc(-100% - var(--stage-w, 375px)));
  }
}

.shot__avatar {
  width: 20px;
  height: 20px;
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: #111;
  color: #fff;
  font-size: 10px;
}

.shot__name {
  flex-shrink: 0;
  max-width: 76px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: rgba(0, 0, 0, 0.5);
  font-size: 10px;
}

.shot__text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.board__state {
  position: absolute;
  left: 0;
  right: 0;
  top: 50%;
  transform: translateY(-50%);
  text-align: center;
  font-size: 12px;
  color: rgba(255, 255, 255, 0.78);
}

.latest {
  margin-bottom: 14px;
}

.latest__list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.latest__item {
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.latest__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 3px;
}

.latest__name {
  font-size: 11px;
  color: var(--ah-ink-2);
}

.latest__time {
  font-size: 10px;
  color: var(--ah-ink-3);
}

.latest__text {
  font-size: 13px;
  line-height: 1.6;
  color: var(--ah-ink);
  word-break: break-word;
}

.compose {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 14px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  margin-bottom: 14px;
}

.compose__nickname {
  height: 34px;
  font-size: 13px;
  border-bottom: 1px solid var(--ah-line);
}

.compose__identity {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.compose__chip {
  padding: 4px 10px;
  border-radius: 999px;
  background: var(--ah-fill);
  font-size: 12px;
  color: var(--ah-ink-2);
}

.compose__chip--on {
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
}

.compose__text {
  width: 100%;
  height: 68px;
  font-size: 14px;
  line-height: 1.6;
}

.compose__placeholder {
  color: var(--ah-ink-3);
}

.compose__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.compose__count {
  font-size: 12px;
  color: var(--ah-ink-3);
}

.checkin {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 16px;
  border-radius: var(--ah-radius);
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
}

.checkin__stats {
  display: flex;
  justify-content: space-around;
}

.checkin__stat {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
}

.checkin__value {
  font-size: 20px;
  font-weight: 600;
  color: var(--ah-brand);
}

.checkin__label {
  font-size: 12px;
  color: var(--ah-ink-3);
}
</style>
