<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import MapPicker from './MapPicker.vue';
import {
  FOOD_CATEGORIES,
  createCheckin,
  updateCheckin,
  uploadFoodMedia,
  type FoodCheckin,
  type FoodMedia,
  type FoodSpotInput,
  type FoodVerdict,
  type FoodVisibility
} from '@/lib/food';
import { message } from '@/lib/auth';
import { geocodeAddress, geocodeEnabled } from '@/lib/geocode';

/**
 * 发布 / 编辑食记。
 * 媒体直接上传换地址，提交时只带最终 URL，避免把大文件塞进 JSON。
 */
const props = defineProps<{
  open: boolean;
  editing?: FoodCheckin | null;
  prefill?: { spot: FoodSpotInput; note?: string } | null;
}>();

const emit = defineEmits<{
  (event: 'close'): void;
  (event: 'saved', value: FoodCheckin): void;
}>();

const verdict = ref<FoodVerdict>('good');
const visibility = ref<FoodVisibility>('public');
const spotName = ref('');
const spotAddress = ref('');
const spotCity = ref('');
const category = ref('');
const price = ref('');
const rating = ref(0);
const content = ref('');
const location = ref<{ latitude: number; longitude: number } | null>(null);
const spotId = ref('');
const media = ref<FoodMedia[]>([]);
const uploading = ref(false);
const saving = ref(false);
const error = ref('');
const fileInput = ref<HTMLInputElement | null>(null);
const showMap = ref(false);
const geoBusy = ref(false);
const geoMsg = ref('');

const isEditing = computed(() => !!props.editing);
const title = computed(() => (isEditing.value ? '编辑这条食记' : '记一家店'));
const canSubmit = computed(() => spotName.value.trim().length > 0 && !saving.value && !uploading.value);

function reset() {
  const editing = props.editing;
  const prefill = props.prefill;
  verdict.value = editing?.verdict ?? 'good';
  visibility.value = editing?.visibility ?? 'public';
  spotName.value = editing?.spot.name ?? prefill?.spot.name ?? '';
  spotAddress.value = editing?.spot.address ?? prefill?.spot.address ?? '';
  spotCity.value = editing?.spot.city ?? prefill?.spot.city ?? '';
  category.value = editing?.spot.category ?? prefill?.spot.category ?? '';
  price.value = editing?.spot.pricePerPerson ? String(editing.spot.pricePerPerson) : prefill?.spot.pricePerPerson ? String(prefill.spot.pricePerPerson) : '';
  rating.value = editing?.rating ?? 0;
  content.value = editing?.content ?? prefill?.note ?? '';
  spotId.value = editing?.spot.id ?? prefill?.spot.id ?? '';
  const lat = editing?.spot.latitude ?? prefill?.spot.latitude ?? null;
  const lng = editing?.spot.longitude ?? prefill?.spot.longitude ?? null;
  location.value = lat != null && lng != null ? { latitude: lat, longitude: lng } : null;
  media.value = editing?.media ? [...editing.media] : [];
  error.value = '';
  uploading.value = false;
  saving.value = false;
  showMap.value = false;
  geoBusy.value = false;
  geoMsg.value = '';
}

watch(
  () => props.open,
  (open) => {
    if (open) reset();
  },
  { immediate: true }
);

function pickFiles() {
  fileInput.value?.click();
}

async function onFiles(event: Event) {
  const input = event.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  input.value = '';
  if (!files.length) return;
  if (media.value.length + files.length > 9) {
    error.value = '最多 9 个图片或视频';
    return;
  }
  error.value = '';
  uploading.value = true;
  try {
    for (const file of files) {
      if (file.size > 50 * 1024 * 1024) {
        error.value = `${file.name} 超过 50MB，已跳过`;
        continue;
      }
      const uploaded = await uploadFoodMedia(file);
      media.value = [...media.value, uploaded];
    }
  } catch (e) {
    error.value = message(e, '上传失败');
  } finally {
    uploading.value = false;
  }
}

function removeMedia(index: number) {
  media.value = media.value.filter((_, i) => i !== index);
}

function toggleRating(value: number) {
  rating.value = rating.value === value ? 0 : value;
}

