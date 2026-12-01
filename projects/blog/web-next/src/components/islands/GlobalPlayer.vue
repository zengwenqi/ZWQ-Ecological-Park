<script setup lang="ts">
import { computed, onMounted } from 'vue';
import {
  current,
  cycleRepeat,
  duration,
  expanded,
  failed,
  formatTime,
  index,
  loading,
  loadLibrary,
  muted,
  next,
  playing,
  position,
  prev,
  progress,
  queue,
  queueName,
  repeatMode,
  restore,
  seek,
  select,
  setVolume,
  shuffle,
  syncFromAudio,
  toggle,
  toggleMute,
  toggleShuffle,
  volume
} from '@/stores/player';

/**
 * 黑胶唱片风格的全局播放器。
 * 收起时是一条悬浮胶囊（唱片旋转 + 细进度线），展开后是完整播放面板：
 * 大唱片、可拖拽进度、随机/单曲循环、音量、播放队列，全部走玻璃拟态与柔动效。
 */
const cover = computed(() => current.value?.coverUrl || '');
const hasTrack = computed(() => queue.value.length > 0);
const progressMax = computed(() => (duration.value > 0 ? duration.value : 0));
const progressPct = computed(() => `${Math.min(100, Math.max(0, progress.value * 100))}%`);
const volumePct = computed(() => `${(muted.value ? 0 : volume.value) * 100}%`);

onMounted(() => {
  // 先恢复上次队列与进度（不自动播放），再拉取公开曲库
  restore();
  syncFromAudio();
  if (!queue.value.length) void loadLibrary();
});

function onSeek(event: Event) {
  seek(Number((event.target as HTMLInputElement).value));
}

function onVolume(event: Event) {
  setVolume(Number((event.target as HTMLInputElement).value));
}

function pick(index_: number) {
  select(index_, true);
}
</script>

