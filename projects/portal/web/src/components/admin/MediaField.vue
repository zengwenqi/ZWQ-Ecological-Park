<script setup lang="ts">
/**
 * 媒体字段：预览 + 选择 + alt/说明/版权/比例/焦点。
 * 内容里存资产引用，打开弹窗选图，无需手填 URL。
 */
import { computed, ref } from 'vue';
import type { MediaAsset, MediaRef } from '../../api/types';
import { assetToRef, isVideoRef, mediaSrc, ratioToCss } from '../../utils/media';
import MediaPicker from './MediaPicker.vue';

const props = withDefaults(
  defineProps<{
    modelValue?: MediaRef | null;
    mediaKind?: 'image' | 'any';
    label?: string;
    hint?: string;
  }>(),
  { modelValue: null, mediaKind: 'any', label: '媒体', hint: '' }
);

const emit = defineEmits<{
  (event: 'update:modelValue', value: MediaRef | null): void;
}>();

const pickerOpen = ref(false);
const copied = ref(false);

const current = computed(() => props.modelValue ?? null);
const previewUrl = computed(() => mediaSrc(current.value));
const isVideo = computed(() => isVideoRef(current.value));
const focalX = computed(() => current.value?.focal?.x ?? 0.5);
const focalY = computed(() => current.value?.focal?.y ?? 0.5);
const previewStyle = computed(() => {
  const ratio = ratioToCss(current.value?.ratio);
  return ratio ? { aspectRatio: ratio } : { aspectRatio: '16 / 9' };
});

const ratios = [
  { label: '自适应', value: '' },
  { label: '16:9 横屏', value: '16:9' },
  { label: '4:3 常规', value: '4:3' },
  { label: '1:1 方形', value: '1:1' },
  { label: '3:4 竖版', value: '3:4' },
  { label: '21:9 电影', value: '21:9' }
];

function patch(part: Partial<MediaRef>): void {
  emit('update:modelValue', { ...(current.value ?? {}), ...part });
}

function choose(asset: MediaAsset): void {
  const next = assetToRef(asset);
  emit('update:modelValue', {
    ...next,
    alt: current.value?.alt || next.alt || '',
    ratio: current.value?.ratio ?? null,
    decorative: current.value?.decorative ?? null
  });
  pickerOpen.value = false;
}

function clear(): void {
  emit('update:modelValue', null);
}

function setFocal(event: MouseEvent): void {
  const target = event.currentTarget as HTMLElement;
  const rect = target.getBoundingClientRect();
  const x = Math.min(1, Math.max(0, (event.clientX - rect.left) / rect.width));
  const y = Math.min(1, Math.max(0, (event.clientY - rect.top) / rect.height));
  patch({ focal: { x: Number(x.toFixed(3)), y: Number(y.toFixed(3)) } });
}

async function copyUrl(): Promise<void> {
  if (!previewUrl.value) {
    return;
  }
  try {
    await navigator.clipboard.writeText(previewUrl.value);
    copied.value = true;
    window.setTimeout(() => (copied.value = false), 1600);
  } catch {
    copied.value = false;
  }
}
</script>