/** 地址 / 店名自动打点：不用打开地图手动点 */
async function autoPin() {
  const name = spotName.value.trim();
  const address = spotAddress.value.trim();
  const city = spotCity.value.trim();
  if (!name && !address) {
    geoMsg.value = '先写个店名或地址';
    return;
  }
  if (!geocodeEnabled()) {
    geoMsg.value = '地图服务未配置，打开地图手动点选';
    showMap.value = true;
    return;
  }
  geoBusy.value = true;
  geoMsg.value = '正在按文字定位…';
  try {
    // 地址比店名更精确，先按地址解析；地址定位不到再用店名
    const hit = (address ? await geocodeAddress(address, city) : null) ?? (name ? await geocodeAddress(name, city) : null);
    if (!hit) {
      geoMsg.value = '没找到这个地点，换个写法或在地图上点选';
      showMap.value = true;
      return;
    }
    location.value = { latitude: hit.latitude, longitude: hit.longitude };
    if (!spotAddress.value.trim() && hit.address) spotAddress.value = hit.address;
    geoMsg.value = `已定位：${hit.name || hit.address}`;
  } catch (e) {
    geoMsg.value = message(e, '自动定位失败，可在地图上点选');
    showMap.value = true;
  } finally {
    geoBusy.value = false;
  }
}

/** 地图点选后逆地理出的地址：地址为空才回填，避免覆盖用户手写 */
function onPickedAddress(text: string) {
  if (!spotAddress.value.trim() && text) spotAddress.value = text;
}