<template>
  <div v-if="hasTrack || loading" class="player" :class="{ expanded }">
    <transition name="pop">
      <section v-if="expanded" class="panel">
        <i class="panel-shine" aria-hidden="true"></i>
        <div class="panel-body">
        <header class="panel-head">
          <span class="eyebrow">NOW PLAYING</span>
          <span class="source">{{ queueName }} · {{ queue.length }} 首</span>
        </header>

        <div class="stage">
          <div class="vinyl" :class="{ spin: playing }">
            <img v-if="cover" :src="cover" class="vinyl-cover" alt="" />
            <span v-else class="vinyl-cover vinyl-fallback">♪</span>
            <i class="vinyl-groove" aria-hidden="true"></i>
            <i class="vinyl-hole" aria-hidden="true"></i>
          </div>
          <div class="stage-meta">
            <p class="stage-title" :title="current?.title">{{ current?.title }}</p>
            <p class="stage-artist">{{ current?.artist }}</p>
            <p class="stage-note">全站连续播放 · 切页不中断</p>
          </div>
        </div>

        <div class="seek">
          <input
            type="range"
            min="0"
            :max="progressMax"
            step="0.1"
            :value="position"
            aria-label="播放进度"
            :disabled="!duration"
            class="range"
            :style="{ '--p': progressPct }"
            @input="onSeek"
          />
          <div class="times">
            <span>{{ formatTime(position) }}</span>
            <span>{{ formatTime(duration) }}</span>
          </div>
        </div>

        <div class="controls">
          <button
            type="button"
            class="ctrl mode"
            :class="{ on: shuffle }"
            :aria-pressed="shuffle"
            aria-label="随机播放"
            @click="toggleShuffle"
          >
            <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
              <path
                d="M16 3h5v5M4 20 21 3M21 16v5h-5M15 15l6 6M4 4l5 5"
                fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
              />
            </svg>
          </button>
          <button type="button" class="ctrl" aria-label="上一首" @click="prev">
            <svg viewBox="0 0 24 24" width="17" height="17" aria-hidden="true">
              <path d="M7 5h2.2v14H7zM20 5.6v12.8L10.2 12z" fill="currentColor" />
            </svg>
          </button>
          <button type="button" class="ctrl main" :aria-label="playing ? '暂停' : '播放'" @click="toggle">
            <transition name="morph" mode="out-in">
              <svg v-if="playing" key="pause" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                <path d="M7 5h3.6v14H7zM13.4 5H17v14h-3.6z" fill="currentColor" />
              </svg>
              <svg v-else key="play" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                <path d="M8 5.2v13.6L19 12z" fill="currentColor" />
              </svg>
            </transition>
          </button>
          <button type="button" class="ctrl" aria-label="下一首" @click="next()">
            <svg viewBox="0 0 24 24" width="17" height="17" aria-hidden="true">
              <path d="M14.8 5H17v14h-2.2zM4 5.6v12.8L13.8 12z" fill="currentColor" />
            </svg>
          </button>
          <button
            type="button"
            class="ctrl mode"
            :class="{ on: repeatMode === 'one' }"
            :aria-pressed="repeatMode === 'one'"
            :aria-label="repeatMode === 'one' ? '单曲循环' : '列表循环'"
            @click="cycleRepeat"
          >
            <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
              <path
                d="M17 2l4 4-4 4M3 11v-1a4 4 0 0 1 4-4h14M7 22l-4-4 4-4M21 13v1a4 4 0 0 1-4 4H3"
                fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"
              />
              <text v-if="repeatMode === 'one'" x="12" y="14.2" text-anchor="middle" font-size="8.5" font-weight="700" fill="currentColor" stroke="none">1</text>
            </svg>
          </button>
        </div>

        <div class="vol">
          <button type="button" class="vol-btn" :aria-label="muted ? '取消静音' : '静音'" @click="toggleMute">
            <svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
              <path d="M4 9.5v5h3.4L12 18.6V5.4L7.4 9.5H4z" fill="currentColor" />
              <template v-if="!muted && volume > 0">
                <path d="M15 9.2a4 4 0 0 1 0 5.6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
                <path v-if="volume > 0.55" d="M17.6 7a7.4 7.4 0 0 1 0 10" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              </template>
              <path v-else d="M15.5 9.5l5 5M20.5 9.5l-5 5" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
            </svg>
          </button>
          <input
            type="range"
            min="0"
            max="1"
            step="0.01"
            :value="muted ? 0 : volume"
            aria-label="音量"
            class="range volume"
            :style="{ '--p': volumePct }"
            @input="onVolume"
          />
        </div>

        <div class="queue-head">
          <span>播放队列</span>
          <span class="queue-count">{{ queue.length }}</span>
        </div>
        <ul class="queue">
          <li v-for="(track, i) in queue" :key="track.id">
            <button type="button" class="queue-row" :class="{ active: i === index }" @click="pick(i)">
              <span class="queue-cover">
                <img v-if="track.coverUrl" :src="track.coverUrl" alt="" loading="lazy" />
                <span v-else>♪</span>
              </span>
              <span class="queue-text">
                <span class="queue-title">{{ track.title }}</span>
                <span class="queue-artist">{{ track.artist }}</span>
              </span>
              <span v-if="i === index && playing" class="eq" aria-hidden="true"><i></i><i></i><i></i></span>
              <span v-else class="queue-no">{{ String(i + 1).padStart(2, '0') }}</span>
            </button>
          </li>
        </ul>

        <p v-if="failed" class="hint err">曲库暂时没有接通，稍后再试。</p>
        </div>
      </section>
    </transition>

    <div class="bar">
      <button type="button" class="disc" :aria-expanded="expanded" aria-label="展开播放器" @click="expanded = !expanded">
        <span class="disc-disc" :class="{ spin: playing }">
          <img v-if="cover" :src="cover" class="disc-img" alt="" />
          <span v-else class="disc-img disc-fallback">♪</span>
          <i class="disc-hole" aria-hidden="true"></i>
        </span>
      </button>

      <div class="meta">
        <p class="title" :title="current?.title">{{ current?.title ?? (loading ? '曲库加载中…' : '还没有曲目') }}</p>
        <p class="artist">{{ current?.artist ?? queueName }}</p>
      </div>

      <div class="quick">
        <button type="button" class="qbtn" :aria-label="playing ? '暂停' : '播放'" @click="toggle">
          <transition name="morph" mode="out-in">
            <svg v-if="playing" key="pause" viewBox="0 0 24 24" width="15" height="15" aria-hidden="true">
              <path d="M7 5h3.6v14H7zM13.4 5H17v14h-3.6z" fill="currentColor" />
            </svg>
            <svg v-else key="play" viewBox="0 0 24 24" width="15" height="15" aria-hidden="true">
              <path d="M8 5.2v13.6L19 12z" fill="currentColor" />
            </svg>
          </transition>
        </button>
        <button type="button" class="qbtn" aria-label="下一首" @click="next()">
          <svg viewBox="0 0 24 24" width="15" height="15" aria-hidden="true">
            <path d="M14.8 5H17v14h-2.2zM4 5.6v12.8L13.8 12z" fill="currentColor" />
          </svg>
        </button>
        <button type="button" class="qbtn chev" :aria-label="expanded ? '收起' : '展开'" @click="expanded = !expanded">
          <svg viewBox="0 0 24 24" width="14" height="14" aria-hidden="true" :class="{ flip: expanded }">
            <path d="M6 9.4 12 15l6-5.6" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" />
          </svg>
        </button>
      </div>

      <i class="mini" aria-hidden="true"><b :style="{ width: progressPct }"></b></i>
    </div>
  </div>
