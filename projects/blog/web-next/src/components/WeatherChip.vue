<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';
import WeatherIcon from '@/components/WeatherIcon.vue';
import {
  cachedCoords,
  fetchWeather,
  locate,
  rememberCoords,
  type Coords,
  type WeatherView
} from '@/lib/weather';

/**
 * 顶栏天气胶囊：一眼看到当前地区温度，点开看实况细节与三日预报。
 * 定位优先用浏览器坐标，被拒或超时则回退到站点默认城市。
 */
const weather = ref<WeatherView | null>(null);
const loading = ref(false);
const failed = ref(false);
const locating = ref(false);
const open = ref(false);
const root = ref<HTMLElement | null>(null);

async function load(coords: Coords | null) {
  loading.value = true;
  try {
    weather.value = await fetchWeather(coords);
    failed.value = false;
  } catch {
    failed.value = true;
  } finally {
    loading.value = false;
  }
}

/** 主动定位：成功就记下来并刷新，失败保持原数据 */
async function relocate() {
  if (locating.value) return;
  locating.value = true;
  try {
    const coords = await locate(5000);
    if (coords) {
      rememberCoords(coords);
      await load(coords);
    } else if (!weather.value) {
      await load(null);
    }
  } finally {
    locating.value = false;
  }
}

function toggle() {
  open.value = !open.value;
  if (open.value && !weather.value && !loading.value) {
    void load(cachedCoords());
  }
}

function reload() {
  void load(cachedCoords());
}

function closeOnOutside(event: MouseEvent) {
  if (open.value && root.value && !root.value.contains(event.target as Node)) {
    open.value = false;
  }
}

function closeOnEscape(event: KeyboardEvent) {
  if (event.key === 'Escape') open.value = false;
}

onMounted(async () => {
  document.addEventListener('click', closeOnOutside);
  document.addEventListener('keydown', closeOnEscape);
  const saved = cachedCoords();
  if (saved) {
    void load(saved);
    return;
  }
  // 首次进站：尝试定位一次，失败直接按默认城市展示
  locating.value = true;
  const coords = await locate(3500);
  locating.value = false;
  if (coords) {
    rememberCoords(coords);
    void load(coords);
  } else {
    void load(null);
  }
});

onBeforeUnmount(() => {
  document.removeEventListener('click', closeOnOutside);
  document.removeEventListener('keydown', closeOnEscape);
});
</script>

<template>
  <div ref="root" class="wx">
    <button
      type="button"
      class="wx-chip"
      :class="{ open, stale: failed }"
      :aria-expanded="open"
      aria-label="查看当前地区天气"
      @click="toggle"
    >
      <WeatherIcon :group="weather?.icon ?? 'partly'" :size="16" class="wx-ico" />
      <span class="wx-temp">{{ weather ? `${weather.temperature}°` : '--°' }}</span>
      <span class="wx-city">{{ weather?.city ?? (locating ? '定位中' : '天气') }}</span>
    </button>

    <Transition name="wx-drop">
      <div v-if="open" class="wx-panel" role="dialog" aria-label="当前天气">
        <p v-if="loading && !weather" class="wx-state">正在获取天气…</p>
        <p v-else-if="failed && !weather" class="wx-state">
          天气暂时不可用
          <button type="button" class="wx-inline" @click="reload">重试</button>
        </p>

        <template v-else-if="weather">
          <header class="wx-head">
            <div class="wx-place">
              <p class="wx-name">
                {{ weather.city }}
                <span v-if="weather.region && weather.region !== weather.city">· {{ weather.region }}</span>
              </p>
              <p class="wx-desc">{{ weather.description }}</p>
            </div>
            <p class="wx-big">
              {{ weather.temperature }}<span>°C</span>
            </p>
          </header>

          <div class="wx-facts">
            <span>体感 {{ weather.feelsLike }}°</span>
            <span>湿度 {{ weather.humidity }}%</span>
            <span>{{ weather.windDir || '—' }} {{ weather.windSpeed }} km/h</span>
          </div>

          <ul class="wx-days">
            <li v-for="d in weather.daily" :key="d.date">
              <span class="wx-day-label">{{ d.label }}</span>
              <WeatherIcon :group="d.icon" :size="17" class="wx-day-ico" />
              <span class="wx-day-desc">{{ d.description }}</span>
              <span class="wx-day-range">{{ d.minC }}° / {{ d.maxC }}°</span>
            </li>
          </ul>

          <footer class="wx-foot">
            <span>{{ weather.observedAt }} 更新</span>
            <button type="button" class="wx-refresh" :disabled="locating || loading" @click="relocate">
              {{ locating ? '定位中…' : failed ? '重试' : '按当前位置刷新' }}
            </button>
          </footer>
        </template>
      </div>
    </Transition>
  </div>