async function submit() {
  if (!canSubmit.value) return;
  if (!spotName.value.trim()) {
    error.value = '先写个店名吧';
    return;
  }
  error.value = '';
  // 没点过「自动打点」但写了地址：发布前按文字补一次定位，避免留下没有点位的记录
  if (!location.value && spotAddress.value.trim() && geocodeEnabled()) {
    geoBusy.value = true;
    try {
      const city = spotCity.value.trim();
      const hit =
        (await geocodeAddress(spotAddress.value.trim(), city)) ??
        (spotName.value.trim() ? await geocodeAddress(spotName.value.trim(), city) : null);
      if (hit) {
        location.value = { latitude: hit.latitude, longitude: hit.longitude };
        geoMsg.value = `已定位：${hit.name || hit.address}`;
      }
    } catch {
      // 定位失败不阻断发布，允许记录为未定位
    } finally {
      geoBusy.value = false;
    }
  }
  saving.value = true;
  const payload = {
    spot: {
      id: spotId.value || undefined,
      name: spotName.value.trim(),
      address: spotAddress.value.trim(),
      city: spotCity.value.trim(),
      latitude: location.value?.latitude ?? null,
      longitude: location.value?.longitude ?? null,
      category: category.value,
      pricePerPerson: price.value ? Number(price.value) : null
    },
    verdict: verdict.value,
    rating: rating.value || null,
    content: content.value.trim(),
    media: media.value,
    visibility: visibility.value
  };
  try {
    const saved = props.editing
      ? await updateCheckin(props.editing.id, payload)
      : await createCheckin(payload);
    emit('saved', saved);
  } catch (e) {
    error.value = message(e, '保存失败');
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <transition name="sheet">
    <div v-if="open" class="composer" @click.self="emit('close')">
      <section class="panel" role="dialog" aria-modal="true" :aria-label="title">
        <header class="head">
          <div>
            <p class="eyebrow">TASTE NOTE</p>
            <h2>{{ title }}</h2>
          </div>
          <button type="button" class="close" aria-label="关闭" @click="emit('close')">✕</button>
        </header>

        <div class="scroll">
          <!-- 好店 / 踩雷 -->
          <div class="seg" role="group" aria-label="这次体验如何">
            <button type="button" class="seg-btn good" :class="{ on: verdict === 'good' }" @click="verdict = 'good'">
              <span class="dot"></span> 值得再来
            </button>
            <button type="button" class="seg-btn bad" :class="{ on: verdict === 'bad' }" @click="verdict = 'bad'">
              <span class="dot"></span> 踩雷了
            </button>
          </div>

          <label class="field">
            <span>店名 <i>*</i></span>
            <input v-model="spotName" type="text" maxlength="80" placeholder="例如：巷子口的老面馆" />
          </label>

          <div class="row">
            <label class="field">
              <span>城市</span>
              <input v-model="spotCity" type="text" maxlength="40" placeholder="上海" />
            </label>
            <label class="field">
              <span>人均（元）</span>
              <input v-model="price" type="number" min="0" max="9999" placeholder="可选" />
            </label>
          </div>

          <div class="field">
            <span>地址</span>
            <div class="addr-row">
              <input
                v-model="spotAddress"
                type="text"
                maxlength="200"
                placeholder="路名 / 商场 / 楼层，写清楚更好找"
                @keyup.enter="autoPin"
              />
              <button type="button" class="addr-pin" :disabled="geoBusy" @click="autoPin">
                {{ geoBusy ? '定位中…' : '自动打点' }}
              </button>
            </div>
            <p class="addr-hint" :class="{ ok: location }">
              {{ geoMsg || (location ? '已按文字定位，可展开地图微调' : '写完点「自动打点」，按文字定位，不用手动画地图') }}
            </p>
          </div>

          <div class="map-block">
            <button type="button" class="map-toggle" @click="showMap = !showMap">
              <span>
                <svg viewBox="0 0 24 24" width="13" height="13" aria-hidden="true">
                  <path d="M12 21s7-6.1 7-11a7 7 0 1 0-14 0c0 4.9 7 11 7 11z" fill="none" stroke="currentColor" stroke-width="1.7" />
                  <circle cx="12" cy="10" r="2.6" fill="none" stroke="currentColor" stroke-width="1.7" />
                </svg>
                {{ location ? '查看 / 微调位置' : '在地图上标个位置（可选）' }}
              </span>
              <span class="chev" :class="{ open: showMap }">⌄</span>
            </button>
            <MapPicker
              v-if="showMap"
              v-model="location"
              :city="spotCity"
              :address="spotAddress"
              @address="onPickedAddress"
            />
          </div>

          <div class="field">
            <span>品类</span>
            <div class="chips">
              <button
                v-for="item in FOOD_CATEGORIES"
                :key="item"
                type="button"
                class="chip"
                :class="{ on: category === item }"
                @click="category = category === item ? '' : item"
              >{{ item }}</button>
            </div>
          </div>

          <div class="field">
            <span>评分</span>
            <div class="stars" role="group" aria-label="评分">
              <button
                v-for="n in 5"
                :key="n"
                type="button"
                class="star"
                :class="{ on: n <= rating }"
                :aria-label="`${n} 星`"
                @click="toggleRating(n)"
              >★</button>
              <span class="star-tip">{{ rating ? `${rating} 星` : '点星星打分（可选）' }}</span>
            </div>
          </div>

          <label class="field">
            <span>说点什么</span>
            <textarea
              v-model="content"
              rows="4"
              maxlength="1000"
              placeholder="吃了什么、什么好吃、踩在哪一步…"
            ></textarea>
          </label>

          <div class="field">
            <span>图片 / 视频 <em>最多 9 个</em></span>
            <div class="media-grid">
              <div v-for="(item, index) in media" :key="item.url" class="media-item">
                <video v-if="item.type === 'video'" :src="item.url" muted playsinline preload="metadata"></video>
                <img v-else :src="item.url" alt="" />
                <button type="button" class="media-del" aria-label="移除" @click="removeMedia(index)">✕</button>
                <span v-if="item.type === 'video'" class="media-tag">视频</span>
              </div>
              <button v-if="media.length < 9" type="button" class="media-add" :disabled="uploading" @click="pickFiles">
                <span v-if="uploading">上传中…</span>
                <template v-else>
                  <span class="plus">＋</span>
                  <span>图片 / 视频</span>
                </template>
              </button>
            </div>
            <input ref="fileInput" type="file" accept="image/*,video/*" multiple hidden @change="onFiles" />
          </div>

          <div class="field">
            <span>谁能看到</span>
            <div class="vis">
              <button type="button" class="vis-btn" :class="{ on: visibility === 'public' }" @click="visibility = 'public'">
                <b>公开</b>
                <em>出现在公共广场，别人可以点赞和种草</em>
              </button>
              <button type="button" class="vis-btn" :class="{ on: visibility === 'private' }" @click="visibility = 'private'">
                <b>私有</b>
                <em>只有自己在「我的空间」看得到</em>
              </button>
            </div>
          </div>

          <p v-if="error" class="err">{{ error }}</p>
        </div>

        <footer class="foot">
          <span class="tip">坐标采用 GCJ-02，仅用于展示这家店的位置</span>
          <div class="ops">
            <button type="button" class="btn ghost" @click="emit('close')">取消</button>
            <button type="button" class="btn main" :disabled="!canSubmit" @click="submit">
              {{ saving ? '保存中…' : isEditing ? '保存修改' : '发布' }}
            </button>
          </div>
        </footer>
      </section>
    </div>
  </transition>
</template>

<style scoped>
.composer {
  position: fixed;
  inset: 0;
  z-index: 76;
  display: grid;
  place-items: center;
  padding: 20px;
  background: rgba(20, 14, 10, 0.48);
  backdrop-filter: blur(3px);
}

.panel {
  width: 100%;
  max-width: 560px;
  max-height: min(90vh, 860px);
  display: flex;
  flex-direction: column;
  border: 1px solid var(--line);
  border-radius: 20px;
  background: var(--surface);
  box-shadow: var(--shadow-2);
  overflow: hidden;
}

.head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  padding: 18px 20px 12px;
  border-bottom: 1px solid var(--line);
}

.eyebrow {
  margin: 0 0 4px;
  font-family: var(--font-ui);
  font-size: 9.5px;
  letter-spacing: 3px;
  color: var(--ink-3);
}

.head h2 {
  margin: 0;
  font-size: 20px;
  letter-spacing: 0.5px;
}

.close {
  width: 30px;
  height: 30px;
  border: 1px solid var(--line);
  border-radius: 50%;
  background: transparent;
  color: var(--ink-3);
  font-size: 12px;
  cursor: pointer;
  transition: color 140ms linear, border-color 140ms linear;
}

.close:hover {
  color: var(--ink);
  border-color: var(--line-dash);
}

.scroll {
  padding: 16px 20px 8px;
  overflow-y: auto;
  display: grid;
  gap: 14px;
  scrollbar-width: thin;
}

/* 推荐 / 踩雷 */
.seg {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
  padding: 4px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface-2);
}

