<script setup lang="ts">
import { computed, onMounted } from 'vue';
import {
  current,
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
  queue,
  queueName,
  restore,
  seek,
  select,
  setVolume,
  syncFromAudio,
  toggle,
  toggleMute,
  volume
} from '@/stores/player';

const cover = computed(() => current.value?.coverUrl || '');
const hasTrack = computed(() => queue.value.length > 0);
const progressMax = computed(() => (duration.value > 0 ? duration.value : 0));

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
    <transition name="rise">
      <section v-if="expanded" class="panel">
        <div class="panel-head">
          <span class="eyebrow">正在播放</span>
          <span class="source">{{ queueName }} · {{ queue.length }} 首</span>
        </div>

        <div class="hero">
          <div class="cover-box">
            <img v-if="cover" :src="cover" class="cover" :class="{ spin: playing }" alt="" />
            <span v-else class="cover cover-fallback" :class="{ spin: playing }">♪</span>
          </div>
          <div class="hero-meta">
            <p class="hero-title">{{ current?.title }}</p>
            <p class="hero-artist">{{ current?.artist }}</p>
            <p class="hint">全站连续播放 · 切换页面不中断</p>
          </div>
        </div>

        <div class="progress">
          <input
            type="range"
            min="0"
            :max="progressMax"
            step="0.1"
            :value="position"
            aria-label="播放进度"
            :disabled="!duration"
            class="range"
            @input="onSeek"
          />
          <div class="times">
            <span>{{ formatTime(position) }}</span>
            <span>{{ formatTime(duration) }}</span>
          </div>
        </div>

        <div class="controls">
          <button type="button" class="ctrl" aria-label="上一首" @click="prev">‹</button>
          <button type="button" class="ctrl main" :aria-label="playing ? '暂停' : '播放'" @click="toggle">
            <span v-if="playing" class="ico-pause" aria-hidden="true"></span>
            <span v-else class="ico-play" aria-hidden="true"></span>
          </button>
          <button type="button" class="ctrl" aria-label="下一首" @click="next()">›</button>
          <button type="button" class="ctrl vol-btn" :aria-label="muted ? '取消静音' : '静音'" @click="toggleMute">
            {{ muted || volume === 0 ? '🔇' : '🔊' }}
          </button>
          <input
            type="range"
            min="0"
            max="1"
            step="0.01"
            :value="muted ? 0 : volume"
            aria-label="音量"
            class="range volume"
            @input="onVolume"
          />
        </div>

        <ul class="queue">
          <li v-for="(track, i) in queue" :key="track.id">
            <button type="button" class="queue-row" :class="{ active: i === index }" @click="pick(i)">
              <span class="queue-no">{{ String(i + 1).padStart(2, '0') }}</span>
              <span class="queue-title">{{ track.title }}</span>
              <span class="queue-artist">{{ track.artist }}</span>
              <span v-if="i === index && playing" class="eq" aria-hidden="true"><i></i><i></i><i></i></span>
            </button>
          </li>
        </ul>

        <p v-if="failed" class="hint err">曲库暂时没有接通，稍后再试。</p>
      </section>
    </transition>

    <div class="bar">
      <button type="button" class="disc" :aria-expanded="expanded" aria-label="展开播放器" @click="expanded = !expanded">
        <img v-if="cover" :src="cover" class="disc-img" :class="{ spin: playing }" alt="" />
        <span v-else class="disc-img disc-fallback" :class="{ spin: playing }">♪</span>
      </button>

      <div class="meta">
        <p class="title">{{ current?.title ?? (loading ? '曲库加载中…' : '还没有曲目') }}</p>
        <p class="artist">{{ current?.artist ?? queueName }}</p>
      </div>

      <div class="quick">
        <button type="button" class="qbtn" :aria-label="playing ? '暂停' : '播放'" @click="toggle">
          <span v-if="playing" class="ico-pause" aria-hidden="true"></span>
          <span v-else class="ico-play" aria-hidden="true"></span>
        </button>
        <button type="button" class="qbtn" aria-label="下一首" @click="next()">›</button>
        <button type="button" class="qbtn chev" :aria-label="expanded ? '收起' : '展开'" @click="expanded = !expanded">
          {{ expanded ? '⌄' : '⌃' }}
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.player {
  --p-bg: rgba(18, 18, 18, 0.9);
  --p-ink: #ffffff;
  --p-dim: rgba(255, 255, 255, 0.62);
  --p-line: rgba(255, 255, 255, 0.16);
  position: fixed;
  right: 20px;
  bottom: 20px;
  z-index: 55;
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 10px;
  font-family: var(--font-ui);
  color: var(--p-ink);
}

.bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px 8px 8px;
  border-radius: var(--radius-full);
  background: var(--p-bg);
  border: 1px solid var(--p-line);
  backdrop-filter: blur(16px);
  box-shadow: 0 12px 34px rgba(0, 0, 0, 0.32);
}

.disc {
  width: 42px;
  height: 42px;
  padding: 0;
  border: 0;
  border-radius: var(--radius-full);
  overflow: hidden;
  background: transparent;
  cursor: pointer;
  flex: 0 0 auto;
}

.disc-img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  border-radius: var(--radius-full);
  display: grid;
  place-items: center;
  animation: disc-spin 22s linear infinite;
  animation-play-state: paused;
}

