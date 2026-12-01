<script setup lang="ts">
/**
 * 前台图片：自动 srcset / sizes、首屏优先、比例占位与焦点裁切。
 * 未选择素材时渲染主色占位，避免裂版。
 */
import { computed } from 'vue';
import type { MediaRef } from '../api/types';
import { focalStyle, mediaAlt, mediaSrc, mediaSrcset, ratioToCss } from '../utils/media';

const props = withDefaults(
  defineProps<{
    media?: MediaRef | null;
    alt?: string;
    sizes?: string;
    priority?: boolean;
    ratio?: string | null;
    fit?: 'cover' | 'contain' | 'scale-down';
  }>(),
  { alt: '', sizes: '100vw', priority: false, ratio: null, fit: 'cover' }
);

const src = computed(() => mediaSrc(props.media));
const srcset = computed(() => mediaSrcset(props.media));
const resolvedAlt = computed(() => mediaAlt(props.media, props.alt));
const boxStyle = computed(() => {
  const ratio = ratioToCss(props.ratio) ?? ratioToCss(props.media?.ratio)
    ?? (props.media?.width && props.media?.height
      ? `${props.media.width} / ${props.media.height}`
      : undefined);
  return ratio ? { aspectRatio: ratio } : {};
});
const imageStyle = computed(() => ({
  ...focalStyle(props.media),
  objectFit: props.fit
}));
</script>

<template>
  <figure v-if="src" class="portal-image" :style="{ ...boxStyle, background: media?.dominant || undefined }">
    <img
      :src="src"
      :srcset="srcset || undefined"
      :sizes="srcset ? sizes : undefined"
      :alt="resolvedAlt"
      :width="media?.width ?? undefined"
      :height="media?.height ?? undefined"
      :loading="priority ? 'eager' : 'lazy'"
      :fetchpriority="priority ? 'high' : 'auto'"
      decoding="async"
      :style="imageStyle"
    />
  </figure>
  <div v-else class="portal-image portal-image-empty" :style="boxStyle">
    <slot />
  </div>
</template>

<style scoped>
.portal-image {
  position: relative;
  display: block;
  overflow: hidden;
  margin: 0;
  border-radius: inherit;
  background: var(--surface-2);
}

.portal-image img {
  display: block;
  width: 100%;
  height: 100%;
  min-height: 100%;
}

.portal-image-empty {
  display: grid;
  place-items: center;
  border: 1px dashed var(--line-strong);
  color: var(--ink-3);
  font-size: 12px;
}
</style>