.seg-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  padding: 8px 10px;
  border: 0;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12.5px;
  cursor: pointer;
  transition: background 160ms linear, color 160ms linear, box-shadow 200ms var(--ease-out);
}

.seg-btn .dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: currentColor;
  opacity: 0.55;
}

.seg-btn.good.on {
  background: var(--surface);
  color: #c25f36;
  box-shadow: var(--shadow-1);
}

.seg-btn.bad.on {
  background: var(--surface);
  color: #4d6274;
  box-shadow: var(--shadow-1);
}

/* 字段 */
.field {
  display: grid;
  gap: 6px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-2);
}

.field > span {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--ink-3);
}

.field > span i {
  color: #cf5b3d;
  font-style: normal;
}

.field > span em {
  font-style: normal;
  font-size: 10.5px;
  color: var(--ink-3);
}

.field input,
.field textarea {
  width: 100%;
  padding: 9px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface-2);
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 13px;
  outline: none;
  transition: border-color 140ms linear, background 140ms linear;
}

.field input:focus,
.field textarea:focus {
  border-color: rgba(210, 104, 63, 0.55);
  background: var(--surface);
}

.field textarea {
  resize: vertical;
  line-height: 1.75;
  font-family: var(--font-body);
  font-size: 14px;
}

.row {
  display: grid;
  grid-template-columns: 1fr 140px;
  gap: 10px;
}

.addr-row {
  display: flex;
  gap: 8px;
}

.addr-row input {
  flex: 1;
  min-width: 0;
}

.addr-pin {
  flex-shrink: 0;
  padding: 9px 14px;
  border: 1px solid rgba(210, 104, 63, 0.45);
  border-radius: var(--radius-md);
  background: transparent;
  color: #c05c36;
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
  white-space: nowrap;
  transition: background 140ms linear, color 140ms linear, border-color 140ms linear;
}

.addr-pin:hover {
  background: rgba(210, 104, 63, 0.1);
}

.addr-pin:disabled {
  opacity: 0.55;
  cursor: default;
}

.addr-hint {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 11px;
  line-height: 1.6;
  color: var(--ink-3);
}

.addr-hint.ok {
  color: #4b8a5c;
}

.map-block {
  display: grid;
  gap: 8px;
}

.map-toggle {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  padding: 9px 12px;
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
}

