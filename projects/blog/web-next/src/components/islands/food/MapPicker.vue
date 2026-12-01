<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { createMap, resolveProvider, type UniformMap } from '@/lib/mapProvider';
import { geocodeAddress, reverseGeocode, searchPlaces, type GeoCandidate } from '@/lib/geocode';

/**
 * 地图选点：输入店名/地址即可自动打点，也支持地图点选微调。
 * 高德优先、腾讯兜底（均在合规白名单内，坐标系 GCJ-02）。
 * 未配置任何 Key 时不加载第三方瓦片，降级为手动坐标输入。
 */
interface LatLng {
  latitude: number;
  longitude: number;
}

const props = withDefaults(
  defineProps<{
    modelValue: LatLng | null;
    city?: string;
    /** 表单里已经填好的地址，展开地图时据此自动打点 */
    address?: string;
  }>(),
  { city: '', address: '' }
);

const emit = defineEmits<{
  (event: 'update:modelValue', value: LatLng | null): void;
  /** 地图点选后逆地理出来的地址，供表单在地址为空时回填 */
  (event: 'address', value: string): void;
}>();

const provider = resolveProvider();
const enabled = computed(() => provider.kind !== 'none');

const mapEl = ref<HTMLDivElement | null>(null);
const status = ref<'idle' | 'loading' | 'ready' | 'error'>('idle');
const error = ref('');
const locating = ref(false);
const manualLat = ref(props.modelValue ? String(props.modelValue.latitude) : '');
const manualLng = ref(props.modelValue ? String(props.modelValue.longitude) : '');
const query = ref('');
const searching = ref(false);
const candidates = ref<GeoCandidate[]>([]);
const tip = ref('');

let map: UniformMap | null = null;

