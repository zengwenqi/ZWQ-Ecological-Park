<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import type { FoodSpotSummary } from '@/lib/food';
import { createMap, providerBadge, resolveProvider, type UniformMap } from '@/lib/mapProvider';

/**
 * 店铺分布图。
 *
 * 配了 VITE_AMAP_KEY 优先走高德，其次 VITE_TMAP_KEY 走腾讯地图（都在合规白名单内，GCJ-02）；
 * 都没配时不加载任何外部瓦片，降级为「坐标星座图」：按城市聚合，
 * 城市做为中心节点、店铺环绕四周，既能看出分布，也不会出现空白底图。
 */
const props = withDefaults(
  defineProps<{
    spots: FoodSpotSummary[];
    selectedId?: string;
    height?: number;
  }>(),
  { selectedId: '', height: 470 }
);

const emit = defineEmits<{ (event: 'select', id: string): void }>();

const provider = resolveProvider();
const hasKey = computed(() => provider.kind !== 'none');

const mapEl = ref<HTMLDivElement | null>(null);
const status = ref<'idle' | 'loading' | 'ready' | 'error'>('idle');
const error = ref('');
let map: UniformMap | null = null;

const located = computed(() => props.spots.filter((s) => s.latitude != null && s.longitude != null));

/* ---------- 坐标星座图布局 ---------- */

const VIEW_W = 820;
const VIEW_H = 560;

interface PlacedDot {
  spot: FoodSpotSummary;
  x: number;
  y: number;
  group: string;
  delay: number;
}

interface PlacedGroup {
  city: string;
  x: number;
  y: number;
  count: number;
  good: number;
  bad: number;
}

function centroid(list: FoodSpotSummary[]) {
  const lat = list.reduce((sum, s) => sum + (s.latitude ?? 0), 0) / list.length;
  const lng = list.reduce((sum, s) => sum + (s.longitude ?? 0), 0) / list.length;
  return { lat, lng };
}

const layout = computed<{ dots: PlacedDot[]; groups: PlacedGroup[] }>(() => {
  if (!located.value.length) return { dots: [], groups: [] };

  const buckets = new Map<string, FoodSpotSummary[]>();
  for (const spot of located.value) {
    const key = spot.city || '未标注城市';
    const list = buckets.get(key) ?? [];
    list.push(spot);
    buckets.set(key, list);
  }

  const centers = [...buckets.entries()].map(([city, list]) => ({ city, list, ...centroid(list) }));
  const lats = centers.map((c) => c.lat);
  const lngs = centers.map((c) => c.lng);
  const minLat = Math.min(...lats);
  const maxLat = Math.max(...lats);
  const minLng = Math.min(...lngs);
  const maxLng = Math.max(...lngs);

  // 单城市：居中；多城市：按经纬度线性映射到画布，留出边距
  const padX = 150;
  const padY = 110;
  const spanLat = maxLat - minLat || 1;
  const spanLng = maxLng - minLng || 1;

  const placed = centers.map((center, index) => {
    const x = centers.length === 1 ? VIEW_W / 2 : padX + ((center.lng - minLng) / spanLng) * (VIEW_W - padX * 2);
    const y = centers.length === 1 ? VIEW_H / 2 : padY + ((maxLat - center.lat) / spanLat) * (VIEW_H - padY * 2);
    return { ...center, index, x, y };
  });

  // 相邻城市（如广州/深圳）映射后可能贴在一起，做简单的簇间斥力松弛，保证标签不打架
  const MIN_DIST = 150;
  for (let iter = 0; iter < 120; iter++) {
    let moved = false;
    for (let i = 0; i < placed.length; i++) {
      for (let j = i + 1; j < placed.length; j++) {
        const a = placed[i];
        const b = placed[j];
        let dx = b.x - a.x;
        let dy = b.y - a.y;
        let dist = Math.hypot(dx, dy);
        if (dist >= MIN_DIST) continue;
        if (dist < 0.01) {
          dx = (i % 2 === 0 ? 1 : -1) * 0.7;
          dy = 0.7;
          dist = 1;
        }
        const push = (MIN_DIST - dist) / 2 / dist;
        a.x = Math.min(VIEW_W - padX * 0.6, Math.max(padX * 0.4, a.x - dx * push));
        a.y = Math.min(VIEW_H - padY * 0.55, Math.max(padY * 0.42, a.y - dy * push));
        b.x = Math.min(VIEW_W - padX * 0.6, Math.max(padX * 0.4, b.x + dx * push));
        b.y = Math.min(VIEW_H - padY * 0.55, Math.max(padY * 0.42, b.y + dy * push));
        moved = true;
      }
    }
    if (!moved) break;
  }

  const groups: PlacedGroup[] = [];
  const dots: PlacedDot[] = [];

  placed.forEach((center) => {
    groups.push({
      city: center.city,
      x: center.x,
      y: center.y,
      count: center.list.length,
      good: center.list.reduce((sum, s) => sum + s.goodCount, 0),
      bad: center.list.reduce((sum, s) => sum + s.badCount, 0)
    });

    const total = center.list.length;
    const ring = total === 1 ? 0 : Math.min(52, 26 + total * 3.2);
    center.list.forEach((spot, i) => {
      const angle = total === 1 ? 0 : (i / total) * Math.PI * 2 - Math.PI / 2;
      const wobble = total > 7 ? (i % 2 === 0 ? 1 : 0.78) : 1;
      dots.push({
        spot,
        x: center.x + Math.cos(angle) * ring * wobble,
        y: center.y + Math.sin(angle) * ring * wobble,
        group: center.city,
        delay: center.index * 120 + i * 55
      });
    });
  });

  return { dots, groups };
});

