<script setup lang="ts">
import { computed, getCurrentInstance, onMounted, ref } from 'vue'
import { cycleMode, ensureDefaultTrack, modeText, next, player, prev, seek, timeText, togglePlay } from './player'

const props = withDefaults(
  defineProps<{
    /** 页面带吸底 tabBar 时置 true，播放条会抬到 tabBar 之上 */
    docked?: boolean
    /** 是否在文档流里占位，避免内容被播放条遮挡 */
    spacer?: boolean
  }>(),
  { docked: false, spacer: true },
)

const instance = getCurrentInstance()
const dragging = ref(false)

/** 收起状态由页面滚动统一驱动（onPageScroll → syncScroll），组件只消费 */
const collapsed = computed(() => player.collapsed)

onMounted(() => {
  player.collapsed = false
  ensureDefaultTrack()
})

function expand() {
  player.collapsed = false
}

const percent = computed(() => {
  if (!player.duration) return 0
  return Math.min(100, (player.progress / player.duration) * 100)
})

const spaceHeight = computed(() => (props.docked ? '82px' : 'calc(82px + var(--ah-safe-bottom))'))

let barRect: { left: number; width: number } | null = null

function measureBar(done: (rect: { left: number; width: number } | null) => void) {
  const query = uni.createSelectorQuery().in(instance?.proxy as never)
  query
    .select('.dock__bar')
    .boundingClientRect()
    .exec((res) => {
      const rect = (res?.[0] || null) as { left: number; width: number } | null
      done(rect && rect.width ? { left: rect.left, width: rect.width } : null)
    })
}

function touchX(event: { touches?: Array<{ clientX: number }>; changedTouches?: Array<{ clientX: number }> }) {
  const touch = event?.touches?.[0] || event?.changedTouches?.[0]
  return typeof touch?.clientX === 'number' ? touch.clientX : null
}

function applySeek(clientX: number) {
  if (!barRect || !player.duration) return
  const ratio = Math.min(1, Math.max(0, (clientX - barRect.left) / barRect.width))
  player.progress = ratio * player.duration
  seek(ratio * player.duration)
}

function onBarStart(event: { touches?: Array<{ clientX: number }>; changedTouches?: Array<{ clientX: number }> }) {
  dragging.value = true
  const x = touchX(event)
  if (x == null) return
  measureBar((rect) => {
    barRect = rect
    applySeek(x)
  })
}

function onBarMove(event: { touches?: Array<{ clientX: number }>; changedTouches?: Array<{ clientX: number }> }) {
  if (!dragging.value) return
  const x = touchX(event)
  if (x != null) applySeek(x)
}

function onBarEnd() {
  dragging.value = false
}

/** H5 桌面端：鼠标按住也可拖动进度条 */
function onBarMouseDown(event: MouseEvent) {
  dragging.value = true
  measureBar((rect) => {
    barRect = rect
    applySeek(event.clientX)
  })
  const move = (e: MouseEvent) => {
    if (dragging.value) applySeek(e.clientX)
  }
  const up = () => {
    dragging.value = false
    window.removeEventListener('mousemove', move)
    window.removeEventListener('mouseup', up)
  }
  window.addEventListener('mousemove', move)
  window.addEventListener('mouseup', up)
}
</script>