/** 浏览器定位拿到的 WGS-84 转 GCJ-02（国内坐标系硬要求） */
function wgs84ToGcj02(lat: number, lng: number): LatLng {
  const inChina = lng > 73.66 && lng < 135.05 && lat > 3.86 && lat < 53.55;
  if (!inChina) return { latitude: lat, longitude: lng };
  const a = 6378245.0;
  const ee = 0.00669342162296594323;
  const transformLat = (x: number, y: number) => {
    let ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * Math.sqrt(Math.abs(x));
    ret += ((20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0) / 3.0;
    ret += ((20.0 * Math.sin(y * Math.PI) + 40.0 * Math.sin((y / 3.0) * Math.PI)) * 2.0) / 3.0;
    ret += ((160.0 * Math.sin((y / 12.0) * Math.PI) + 320 * Math.sin((y * Math.PI) / 30.0)) * 2.0) / 3.0;
    return ret;
  };
  const transformLng = (x: number, y: number) => {
    let ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * Math.sqrt(Math.abs(x));
    ret += ((20.0 * Math.sin(6.0 * x * Math.PI) + 20.0 * Math.sin(2.0 * x * Math.PI)) * 2.0) / 3.0;
    ret += ((20.0 * Math.sin(x * Math.PI) + 40.0 * Math.sin((x / 3.0) * Math.PI)) * 2.0) / 3.0;
    ret += ((150.0 * Math.sin((x / 12.0) * Math.PI) + 300.0 * Math.sin((x / 30.0) * Math.PI)) * 2.0) / 3.0;
    return ret;
  };
  let dLat = transformLat(lng - 105.0, lat - 35.0);
  let dLng = transformLng(lng - 105.0, lat - 35.0);
  const radLat = (lat / 180.0) * Math.PI;
  let magic = Math.sin(radLat);
  magic = 1 - ee * magic * magic;
  const sqrtMagic = Math.sqrt(magic);
  dLat = (dLat * 180.0) / (((a * (1 - ee)) / (magic * sqrtMagic)) * Math.PI);
  dLng = (dLng * 180.0) / ((a / sqrtMagic) * Math.cos(radLat) * Math.PI);
  return { latitude: lat + dLat, longitude: lng + dLng };
}

function applyPoint(point: LatLng, centerMap = true) {
  emit('update:modelValue', point);
  manualLat.value = point.latitude.toFixed(6);
  manualLng.value = point.longitude.toFixed(6);
  if (!map) return;
  map.setMarker(point.latitude, point.longitude);
  if (centerMap) map.setCenter(point.latitude, point.longitude);
}

/** 按文字自动打点：店名、商场名、口语化地址都交给地理编码 */
async function autoLocate(text: string) {
  const word = text.trim();
  if (!word || !enabled.value) return;
  query.value = word;
  searching.value = true;
  tip.value = '';
  candidates.value = [];
  try {
    const keyword = [props.city.trim(), word].filter(Boolean).join(' ');
    const hit = await geocodeAddress(keyword, props.city.trim());
    if (hit) {
      applyPoint({ latitude: hit.latitude, longitude: hit.longitude });
      map?.setZoom(16);
      tip.value = `已按地址定位：${hit.name || hit.address}`;
    } else {
      tip.value = '没能识别这个地址，换个写法或直接在地图上点选';
    }
  } catch (e) {
    tip.value = e instanceof Error ? e.message : '自动定位失败';
  } finally {
    searching.value = false;
  }
}

/** 关键词搜索：给多个候选让用户挑 */
async function runSearch() {
  const word = query.value.trim();
  if (!word || !enabled.value) return;
  searching.value = true;
  tip.value = '';
  candidates.value = [];
  try {
    const list = await searchPlaces(word, props.city.trim());
    candidates.value = list.slice(0, 8);
    if (!list.length) {
      tip.value = '没搜到这个地点，换个关键词试试';
    } else if (list.length === 1) {
      choose(list[0]);
    }
  } catch (e) {
    tip.value = e instanceof Error ? e.message : '搜索失败';
  } finally {
    searching.value = false;
  }
}

function choose(candidate: GeoCandidate) {
  applyPoint({ latitude: candidate.latitude, longitude: candidate.longitude });
  map?.setZoom(16);
  query.value = candidate.name;
  candidates.value = [];
  tip.value = `已定位：${candidate.name}`;
}

/** 地图点选后把坐标翻译成地址，地址为空时回填表单 */
async function fillAddress(lat: number, lng: number) {
  const text = await reverseGeocode(lat, lng);
  if (text) emit('address', text);
}

async function initMap() {
  if (!enabled.value || !mapEl.value) return;
  status.value = 'loading';
  error.value = '';
  try {
    const start = props.modelValue ?? { latitude: 39.9087, longitude: 116.3975 };
    map = await createMap(mapEl.value, {
      center: { lat: start.latitude, lng: start.longitude },
      zoom: props.modelValue ? 16 : 12
    });
    if (props.modelValue) {
      map.setMarker(props.modelValue.latitude, props.modelValue.longitude);
    }
    map.onMapClick((lat, lng) => {
      applyPoint({ latitude: lat, longitude: lng }, false);
      void fillAddress(lat, lng);
    });
    status.value = 'ready';
    // 表单里已经写了地址但还没有坐标：展开地图就直接打点，不用手动找
    const address = props.address.trim();
    if (!props.modelValue && address) {
      await autoLocate(address);
    }
  } catch (e) {
    status.value = 'error';
    error.value = e instanceof Error ? e.message : '地图加载失败';
  }
}

function locateMe() {
  if (!navigator.geolocation) {
    error.value = '当前浏览器不支持定位，请在地图上点选';
    return;
  }
  locating.value = true;
  error.value = '';
  navigator.geolocation.getCurrentPosition(
    (position) => {
      const point = wgs84ToGcj02(position.coords.latitude, position.coords.longitude);
      applyPoint(point);
      manualLat.value = point.latitude.toFixed(6);
      manualLng.value = point.longitude.toFixed(6);
      locating.value = false;
    },
    () => {
      error.value = '定位失败，可以在地图上点选或手动填写坐标';
      locating.value = false;
    },
    { enableHighAccuracy: true, timeout: 8000, maximumAge: 60_000 }
  );
}

function applyManual() {
  const lat = Number(manualLat.value);
  const lng = Number(manualLng.value);
  if (!Number.isFinite(lat) || !Number.isFinite(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180) {
    error.value = '坐标格式不对，纬度 -90~90、经度 -180~180';
    return;
  }
  error.value = '';
  applyPoint({ latitude: lat, longitude: lng });
}

function clearPoint() {
  emit('update:modelValue', null);
  manualLat.value = '';
  manualLng.value = '';
  map?.setMarker(null, null);
}

watch(
  () => props.modelValue,
  (value) => {
    if (!value) {
      manualLat.value = '';
      manualLng.value = '';
      map?.setMarker(null, null);
      return;
    }
    manualLat.value = value.latitude.toFixed(6);
    manualLng.value = value.longitude.toFixed(6);
    if (status.value === 'ready' && map) {
      map.setMarker(value.latitude, value.longitude);
    }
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
  <div class="picker">
    <div class="picker-head">
      <span class="label">
        <svg viewBox="0 0 24 24" width="13" height="13" aria-hidden="true">
          <path d="M12 21s7-6.1 7-11a7 7 0 1 0-14 0c0 4.9 7 11 7 11z" fill="none" stroke="currentColor" stroke-width="1.7" />
          <circle cx="12" cy="10" r="2.6" fill="none" stroke="currentColor" stroke-width="1.7" />
        </svg>
        位置
      </span>
      <div class="ops">
        <button type="button" class="mini" :disabled="locating" @click="locateMe">
          {{ locating ? '定位中…' : '使用当前定位' }}
        </button>
        <button v-if="modelValue" type="button" class="mini ghost" @click="clearPoint">清除</button>
      </div>
    </div>

    <div v-if="enabled" class="search">
      <input
        v-model="query"
        type="text"
        placeholder="输入店名或地址，回车自动打点"
        aria-label="搜索店名或地址"
        @keyup.enter="runSearch"
      />
      <button type="button" class="mini" :disabled="searching" @click="runSearch">
        {{ searching ? '定位中…' : '定位' }}
      </button>
    </div>

    <ul v-if="enabled && candidates.length" class="hits">
      <li v-for="(item, index) in candidates" :key="`${item.latitude}-${item.longitude}-${index}`">
        <button type="button" @click="choose(item)">
          <span class="hit-name">{{ item.name }}</span>
          <span v-if="item.address" class="hit-addr">{{ item.address }}</span>
        </button>
      </li>
    </ul>
    <p v-else-if="enabled && tip" class="search-tip">{{ tip }}</p>

    <div v-if="enabled" class="canvas-wrap">
      <div ref="mapEl" class="canvas"></div>
      <p v-if="status === 'loading'" class="canvas-tip">地图加载中…</p>
      <p v-else-if="status === 'error'" class="canvas-tip err">{{ error }}</p>
      <p v-else-if="!modelValue" class="canvas-tip">已按地址自动打点，点地图可微调</p>
    </div>

    <div v-else class="fallback">
      <p class="fallback-title">地图尚未启用</p>
      <p class="fallback-text">
        到「高德开放平台」或「腾讯位置服务」申请 Web 端 JS Key（个人开发者有免费额度），配置到
        <code>VITE_AMAP_KEY</code>（优先，新 key 另配 <code>VITE_AMAP_SECURITY_CODE</code>）或
        <code>VITE_TMAP_KEY</code> 后即可在地图上点选店铺位置。现在也可以直接填写坐标或只写地址。
      </p>
      <a class="fallback-link" href="https://console.amap.com/dev/key/app" target="_blank" rel="noreferrer">
        去申请高德 Key ↗
      </a>
      <div class="manual">
        <input v-model="manualLat" type="text" inputmode="decimal" placeholder="纬度，如 31.230416" aria-label="纬度" />
        <input v-model="manualLng" type="text" inputmode="decimal" placeholder="经度，如 121.473701" aria-label="经度" />
        <button type="button" class="mini" @click="applyManual">确定</button>
      </div>
    </div>

    <p v-if="modelValue" class="coords">
      已标记 · {{ modelValue.latitude.toFixed(6) }}, {{ modelValue.longitude.toFixed(6) }}
      <span class="hint">GCJ-02</span>
    </p>
    <p v-else-if="!enabled && error" class="err-text">{{ error }}</p>
  </div>
</template>

<style scoped>
.picker {
  display: grid;
  gap: 8px;
}

.picker-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-2);
}

.label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--ink-3);
}