function dotTone(spot: FoodSpotSummary) {
  if (spot.goodCount > spot.badCount) return 'good';
  if (spot.badCount > spot.goodCount) return 'bad';
  return 'mixed';
}

function dotRadius(spot: FoodSpotSummary) {
  return Math.min(13, 5.5 + Math.log2(spot.checkinCount + 1) * 1.9);
}

function shortName(name: string) {
  return name.length > 9 ? `${name.slice(0, 9)}…` : name;
}

/* ---------- 底图（高德优先 / 腾讯兜底） ---------- */

function markerItems() {
  return located.value
    .filter((s) => s.latitude != null && s.longitude != null)
    .map((s) => ({ id: s.id, lat: s.latitude as number, lng: s.longitude as number }));
}

function focusSpot(spot: FoodSpotSummary | undefined) {
  if (!map || !spot || spot.latitude == null || spot.longitude == null) return;
  map.setCenter(spot.latitude, spot.longitude);
  map.setZoom(Math.max(map.getZoom(), 14));
}

async function initMap() {
  if (!hasKey.value || !mapEl.value) return;
  status.value = 'loading';
  error.value = '';
  try {
    const list = located.value;
    const center = list.length ? { lat: list[0].latitude as number, lng: list[0].longitude as number } : { lat: 31.2304, lng: 121.4737 };
    const lats = list.map((s) => s.latitude as number);
    const lngs = list.map((s) => s.longitude as number);
    const span = list.length > 1 ? Math.max(...lats) - Math.min(...lats) + (Math.max(...lngs) - Math.min(...lngs)) : 0;
    const zoom = list.length <= 1 ? 14 : span > 6 ? 5 : span > 1.6 ? 8 : span > 0.35 ? 10 : 12;

    map = await createMap(mapEl.value, { center, zoom });
    map.setMarkers(markerItems());
    map.onMarkerClick((id) => emit('select', String(id)));
    status.value = 'ready';
  } catch (e) {
    status.value = 'error';
    error.value = e instanceof Error ? e.message : '地图加载失败';
  }
}

watch(
  () => props.spots,
  () => {
    if (status.value !== 'ready' || !map) return;
    map.setMarkers(markerItems());
  },
  { deep: true }
);

watch(
  () => props.selectedId,
  (id) => {
    if (!id) return;
    focusSpot(props.spots.find((spot) => spot.id === id));
  }
);

onMounted(() => {
  void initMap();
});

onBeforeUnmount(() => {
  map?.destroy();
  map = null;
});
</script>