<template>
  <view v-if="player.track" class="dock" :class="{ 'dock--docked': props.docked, 'dock--collapsed': collapsed }">
    <view class="dock__card" @tap="expand">
      <view class="dock__body">
        <view class="dock__cover" :class="{ 'dock__cover--spin': player.playing }">
          <image v-if="player.track.coverUrl" class="dock__cover-img" :src="player.track.coverUrl" mode="aspectFill" />
          <text v-else class="dock__cover-note">♪</text>
        </view>

        <view class="dock__meta">
          <text class="dock__title">{{ player.track.title }}</text>
          <text class="dock__sub">
            {{ player.track.artist }}
            <text class="dock__time"> · {{ timeText(player.progress) }} / {{ timeText(player.duration) }}</text>
          </text>
        </view>

        <view class="dock__controls">
          <view class="dock__mode" @tap="cycleMode()">{{ modeText(player.mode) }}</view>
          <view class="dock__btn" @tap="prev">
            <view class="ico ico-prev" />
          </view>
          <view class="dock__btn dock__btn--main" @tap="togglePlay">
            <view :class="player.playing ? 'ico ico-pause' : 'ico ico-play'" />
          </view>
          <view class="dock__btn" @tap="next">
            <view class="ico ico-next" />
          </view>
        </view>
      </view>

      <view
        class="dock__bar"
        :class="{ 'dock__bar--drag': dragging }"
        @touchstart="onBarStart"
        @touchmove.stop.prevent="onBarMove"
        @touchend="onBarEnd"
        @touchcancel="onBarEnd"
        @mousedown.stop="onBarMouseDown"
      >
        <view class="dock__bar-track">
          <view class="dock__bar-fill" :style="{ width: percent + '%' }" />
          <view v-if="player.duration" class="dock__bar-dot" :style="{ left: percent + '%' }" />
        </view>
      </view>
    </view>

    <view
      v-if="collapsed"
      class="dock__peek"
      :class="{ 'dock__peek--docked': props.docked }"
      @tap.stop="expand"
    >
      <view class="dock__peek-cover">
        <image v-if="player.track.coverUrl" class="dock__cover-img" :src="player.track.coverUrl" mode="aspectFill" />
        <text v-else class="dock__peek-note">♪</text>
      </view>
      <text class="dock__peek-title">{{ player.track.title }}</text>
      <view class="dock__peek-btn" @tap.stop="togglePlay">
        <view :class="player.playing ? 'ico ico-pause ico--sm' : 'ico ico-play ico--sm'" />
      </view>
    </view>

    <view v-if="props.spacer" class="dock__space" :style="{ height: spaceHeight }" />
  </view>
</template>

<style scoped lang="scss">
.dock__card {
  position: fixed;
  left: 10px;
  right: 10px;
  bottom: calc(10px + var(--ah-safe-bottom));
  z-index: 45;
  overflow: hidden;
  border-radius: 18px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  box-shadow:
    0 14px 34px rgba(15, 20, 35, 0.18),
    0 2px 6px rgba(15, 20, 35, 0.06);
  transition: transform 280ms cubic-bezier(0.25, 1, 0.5, 1);
}

.dock--docked .dock__card {
  bottom: calc(66px + var(--ah-safe-bottom));
}

/* 向下滚动时收起成一条，只露一角 */
.dock--collapsed .dock__card {
  transform: translateY(calc(100% + 80px));
  opacity: 0;
  pointer-events: none;
}

.dock__peek {
  position: fixed;
  left: 10px;
  right: 10px;
  bottom: calc(10px + var(--ah-safe-bottom));
  z-index: 45;
  height: 34px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 8px;
  border-radius: 12px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  box-shadow: 0 8px 20px rgba(15, 20, 35, 0.14);
}

.dock__peek--docked {
  bottom: calc(58px + var(--ah-safe-bottom));
}