<template>
  <div class="media-field">
    <div class="media-field-head">
      <span class="media-field-label">{{ label }}</span>
      <span v-if="current?.asset" class="mono media-asset-id">{{ current.asset }}</span>
    </div>

    <div v-if="current" class="media-field-body">
      <div class="media-preview" :style="previewStyle" @click="setFocal">
        <video v-if="isVideo" :src="previewUrl" muted playsinline preload="metadata"></video>
        <img v-else :src="previewUrl" alt="" />
        <span
          class="media-focal-pin"
          :style="{ left: `${focalX * 100}%`, top: `${focalY * 100}%` }"
          aria-hidden="true"
        ></span>
        <span class="media-focal-hint">点击画面设置焦点</span>
      </div>

      <div class="media-fields">
        <label class="media-control">
          <span>替代文本</span>
          <input
            class="admin-input"
            :value="current.alt ?? ''"
            maxlength="300"
            placeholder="描述画面内容，供无障碍与分享使用"
            @input="patch({ alt: ($event.target as HTMLInputElement).value })"
          />
        </label>
        <label class="media-control">
          <span>图片说明</span>
          <input
            class="admin-input"
            :value="current.caption ?? ''"
            maxlength="300"
            placeholder="展示在图片下方，可留空"
            @input="patch({ caption: ($event.target as HTMLInputElement).value })"
          />
        </label>
        <div class="media-row">
          <label class="media-control">
            <span>版权 / 摄影</span>
            <input
              class="admin-input"
              :value="current.credit ?? ''"
              maxlength="120"
              placeholder="例如：摄影 / 曾文琪"
              @input="patch({ credit: ($event.target as HTMLInputElement).value })"
            />
          </label>
          <label class="media-control">
            <span>建议比例</span>
            <select
              class="admin-select"
              :value="current.ratio ?? ''"
              @change="patch({ ratio: ($event.target as HTMLSelectElement).value || null })"
            >
              <option v-for="item in ratios" :key="item.value" :value="item.value">{{ item.label }}</option>
            </select>
          </label>
        </div>

        <div class="media-row media-row-actions">
          <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" @click="pickerOpen = true">
            更换素材
          </button>
          <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" @click="copyUrl">
            {{ copied ? '已复制' : '复制地址' }}
          </button>
          <button type="button" class="admin-btn admin-btn-danger admin-btn-sm" @click="clear">移除</button>
          <label class="media-decorative">
            <input
              type="checkbox"
              :checked="Boolean(current.decorative)"
              @change="patch({ decorative: ($event.target as HTMLInputElement).checked })"
            />
            纯装饰图
          </label>
        </div>
      </div>
    </div>

    <button v-else type="button" class="media-empty" @click="pickerOpen = true">
      <span>未选择素材</span>
      <span class="media-empty-action">从媒体库选择</span>
    </button>

    <small v-if="hint" class="media-hint">{{ hint }}</small>

    <MediaPicker
      v-if="pickerOpen"
      :kind="mediaKind"
      :title="mediaKind === 'image' ? '选择图片' : '选择图片或视频'"
      @close="pickerOpen = false"
      @select="choose"
    />
  </div>
</template>

<style scoped>
.media-field {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.media-field-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.media-field-label {
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: var(--ink-3);
}

.media-asset-id {
  overflow: hidden;
  max-width: 50%;
  color: var(--ink-3);
  font-size: 9px;
  text-overflow: ellipsis;
  white-space: nowrap;
  opacity: 0.7;
}

.media-field-body {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  align-items: flex-start;
}

.media-preview {
  position: relative;
  flex: 0 0 210px;
  width: 210px;
  overflow: hidden;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
  cursor: crosshair;
}

.media-preview img,
.media-preview video {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
  pointer-events: none;
}

.media-focal-pin {
  position: absolute;
  width: 12px;
  height: 12px;
  margin: -6px 0 0 -6px;
  border: 2px solid #fff;
  border-radius: 50%;
  background: color-mix(in srgb, var(--accent) 80%, #fff);
  box-shadow: 0 0 0 2px rgba(0, 0, 0, 0.35);
  pointer-events: none;
}

.media-focal-hint {
  position: absolute;
  right: 6px;
  bottom: 6px;
  padding: 2px 6px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-size: 9px;
  pointer-events: none;
}

.media-fields {
  display: flex;
  flex: 1 1 280px;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.media-control {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  color: var(--ink-3);
  font-size: 11px;
}

.media-row {
  display: flex;
  gap: 10px;
  min-width: 0;
}

.media-row > .media-control {
  flex: 1 1 0;
}

.media-row-actions {
  flex-wrap: wrap;
  align-items: center;
}

.media-decorative {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--ink-3);
  font-size: 11px;
}

.media-empty {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 18px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
  color: var(--ink-3);
  font-size: 12px;
  text-align: left;
}

.media-empty-action {
  color: var(--accent);
}

.media-hint {
  color: var(--ink-3);
  font-size: 11px;
}

@media (max-width: 760px) {
  .media-preview {
    flex-basis: 100%;
    width: 100%;
  }
}
</style>