<template>
  <div class="map" :style="{ '--map-h': `${height}px` }">
    <div v-if="hasKey" class="canvas-wrap">
      <div ref="mapEl" class="canvas"></div>
      <p v-if="status === 'loading'" class="overlay-tip">地图加载中…</p>
      <p v-else-if="status === 'error'" class="overlay-tip err">{{ error }}</p>
      <p v-else-if="!located.length" class="overlay-tip">还没有带坐标的店铺</p>
      <span v-else class="badge">{{ providerBadge() }}</span>
    </div>

    <div v-else class="constellation">
      <svg v-if="layout.dots.length" :viewBox="`0 0 ${VIEW_W} ${VIEW_H}`" role="img" aria-label="店铺坐标分布">
        <defs>
          <pattern id="dot-grid" width="26" height="26" patternUnits="userSpaceOnUse">
            <circle cx="1.4" cy="1.4" r="1.1" fill="currentColor" opacity="0.14" />
          </pattern>
          <radialGradient id="map-glow" cx="50%" cy="45%" r="62%">
            <stop offset="0%" stop-color="#d97757" stop-opacity="0.14" />
            <stop offset="100%" stop-color="#d97757" stop-opacity="0" />
          </radialGradient>
        </defs>

        <rect :width="VIEW_W" :height="VIEW_H" fill="url(#dot-grid)" class="grid" />
        <rect :width="VIEW_W" :height="VIEW_H" fill="url(#map-glow)" />

        <g v-for="group in layout.groups" :key="group.city" class="group">
          <circle :cx="group.x" :cy="group.y" r="34" class="hub-halo" />
          <circle v-if="group.count > 1" :cx="group.x" :cy="group.y" r="3" class="hub" />
          <text :x="group.x" :y="group.y + 56" text-anchor="middle" class="hub-label">
            {{ group.city }}
          </text>
          <text :x="group.x" :y="group.y + 74" text-anchor="middle" class="hub-sub">
            {{ group.count }} 家 · 推荐 {{ group.good }} / 踩雷 {{ group.bad }}
          </text>
        </g>

        <line
          v-for="dot in layout.dots"
          :key="`line-${dot.spot.id}`"
          :x1="dot.x"
          :y1="dot.y"
          :x2="layout.groups.find((g) => g.city === dot.group)?.x ?? dot.x"
          :y2="layout.groups.find((g) => g.city === dot.group)?.y ?? dot.y"
          class="spoke"
        />

        <g
          v-for="dot in layout.dots"
          :key="dot.spot.id"
          class="dot"
          :class="[dotTone(dot.spot), { on: selectedId === dot.spot.id }]"
          :style="{ animationDelay: `${dot.delay}ms` }"
          role="button"
          tabindex="0"
          :aria-label="`${dot.spot.name}，${dot.spot.checkinCount} 条记录`"
          @click="emit('select', dot.spot.id)"
          @keydown.enter.prevent="emit('select', dot.spot.id)"
        >
          <circle v-if="selectedId === dot.spot.id" :cx="dot.x" :cy="dot.y" :r="dotRadius(dot.spot) + 12" class="pulse" />
          <circle :cx="dot.x" :cy="dot.y" :r="dotRadius(dot.spot)" class="core" />
          <circle :cx="dot.x" :cy="dot.y" :r="dotRadius(dot.spot) + 5" class="ring" />
          <text :x="dot.x" :y="dot.y - dotRadius(dot.spot) - 12" text-anchor="middle" class="label">
            {{ shortName(dot.spot.name) }}
          </text>
        </g>
      </svg>

      <p v-else class="empty">还没有带坐标的店铺，打卡时在地图上标个点就会出现。</p>

      <span class="badge muted">坐标概览 · 未接入底图</span>
      <p class="legend">
        <i class="g"></i> 推荐居多
        <i class="b"></i> 踩雷居多
        <i class="m"></i> 好坏各半
      </p>
    </div>
  </div>
</template>

<style scoped>
.map {
  position: relative;
  width: 100%;
  height: var(--map-h, 470px);
  border: 1px solid var(--line);
  border-radius: 18px;
  overflow: hidden;
  background:
    radial-gradient(120% 90% at 20% 0%, rgba(217, 119, 87, 0.08), transparent 60%),
    var(--surface-2);
}

.canvas-wrap {
  position: relative;
  width: 100%;
  height: 100%;
}

.canvas {
  width: 100%;
  height: 100%;
}

.overlay-tip {
  position: absolute;
  left: 50%;
  top: 50%;
  transform: translate(-50%, -50%);
  margin: 0;
  padding: 6px 14px;
  border-radius: var(--radius-full);
  background: rgba(20, 14, 10, 0.72);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 11.5px;
  white-space: nowrap;
}