.dock__peek-cover {
  width: 22px;
  height: 22px;
  flex-shrink: 0;
  border-radius: 50%;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(150deg, var(--ah-brand), #8aa5ff);
}

.dock__peek-note {
  color: #fff;
  font-size: 11px;
}

.dock__peek-title {
  flex: 1;
  min-width: 0;
  font-size: 11px;
  color: var(--ah-ink-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dock__peek-btn {
  width: 24px;
  height: 24px;
  flex-shrink: 0;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--ah-brand);
}

.ico--sm.ico-play {
  border-width: 4px 0 4px 7px;
}

.ico--sm.ico-pause {
  width: 8px;
  height: 9px;
}

.dock__bar {
  position: relative;
  height: 26px;
  margin: -6px 14px 0;
  display: flex;
  align-items: center;
  z-index: 2;
  user-select: none;
  touch-action: none;
  cursor: pointer;
}

.dock__bar-track {
  position: relative;
  width: 100%;
  height: 4px;
  border-radius: 999px;
  background: var(--ah-line);
}

.dock__bar-fill {
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  border-radius: 999px;
  background: linear-gradient(90deg, var(--ah-brand), #8aa5ff);
}

.dock__bar-dot {
  position: absolute;
  top: 50%;
  width: 10px;
  height: 10px;
  margin-left: -5px;
  margin-top: -5px;
  border-radius: 50%;
  background: var(--ah-card);
  border: 2px solid var(--ah-brand);
  box-sizing: border-box;
  box-shadow: 0 1px 4px rgba(15, 20, 35, 0.25);
  transition:
    transform 140ms ease,
    box-shadow 140ms ease;
}

.dock__bar--drag .dock__bar-dot {
  transform: scale(1.4);
  box-shadow: 0 2px 8px rgba(59, 110, 245, 0.45);
}

.dock__body {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 10px 0 12px;
}

.dock__cover {
  width: 40px;
  height: 40px;
  flex-shrink: 0;
  border-radius: 50%;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(150deg, var(--ah-brand), #8aa5ff);
  box-shadow:
    inset 0 0 0 1px rgba(255, 255, 255, 0.28),
    0 3px 10px rgba(59, 110, 245, 0.25);
}

.dock__cover--spin {
  animation: dock-spin 9s linear infinite;
}

@keyframes dock-spin {
  to {
    transform: rotate(360deg);
  }
}

.dock__cover-img {
  width: 100%;
  height: 100%;
}

.dock__cover-note {
  color: #fff;
  font-size: 18px;
}

.dock__meta {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.dock__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--ah-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dock__sub {
  font-size: 10px;
  color: var(--ah-ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dock__time {
  color: var(--ah-ink-3);
  font-variant-numeric: tabular-nums;
}

.dock__controls {
  display: flex;
  align-items: center;
  gap: 1px;
  flex-shrink: 0;
}

.dock__mode {
  margin-right: 4px;
  padding: 2px 6px;
  border-radius: 999px;
  border: 1px solid var(--ah-line);
  background: var(--ah-fill);
  color: var(--ah-ink-3);
  font-size: 9px;
  line-height: 1.3;
}

.dock__btn {
  width: 30px;
  height: 30px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.dock__btn--main {
  width: 38px;
  height: 38px;
  margin: 0 2px;
  border-radius: 50%;
  background: var(--ah-brand);
  box-shadow: 0 4px 12px rgba(59, 110, 245, 0.35);
}

.ico {
  position: relative;
}

.ico-play {
  width: 0;
  height: 0;
  margin-left: 2px;
  border-style: solid;
  border-width: 6px 0 6px 10px;
  border-color: transparent transparent transparent #fff;
}

.ico-pause {
  width: 11px;
  height: 12px;
  display: flex;
  justify-content: space-between;
}

.ico-pause::before,
.ico-pause::after {
  content: '';
  width: 3.5px;
  height: 100%;
  border-radius: 1.5px;
  background: #fff;
}

.ico-prev,
.ico-next {
  width: 12px;
  height: 12px;
}

.ico-prev::before,
.ico-next::before {
  content: '';
  position: absolute;
  top: 0;
  width: 2px;
  height: 12px;
  border-radius: 1px;
  background: var(--ah-ink-2);
}

.ico-prev::before {
  left: 0;
}

.ico-next::before {
  right: 0;
}

.ico-prev::after,
.ico-next::after {
  content: '';
  position: absolute;
  top: 1px;
  width: 0;
  height: 0;
  border-style: solid;
  border-width: 5px 8px 5px 0;
}

.ico-prev::after {
  right: 0;
  border-color: transparent var(--ah-ink-2) transparent transparent;
}

.ico-next::after {
  left: 0;
  border-width: 5px 0 5px 8px;
  border-color: transparent transparent transparent var(--ah-ink-2);
}
</style>