.disc-fallback {
  background: linear-gradient(135deg, #3a3a3a, #141414);
  color: rgba(255, 255, 255, 0.88);
  font-size: 18px;
}

.disc-img.spin {
  animation-play-state: running;
}

.meta {
  min-width: 0;
  max-width: 148px;
}

.title {
  margin: 0;
  font-size: 13px;
  line-height: 1.3;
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
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
  transition: background 140ms linear;
}

.qbtn:hover {
  background: rgba(255, 255, 255, 0.12);
}

.chev {
  font-size: 13px;
  color: var(--p-dim);
}

/* 播放 / 暂停图标 */
.ico-play {
  width: 0;
  height: 0;
  border-left: 9px solid currentColor;
  border-top: 6px solid transparent;
  border-bottom: 6px solid transparent;
  margin-left: 2px;
}

.ico-pause {
  width: 9px;
  height: 11px;
  border-left: 3px solid currentColor;
  border-right: 3px solid currentColor;
}

.panel {
  width: 350px;
  max-height: min(70vh, 560px);
  overflow-y: auto;
  padding: 16px;
  border-radius: var(--radius-lg);
  background: var(--p-bg);
  border: 1px solid var(--p-line);
  backdrop-filter: blur(18px);
  box-shadow: 0 20px 50px rgba(0, 0, 0, 0.4);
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
  color: var(--p-dim);
}

.source {
  font-size: 11px;
  color: var(--p-dim);
  max-width: 190px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.hero {
  display: flex;
  align-items: center;
  gap: 14px;
  margin: 14px 0 12px;
}

.cover-box {
  width: 84px;
  height: 84px;
  flex: 0 0 auto;
  border-radius: var(--radius-full);
  overflow: hidden;
  box-shadow: 0 10px 26px rgba(0, 0, 0, 0.4);
}

.cover {
  width: 100%;
  height: 100%;
  border-radius: var(--radius-full);
  object-fit: cover;
  display: grid;
  place-items: center;
  animation: disc-spin 22s linear infinite;
  animation-play-state: paused;
}

.cover.spin {
  animation-play-state: running;
}

.cover-fallback {
  background: linear-gradient(135deg, #3a3a3a, #141414);
  color: rgba(255, 255, 255, 0.9);
  font-size: 30px;
}

.hero-meta {
  min-width: 0;
}

.hero-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.hero-artist {
  margin: 3px 0 0;
  font-size: 12px;
  color: var(--p-dim);
}

.hint {
  margin: 8px 0 0;
  font-size: 10.5px;
  letter-spacing: 0.5px;
  color: rgba(255, 255, 255, 0.4);
}

.hint.err {
  color: #ff9db4;
}

.progress {
  margin-top: 6px;
}

.range {
  width: 100%;
  accent-color: #ffffff;
  cursor: pointer;
}

.range:disabled {
  cursor: default;
  opacity: 0.4;
}

.times {
  display: flex;
  justify-content: space-between;
  font-size: 10.5px;
  color: var(--p-dim);
  font-variant-numeric: tabular-nums;
}

.controls {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 10px 0 12px;
}

.ctrl {
  width: 34px;
  height: 34px;
  display: grid;
  place-items: center;
  border: 1px solid var(--p-line);
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.06);
  color: var(--p-ink);
  font-size: 18px;
  line-height: 1;
  cursor: pointer;
}

.ctrl.main {
  width: 42px;
  height: 42px;
  border: 0;
  background: #ffffff;
  color: #111111;
}

.ctrl.main .ico-play {
  border-left-color: #111111;
}

.ctrl.main .ico-pause {
  border-color: #111111;
}

.ctrl.vol-btn {
  margin-left: auto;
  font-size: 13px;
  border-color: transparent;
  background: transparent;
}

.volume {
  width: 78px;
  flex: 0 0 auto;
}

.queue {
  list-style: none;
  margin: 0;
  padding: 8px 0 0;
  border-top: 1px solid var(--p-line);
  max-height: 190px;
  overflow-y: auto;
}

.queue-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 7px 6px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--p-dim);
  font-size: 12px;
  text-align: left;
  cursor: pointer;
}

.queue-row:hover {
  background: rgba(255, 255, 255, 0.07);
}

.queue-row.active {
  color: #ffffff;
  background: rgba(255, 255, 255, 0.1);
}

.queue-no {
  flex: 0 0 20px;
  font-size: 10px;
  color: rgba(255, 255, 255, 0.32);
  font-variant-numeric: tabular-nums;
}

.queue-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.queue-artist {
  flex: 0 0 auto;
  max-width: 78px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 10.5px;
  color: rgba(255, 255, 255, 0.38);
}

/* 正在播放的小均衡器 */
.eq {
  display: inline-flex;
  align-items: flex-end;
  gap: 2px;
  height: 10px;
  flex: 0 0 auto;
}

.eq i {
  width: 2px;
  height: 100%;
  background: #ffffff;
  transform-origin: bottom;
  animation: eq 900ms ease-in-out infinite;
}

.eq i:nth-child(2) {
  animation-delay: 180ms;
}

.eq i:nth-child(3) {
  animation-delay: 360ms;
}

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

.rise-enter-active,
.rise-leave-active {
  transition: opacity 180ms linear, transform 220ms var(--ease-out);
}

.rise-enter-from,
.rise-leave-to {
  opacity: 0;
  transform: translateY(12px);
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
  .disc-img,
  .cover,
  .eq i {
    animation: none;
  }
}
</style>