.ops {
  display: flex;
  gap: 6px;
}

.mini {
  padding: 4px 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11.5px;
  cursor: pointer;
  transition: border-color 140ms linear, color 140ms linear, background 140ms linear;
}

.mini:hover {
  border-color: var(--food-accent, #d97757);
  color: var(--ink);
}

.mini:disabled {
  opacity: 0.5;
  cursor: default;
}

.mini.ghost {
  border-color: transparent;
  color: var(--ink-3);
}

.canvas-wrap {
  position: relative;
  height: 230px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  overflow: hidden;
  background: var(--surface-2);
}

.search {
  display: flex;
  gap: 6px;
}

.search input {
  flex: 1;
  min-width: 0;
  padding: 7px 11px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface);
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 12px;
  outline: none;
}

.search input:focus {
  border-color: var(--food-accent, #d97757);
}

.hits {
  margin: 0;
  padding: 4px;
  list-style: none;
  max-height: 168px;
  overflow-y: auto;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.hits li button {
  display: grid;
  gap: 2px;
  width: 100%;
  padding: 7px 9px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  text-align: left;
  cursor: pointer;
  transition: background 140ms linear;
}

.hits li button:hover {
  background: var(--surface-2);
}

.hit-name {
  font-family: var(--font-ui);
  font-size: 12.5px;
  color: var(--ink);
}

.hit-addr {
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.search-tip {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.canvas {
  width: 100%;
  height: 100%;
}

.canvas-tip {
  position: absolute;
  left: 50%;
  bottom: 10px;
  transform: translateX(-50%);
  margin: 0;
  padding: 4px 12px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.62);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 11px;
  pointer-events: none;
  white-space: nowrap;
}

.canvas-tip.err {
  background: rgba(190, 60, 60, 0.82);
}

.fallback {
  padding: 14px 16px;
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-md);
  background: var(--surface-2);
  font-family: var(--font-ui);
}

.fallback-title {
  margin: 0 0 6px;
  font-size: 12.5px;
  color: var(--ink);
}

.fallback-text {
  margin: 0 0 8px;
  font-size: 11.5px;
  line-height: 1.75;
  color: var(--ink-3);
}

.fallback-text code {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--surface);
  font-family: var(--font-mono);
  font-size: 11px;
  color: var(--ink-2);
}

.fallback-link {
  display: inline-block;
  margin-bottom: 10px;
  font-size: 11.5px;
  color: var(--food-accent, #d97757);
  text-decoration: none;
}

.fallback-link:hover {
  text-decoration: underline;
}

.manual {
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.manual input {
  flex: 1;
  min-width: 120px;
  padding: 7px 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--surface);
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 12px;
  outline: none;
}

.manual input:focus {
  border-color: var(--food-accent, #d97757);
}

.coords {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}

.hint {
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  font-size: 10px;
}

.err-text {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: #d05252;
}
</style>