</template>

<style scoped>
.wx {
  position: relative;
}

/* 胶囊与导航同款：无实底、跟随 header 明暗 */
.wx-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 5px 10px;
  border: 1px solid transparent;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--head-ink-2);
  font-family: var(--font-ui);
  font-size: var(--fs-small);
  cursor: pointer;
  transition: background 160ms linear, color 160ms linear, border-color 160ms linear;
}

.wx-chip:hover,
.wx-chip.open {
  color: var(--head-ink);
  background: var(--head-hover);
}

.wx-chip.stale {
  color: var(--head-ink-2);
  opacity: 0.7;
}

.wx-ico {
  flex: 0 0 auto;
}

.wx-temp {
  font-family: var(--font-mono);
  font-size: 12.5px;
  letter-spacing: 0.3px;
}

.wx-city {
  max-width: 74px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

/* ---------- 展开面板 ---------- */

.wx-panel {
  position: absolute;
  top: calc(100% + 10px);
  right: 0;
  z-index: 70;
  width: 292px;
  padding: 16px 16px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface);
  color: var(--ink);
  box-shadow: var(--shadow-2);
}

.wx-state {
  margin: 6px 2px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-3);
}

.wx-inline {
  padding: 0;
  border: 0;
  background: none;
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 12px;
  text-decoration: underline;
  cursor: pointer;
}

.wx-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.wx-place {
  min-width: 0;
}

.wx-name {
  margin: 0;
  font-family: var(--font-title);
  font-size: 17px;
  letter-spacing: 0.5px;
  color: var(--ink);
}

.wx-name span {
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.wx-desc {
  margin: 4px 0 0;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-2);
}

.wx-big {
  margin: 0;
  font-family: var(--font-title);
  font-size: 34px;
  line-height: 1;
  color: var(--ink);
}

.wx-big span {
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-3);
  margin-left: 1px;
}

.wx-facts {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 12px;
  margin-top: 12px;
  padding: 9px 0;
  border-top: 1px dashed var(--line);
  border-bottom: 1px dashed var(--line);
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--ink-3);
}

.wx-days {
  list-style: none;
  margin: 8px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
}

.wx-days li {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 6px 0;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-2);
}

.wx-day-label {
  flex: 0 0 34px;
  color: var(--ink);
}

.wx-day-ico {
  flex: 0 0 auto;
  color: var(--ink-2);
}

.wx-day-desc {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  color: var(--ink-3);
  font-size: 11.5px;
}

.wx-day-range {
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--ink-2);
}

.wx-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 6px;
  padding-top: 9px;
  border-top: 1px dashed var(--line);
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

.wx-refresh {
  padding: 3px 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11px;
  cursor: pointer;
  transition: border-color 140ms linear, color 140ms linear;
}

.wx-refresh:hover:not(:disabled) {
  border-color: var(--ink);
  color: var(--ink);
}

.wx-refresh:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

/* 展开动画：向下轻推 + 淡入 */
.wx-drop-enter-active,
.wx-drop-leave-active {
  transition: opacity 150ms ease, transform 180ms cubic-bezier(0.22, 1, 0.36, 1);
}

.wx-drop-enter-from,
.wx-drop-leave-to {
  opacity: 0;
  transform: translateY(-6px) scale(0.98);
}

@media (prefers-reduced-motion: reduce) {
  .wx-drop-enter-active,
  .wx-drop-leave-active {
    transition: none;
  }
}

@media (max-width: 900px) {
  .wx-city {
    display: none;
  }
}

@media (max-width: 620px) {
  .wx {
    display: none;
  }
}
</style>