.map-toggle > span:first-child {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.chev {
  transition: transform 200ms var(--ease-out);
}

.chev.open {
  transform: rotate(180deg);
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.chip {
  padding: 5px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11.5px;
  cursor: pointer;
  transition: all 140ms linear;
}

.chip:hover {
  border-color: var(--line-dash);
}

.chip.on {
  border-color: rgba(210, 104, 63, 0.5);
  background: rgba(210, 104, 63, 0.1);
  color: #bd5c34;
}

.stars {
  display: flex;
  align-items: center;
  gap: 3px;
}

.star {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--line-dash);
  font-size: 20px;
  line-height: 1;
  cursor: pointer;
  transition: color 140ms linear, transform 160ms var(--ease-pop);
}

.star:hover {
  transform: scale(1.12);
}

.star.on {
  color: #e8a33f;
}

.star-tip {
  margin-left: 8px;
  font-family: var(--font-ui);
  font-size: 11px;
  color: var(--ink-3);
}

/* 媒体 */
.media-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(84px, 1fr));
  gap: 8px;
}

.media-item {
  position: relative;
  aspect-ratio: 1;
  border-radius: var(--radius-sm);
  overflow: hidden;
  border: 1px solid var(--line);
  background: var(--surface-2);
}

.media-item img,
.media-item video {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.media-del {
  position: absolute;
  top: 4px;
  right: 4px;
  width: 18px;
  height: 18px;
  border: 0;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-size: 9px;
  cursor: pointer;
}

.media-tag {
  position: absolute;
  left: 4px;
  bottom: 4px;
  padding: 1px 6px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-family: var(--font-ui);
  font-size: 9.5px;
}

.media-add {
  aspect-ratio: 1;
  display: grid;
  place-items: center;
  gap: 2px;
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 10.5px;
  cursor: pointer;
  transition: border-color 140ms linear, color 140ms linear;
}

.media-add:hover {
  border-color: rgba(210, 104, 63, 0.55);
  color: #bd5c34;
}

.plus {
  font-size: 18px;
  line-height: 1;
}

/* 可见范围 */
.vis {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}

.vis-btn {
  display: grid;
  gap: 3px;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: transparent;
  text-align: left;
  cursor: pointer;
  transition: border-color 140ms linear, background 140ms linear;
}

.vis-btn b {
  font-family: var(--font-ui);
  font-size: 12.5px;
  color: var(--ink-2);
}

.vis-btn em {
  font-family: var(--font-ui);
  font-size: 10.5px;
  font-style: normal;
  line-height: 1.6;
  color: var(--ink-3);
}

.vis-btn.on {
  border-color: rgba(210, 104, 63, 0.5);
  background: rgba(210, 104, 63, 0.07);
}

.vis-btn.on b {
  color: #bd5c34;
}

.err {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 12px;
  color: #c05252;
}

.foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 20px 16px;
  border-top: 1px solid var(--line);
  background: var(--surface);
}

.tip {
  font-family: var(--font-ui);
  font-size: 10.5px;
  color: var(--ink-3);
}

.ops {
  display: flex;
  gap: 8px;
}

.btn {
  padding: 8px 20px;
  border-radius: var(--radius-full);
  border: 1px solid transparent;
  font-family: var(--font-ui);
  font-size: 12.5px;
  cursor: pointer;
}

.btn.ghost {
  border-color: var(--line);
  background: transparent;
  color: var(--ink-2);
}

.btn.main {
  background: linear-gradient(135deg, #d97757, #c05c36);
  border-color: transparent;
  color: #fff;
  box-shadow: 0 6px 18px -6px rgba(192, 92, 54, 0.6);
}

.btn.main:disabled {
  opacity: 0.5;
  cursor: default;
  box-shadow: none;
}

.sheet-enter-active,
.sheet-leave-active {
  transition: opacity 200ms linear;
}

.sheet-enter-active .panel,
.sheet-leave-active .panel {
  transition: transform 260ms var(--ease-pop), opacity 200ms linear;
}

.sheet-enter-from,
.sheet-leave-to {
  opacity: 0;
}

.sheet-enter-from .panel,
.sheet-leave-to .panel {
  transform: translateY(18px) scale(0.97);
  opacity: 0;
}

@media (max-width: 640px) {
  .composer {
    padding: 0;
    align-items: end;
  }
  .panel {
    max-height: 92vh;
    border-radius: 18px 18px 0 0;
  }
  .row,
  .vis {
    grid-template-columns: 1fr;
  }
  .addr-row {
    flex-wrap: wrap;
  }
  .addr-row input {
    flex-basis: 100%;
  }
  .foot {
    flex-wrap: wrap;
  }
  .tip {
    order: 2;
  }
}
</style>