</template>

<style scoped>
.player {
  --p-bg-1: rgba(32, 32, 36, 0.88);
  --p-bg-2: rgba(14, 14, 17, 0.94);
  --p-ink: #ffffff;
  --p-dim: rgba(255, 255, 255, 0.6);
  --p-faint: rgba(255, 255, 255, 0.34);
  --p-line: rgba(255, 255, 255, 0.14);
  --p-accent: #ffd66b;
  position: fixed;
  right: 20px;
  bottom: 20px;
  z-index: 55;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 12px;
  font-family: var(--font-ui);
  color: var(--p-ink);
}

/* ---------- 悬浮胶囊 ---------- */
/* 组件本体不动：hover 只加深阴影，交互感交给周期扫过的斜光条 */
.bar {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 8px 9px;
  border-radius: var(--radius-full);
  background: linear-gradient(150deg, var(--p-bg-1), var(--p-bg-2));
  border: 1px solid var(--p-line);
  backdrop-filter: blur(18px) saturate(1.35);
  box-shadow:
    0 14px 38px rgba(0, 0, 0, 0.4),
    inset 0 1px 0 rgba(255, 255, 255, 0.09);
  transition: box-shadow 260ms var(--ease-out);
  overflow: hidden;
}

.bar:hover {
  box-shadow:
    0 18px 44px rgba(0, 0, 0, 0.46),
    inset 0 1px 0 rgba(255, 255, 255, 0.12);
}

/* 斜光条：从右往左轻轻扫过，像黑胶表面的一道反光 */
.bar::after,
.panel-shine {
  content: '';
  position: absolute;
  top: -55%;
  bottom: -55%;
  left: 0;
  width: 30%;
  border-radius: inherit;
  background: linear-gradient(
    100deg,
    rgba(255, 255, 255, 0) 8%,
    rgba(255, 255, 255, 0.05) 38%,
    rgba(255, 255, 255, 0.16) 52%,
    rgba(255, 255, 255, 0.05) 66%,
    rgba(255, 255, 255, 0) 92%
  );
  transform: translateX(460%) skewX(-16deg);
  animation: shine-sweep 6s ease-in-out infinite;
  pointer-events: none;
}

@keyframes shine-sweep {
  0% {
    transform: translateX(460%) skewX(-16deg);
    opacity: 0;
  }
  14% {
    opacity: 1;
  }
  40% {
    transform: translateX(-560%) skewX(-16deg);
    opacity: 0;
  }
  100% {
    transform: translateX(-560%) skewX(-16deg);
    opacity: 0;
  }
}

/* 胶囊底部细进度线：播放状态一眼可见 */
.mini {
  position: absolute;
  left: 14px;
  right: 14px;
  bottom: 3px;
  height: 2px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.12);
  overflow: hidden;
}

.mini b {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, rgba(255, 255, 255, 0.55), #ffffff);
  transition: width 400ms linear;
}

.disc {
  width: 42px;
  height: 42px;
  padding: 0;
  border: 0;
  background: transparent;
  cursor: pointer;
  flex: 0 0 auto;
}

.disc-disc {
  position: relative;
  display: block;
  width: 100%;
  height: 100%;
  border-radius: 50%;
  overflow: hidden;
  animation: disc-spin 22s linear infinite;
  animation-play-state: paused;
  box-shadow: 0 4px 14px rgba(0, 0, 0, 0.45);
}

