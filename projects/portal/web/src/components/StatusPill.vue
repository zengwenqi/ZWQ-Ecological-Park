<script setup lang="ts">
import { computed } from 'vue';
import { statusLabel, statusTone } from '@/utils/format';

const props = defineProps<{ status: string }>();

const tone = computed(() => statusTone(props.status));
const label = computed(() => statusLabel(props.status));
</script>

<template>
  <span class="status-pill" :class="`tone-${tone}`">
    <span class="dot" aria-hidden="true"></span>
    <span>{{ label }}</span>
  </span>
</template>

<style scoped>
.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 2px 9px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.7;
  white-space: nowrap;
}

.dot {
  width: 6px;
  height: 6px;
  flex: none;
  border-radius: 50%;
  background: currentColor;
}

.tone-active {
  /* 与 ink 混合，保证浅色主题下浅 accent 也有足够对比度 */
  color: color-mix(in srgb, var(--accent) 45%, var(--ink));
  border-color: color-mix(in srgb, var(--accent) 38%, transparent);
  background: color-mix(in srgb, var(--accent) 10%, transparent);
}

.tone-wip {
  color: color-mix(in srgb, var(--warn) 82%, var(--ink));
  border-color: color-mix(in srgb, var(--warn) 32%, transparent);
  background: color-mix(in srgb, var(--warn) 8%, transparent);
}

.tone-archived {
  color: var(--ink-3);
}

.tone-planned {
  color: var(--ink-2);
  border-style: dashed;
}
</style>