.overlay-tip.err {
  background: rgba(180, 62, 62, 0.86);
}

.badge {
  position: absolute;
  left: 12px;
  bottom: 12px;
  padding: 3px 10px;
  border-radius: var(--radius-full);
  background: rgba(20, 14, 10, 0.55);
  color: rgba(255, 255, 255, 0.9);
  font-family: var(--font-ui);
  font-size: 10px;
  letter-spacing: 0.3px;
  backdrop-filter: blur(6px);
}

.badge.muted {
  background: color-mix(in srgb, var(--surface) 82%, transparent);
  color: var(--ink-3);
  border: 1px solid var(--line);
}

/* ---------- 坐标星座图 ---------- */
.constellation {
  position: relative;
  width: 100%;
  height: 100%;
}

.constellation svg {
  width: 100%;
  height: 100%;
  display: block;
  color: var(--ink-3);
}

.grid {
  color: var(--ink-3);
}

.hub-halo {
  fill: rgba(217, 119, 87, 0.08);
}

.hub {
  fill: #c05c36;
  opacity: 0.65;
}

.hub-label {
  font-family: var(--font-ui);
  font-size: 13px;
  fill: var(--ink-2);
  letter-spacing: 1px;
}

.hub-sub {
  font-family: var(--font-ui);
  font-size: 9.5px;
  fill: var(--ink-3);
}

.spoke {
  stroke: var(--line-dash);
  stroke-width: 0.8;
  stroke-dasharray: 2 4;
  opacity: 0.7;
}

.dot {
  cursor: pointer;
  outline: none;
  opacity: 0;
  animation: dot-in 520ms var(--ease-out) forwards;
}

@keyframes dot-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.dot .core {
  fill: #c05c36;
  transition: r 200ms var(--ease-out), fill 200ms linear;
}

.dot.bad .core {
  fill: #52687c;
}

.dot.mixed .core {
  fill: #9a7b52;
}

.dot .ring {
  fill: none;
  stroke: currentColor;
  stroke-width: 1;
  opacity: 0.22;
  transition: opacity 200ms linear, stroke 200ms linear;
}

.dot .label {
  font-family: var(--font-ui);
  font-size: 10.5px;
  fill: var(--ink-2);
  opacity: 0;
  transition: opacity 180ms linear;
  pointer-events: none;
}

.dot:hover .label,
.dot:focus-visible .label,
.dot.on .label {
  opacity: 1;
}

.dot:hover .ring,
.dot.on .ring {
  opacity: 0.7;
  stroke: #c05c36;
}

.dot:hover .core {
  filter: brightness(1.08);
}

.dot.on .core {
  stroke: var(--surface);
  stroke-width: 2.4;
}

.pulse {
  fill: rgba(192, 92, 54, 0.16);
  stroke: rgba(192, 92, 54, 0.42);
  stroke-width: 1;
  animation: pulse 2.2s ease-out infinite;
  transform-box: fill-box;
  transform-origin: center;
}

@keyframes pulse {
  0% {
    opacity: 0.85;
    transform: scale(0.86);
  }
  70% {
    opacity: 0;
    transform: scale(1.18);
  }
  100% {
    opacity: 0;
    transform: scale(1.18);
  }
}

.empty {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  margin: 0;
  padding: 0 40px;
  text-align: center;
  font-family: var(--font-ui);
  font-size: 12.5px;
  line-height: 1.9;
  color: var(--ink-3);
}

.legend {
  position: absolute;
  right: 12px;
  bottom: 12px;
  display: flex;
  align-items: center;
  gap: 5px;
  margin: 0;
  padding: 4px 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: color-mix(in srgb, var(--surface) 84%, transparent);
  font-family: var(--font-ui);
  font-size: 10px;
  color: var(--ink-3);
  backdrop-filter: blur(6px);
}

.legend i {
  width: 7px;
  height: 7px;
  margin-left: 4px;
  border-radius: 50%;
}

.legend i.g {
  background: #c05c36;
}

.legend i.b {
  background: #52687c;
}

.legend i.m {
  background: #9a7b52;
}

.legend i:first-child {
  margin-left: 0;
}

@media (max-width: 640px) {
  .map {
    height: 360px;
  }
  .legend {
    display: none;
  }
}
</style>