.disc-disc.spin {
  animation-play-state: running;
}

.disc-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: grid;
  place-items: center;
}

.disc-fallback {
  background: conic-gradient(from 0deg, #2c2c30, #1a1a1e, #303036, #1a1a1e, #2c2c30);
  color: rgba(255, 255, 255, 0.85);
  font-size: 17px;
}

/* 唱片中心孔 */
.disc-hole {
  position: absolute;
  top: 50%;
  left: 50%;
  width: 9px;
  height: 9px;
  transform: translate(-50%, -50%);
  border-radius: 50%;
  background: #101012;
  box-shadow: 0 0 0 2px rgba(255, 255, 255, 0.28);
}

.meta {
  min-width: 0;
  max-width: 150px;
}

.title {
  margin: 0;
  font-size: 13px;
  line-height: 1.3;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.artist {
  margin: 2px 0 0;
  font-size: 11px;
  color: var(--p-dim);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.quick {
  display: flex;
  align-items: center;
  gap: 2px;
}

.qbtn {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--p-ink);
  cursor: pointer;
  transition: background 140ms linear, transform 160ms var(--ease-pop);
}

.qbtn:hover {
  background: rgba(255, 255, 255, 0.12);
}

.qbtn:active {
  transform: scale(0.88);
}

.chev {
  color: var(--p-dim);
}

.chev svg {
  transition: transform 240ms var(--ease-out);
}

.chev svg.flip {
  transform: rotate(180deg);
}

/* ---------- 展开面板 ---------- */
/* 面板固定尺寸、内部滚动：光条可以贴着面板整体扫过，不受滚动内容影响 */
.panel {
  position: relative;
  width: 368px;
  max-height: min(72vh, 600px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border-radius: 22px;
  background: linear-gradient(165deg, var(--p-bg-1), var(--p-bg-2));
  border: 1px solid var(--p-line);
  backdrop-filter: blur(24px) saturate(1.4);
  box-shadow:
    0 26px 64px rgba(0, 0, 0, 0.5),
    inset 0 1px 0 rgba(255, 255, 255, 0.1);
  transform-origin: 86% 100%;
}

/* 面板光条：比胶囊更宽更慢的一次掠过 */
.panel-shine {
  top: -30%;
  bottom: -30%;
  width: 22%;
  animation-duration: 7.4s;
  animation-delay: 120ms;
  border-radius: 0;
  z-index: 3;
}

.panel-body {
  overflow-y: auto;
  padding: 18px 18px 16px;
  scrollbar-width: none;
}

.panel-body::-webkit-scrollbar {
  display: none;
}

.panel-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.eyebrow {
  font-size: 10px;
  letter-spacing: 3px;
  color: var(--p-faint);
}

.source {
  font-size: 11px;
  color: var(--p-dim);
  max-width: 210px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ---------- 大唱片舞台 ---------- */
.stage {
  display: flex;
  align-items: center;
  gap: 16px;
  margin: 16px 0 14px;
}

.vinyl {
  position: relative;
  width: 96px;
  height: 96px;
  flex: 0 0 auto;
  border-radius: 50%;
  animation: disc-spin 24s linear infinite;
  animation-play-state: paused;
  filter: drop-shadow(0 12px 26px rgba(0, 0, 0, 0.5));
}

.vinyl.spin {
  animation-play-state: running;
}

.vinyl-cover {
  width: 100%;
  height: 100%;
  border-radius: 50%;
  object-fit: cover;
  display: grid;
  place-items: center;
}

.vinyl-fallback {
  background: conic-gradient(from 0deg, #2c2c30, #1a1a1e, #303036, #1a1a1e, #2c2c30);
  color: rgba(255, 255, 255, 0.9);
  font-size: 32px;
}

/* 唱片纹路：半透明同心环叠在封面上，播放时像真的黑胶 */
.vinyl-groove {
  position: absolute;
  inset: 0;
  border-radius: 50%;
  background:
    repeating-radial-gradient(
      circle at center,
      rgba(255, 255, 255, 0.05) 0 1.5px,
      rgba(0, 0, 0, 0.05) 1.5px 3.5px
    );
  box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.14);
  pointer-events: none;
}

.vinyl-hole {
  position: absolute;
  top: 50%;
  left: 50%;
  width: 18px;
  height: 18px;
  transform: translate(-50%, -50%);
  border-radius: 50%;
  background: #101012;
  box-shadow: 0 0 0 2.5px rgba(255, 255, 255, 0.32), 0 0 14px rgba(0, 0, 0, 0.5);
}

.stage-meta {
  min-width: 0;
}

.stage-title {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  line-height: 1.35;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.stage-artist {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: var(--p-dim);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.stage-note {
  margin: 10px 0 0;
  font-size: 10.5px;
  letter-spacing: 0.5px;
  color: var(--p-faint);
}

/* ---------- 进度 ---------- */
.seek {
  margin-top: 4px;
}

.range {
  -webkit-appearance: none;
  appearance: none;
  width: 100%;
  height: 18px;
  margin: 0;
  background: transparent;
  cursor: pointer;
}

.range:disabled {
  cursor: default;
  opacity: 0.45;
}

/* 轨道与填充：用 --p 变量画已播放部分，滑块悬停发光 */
.range::-webkit-slider-runnable-track {
  height: 4px;
  border-radius: 999px;
  background: linear-gradient(
    90deg,
    #ffffff 0%,
    #ffffff var(--p, 0%),
    rgba(255, 255, 255, 0.16) var(--p, 0%),
    rgba(255, 255, 255, 0.16) 100%
  );
}

.range::-webkit-slider-thumb {
  -webkit-appearance: none;
  appearance: none;
  width: 12px;
  height: 12px;
  margin-top: -4px;
  border-radius: 50%;
  background: #ffffff;
  box-shadow: 0 0 0 3px rgba(255, 255, 255, 0.18);
  transition: transform 160ms var(--ease-pop), box-shadow 160ms ease;
}

.range:hover::-webkit-slider-thumb {
  transform: scale(1.25);
  box-shadow: 0 0 0 5px rgba(255, 255, 255, 0.14), 0 0 16px rgba(255, 255, 255, 0.5);
}

.range::-moz-range-track {
  height: 4px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.16);
}

.range::-moz-range-progress {
  height: 4px;
  border-radius: 999px;
  background: #ffffff;
}

.range::-moz-range-thumb {
  width: 12px;
  height: 12px;
  border: 0;
  border-radius: 50%;
  background: #ffffff;
  box-shadow: 0 0 0 3px rgba(255, 255, 255, 0.18);
}

.times {
  display: flex;
  justify-content: space-between;
  margin-top: 2px;
  font-size: 10.5px;
  color: var(--p-dim);
  font-variant-numeric: tabular-nums;
}

/* ---------- 控制排 ---------- */
.controls {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  margin: 10px 0 4px;
}

.ctrl {
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  border: 1px solid var(--p-line);
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.05);
  color: var(--p-ink);
  cursor: pointer;
  transition:
    background 150ms linear,
    border-color 150ms linear,
    transform 180ms var(--ease-pop),
    color 150ms linear;
}

.ctrl:hover {
  background: rgba(255, 255, 255, 0.12);
  border-color: rgba(255, 255, 255, 0.24);
}

.ctrl:active {
  transform: scale(0.9);
}

/* 模式键（随机 / 循环）：点亮时用琥珀色小灯区分 */
.ctrl.mode {
  border-color: transparent;
  background: transparent;
  color: var(--p-dim);
}

.ctrl.mode.on {
  color: var(--p-accent);
  background: rgba(255, 214, 107, 0.1);
}

.ctrl.main {
  width: 46px;
  height: 46px;
  border: 0;
  background: linear-gradient(160deg, #ffffff, #d9d9de);
  color: #111111;
  box-shadow: 0 8px 22px rgba(0, 0, 0, 0.42);
}

.ctrl.main:hover {
  box-shadow: 0 10px 26px rgba(0, 0, 0, 0.5), 0 0 18px rgba(255, 255, 255, 0.22);
}

.ctrl.main:active {
  transform: scale(0.92);
}

/* ---------- 音量 ---------- */
.vol {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 4px 0 12px;
  padding: 0 2px;
}

.vol-btn {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--p-dim);
  cursor: pointer;
  transition: color 140ms linear, background 140ms linear;
}

.vol-btn:hover {
  color: var(--p-ink);
  background: rgba(255, 255, 255, 0.1);
}

.volume {
  flex: 1;
}

/* ---------- 队列 ---------- */
.queue-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-top: 10px;
  border-top: 1px solid var(--p-line);
  font-size: 11px;
  letter-spacing: 2px;
  color: var(--p-faint);
}

.queue-count {
  min-width: 20px;
  padding: 1px 7px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.1);
  font-size: 10px;
  letter-spacing: 0;
  text-align: center;
  color: var(--p-dim);
}

.queue {
  list-style: none;
  margin: 8px 0 0;
  padding: 0;
  max-height: 200px;
  overflow-y: auto;
  /* 玻璃面板里粗滚动条很突兀：隐藏滚轮滚动条，行数多时用渐隐收尾暗示可滚 */
  scrollbar-width: none;
  mask-image: linear-gradient(180deg, #000 86%, transparent 100%);
}

.queue::-webkit-scrollbar {
  display: none;
}

.queue li {
  min-width: 0;
}

.queue-row {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 6px 8px;
  border: 0;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--p-dim);
  text-align: left;
  cursor: pointer;
  transition: background 140ms linear, transform 160ms var(--ease-out);
}

.queue-row:hover {
  background: rgba(255, 255, 255, 0.07);
  transform: translateX(2px);
}

.queue-row.active {
  color: var(--p-ink);
  background: rgba(255, 255, 255, 0.1);
  box-shadow: inset 2.5px 0 0 var(--p-accent);
}

.queue-cover {
  width: 30px;
  height: 30px;
  flex: 0 0 auto;
  border-radius: 8px;
  overflow: hidden;
  display: grid;
  place-items: center;
  background: rgba(255, 255, 255, 0.08);
  color: var(--p-faint);
  font-size: 12px;
}

.queue-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.queue-text {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.queue-title {
  font-size: 12px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.queue-artist {
  font-size: 10.5px;
  color: var(--p-faint);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.queue-no {
  flex: 0 0 auto;
  font-size: 10px;
  color: var(--p-faint);
  font-variant-numeric: tabular-nums;
}

/* 正在播放的小均衡器 */
.eq {
  display: inline-flex;
  align-items: flex-end;
  gap: 2px;
  height: 11px;
  flex: 0 0 auto;
}

.eq i {
  width: 2.5px;
  height: 100%;
  border-radius: 2px;
  background: var(--p-accent);
  transform-origin: bottom;
  animation: eq 900ms ease-in-out infinite;
}

.eq i:nth-child(2) {
  animation-delay: 180ms;
}

.eq i:nth-child(3) {
  animation-delay: 360ms;
}

.hint {
  margin: 10px 0 0;
  font-size: 10.5px;
  letter-spacing: 0.5px;
  color: var(--p-faint);
}

.hint.err {
  color: #ff9db4;
}

/* ---------- 动效 ---------- */
@keyframes disc-spin {
  to {
    transform: rotate(360deg);
  }
}

@keyframes eq {
  0%,
  100% {
    transform: scaleY(0.35);
  }
  50% {
    transform: scaleY(1);
  }
}

.pop-enter-active,
.pop-leave-active {
  transition: opacity 200ms linear, transform 280ms var(--ease-pop);
}

.pop-enter-from,
.pop-leave-to {
  opacity: 0;
  transform: translateY(14px) scale(0.94);
}

/* 播放/暂停图标形变 */
.morph-enter-active,
.morph-leave-active {
  transition: opacity 120ms linear, transform 160ms var(--ease-pop);
}

.morph-enter-from {
  opacity: 0;
  transform: scale(0.5);
}

.morph-leave-to {
  opacity: 0;
  transform: scale(1.3);
}

@media (max-width: 640px) {
  .player {
    left: 12px;
    right: 12px;
    bottom: 12px;
    align-items: stretch;
  }
  .panel {
    width: auto;
    transform-origin: 50% 100%;
  }
  .bar {
    justify-content: space-between;
  }
  .meta {
    max-width: none;
    flex: 1;
  }
}

@media (prefers-reduced-motion: reduce) {
  .disc-disc,
  .vinyl,
  .eq i,
  .mini b,
  .bar::after,
  .panel-shine {
    animation: none;
    transition: none;
  }

  .bar::after,
  .panel-shine {
    display: none;
  }
}
</style>
