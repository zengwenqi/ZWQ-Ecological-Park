<script setup lang="ts">
/**
 * 天气图标：黑白线条风格，按后端给的天气分组渲染。
 * 分组：clear / partly / cloudy / rain / snow / thunder / fog
 */
withDefaults(defineProps<{ group?: string; size?: number }>(), {
  group: 'partly',
  size: 18
});

/** 雨天云 + 斜雨线 */
const CLOUD = 'M7 16.2h9.4a3.2 3.2 0 0 0 .2-6.4A4.8 4.8 0 0 0 7.2 10.7 2.9 2.9 0 0 0 7 16.2z';
</script>

<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    stroke-width="1.6"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
  >
    <template v-if="group === 'clear'">
      <circle cx="12" cy="12" r="4.1" />
      <path d="M12 2.6v2.1M12 19.3v2.1M2.6 12h2.1M19.3 12h2.1M5.3 5.3l1.5 1.5M17.2 17.2l1.5 1.5M18.7 5.3l-1.5 1.5M6.8 17.2l-1.5 1.5" />
    </template>

    <template v-else-if="group === 'partly'">
      <circle cx="8.3" cy="8" r="2.7" />
      <path d="M8.3 2.9v1.5M3.2 8h1.5M4.7 4.4l1 1" />
      <path d="M9.6 18.4h8.9a3.1 3.1 0 0 0 .2-6.2 4.6 4.6 0 0 0-8.9-.6 2.9 2.9 0 0 0-.2 6.8z" />
    </template>

    <template v-else-if="group === 'rain'">
      <path :d="CLOUD" />
      <path d="M8.6 18.6l-1 2.1M12.2 18.6l-1 2.1M15.8 18.6l-1 2.1" />
    </template>

    <template v-else-if="group === 'snow'">
      <path :d="CLOUD" />
      <path d="M8.4 19.1h.01M12 19.4h.01M15.6 19.1h.01" stroke-width="2.4" />
      <path d="M8.4 21.4h.01M15.6 21.4h.01" stroke-width="2.4" />
    </template>

    <template v-else-if="group === 'thunder'">
      <path :d="CLOUD" />
      <path d="M12.6 17.4l-2 3.1h2.6l-1.6 2.4" />
    </template>

    <template v-else-if="group === 'fog'">
      <path :d="CLOUD" />
      <path d="M7.4 19.4h9.2M9.6 21.6h5.6" />
    </template>

    <template v-else>
      <path :d="CLOUD" />
    </template>
  </svg>
</template>
