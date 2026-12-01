<script setup lang="ts">
import { computed } from 'vue';

const props = withDefaults(defineProps<{ name: string; size?: number }>(), { size: 18 });

const PATHS: Record<string, string[]> = {
  arrow: ['M4 12h15', 'M13 6l6 6-6 6'],
  back: ['M20 12H5', 'M11 6l-6 6 6 6'],
  check: ['M4.5 12.5l4.5 4.5L19.5 6.5'],
  shield: ['M12 3.2l7 2.9v5.7c0 4.4-2.9 7.3-7 8.9-4.1-1.6-7-4.5-7-8.9V6.1l7-2.9z'],
  key: ['M15 6.2a2.9 2.9 0 1 0 0 5.8 2.9 2.9 0 0 0 0-5.8z', 'M12.9 11.4l-8 8', 'M4.9 15.4v3.7h3.7'],
  laptop: ['M4 6.5h16v9H4z', 'M2.5 18.5h19'],
  phone: ['M8 3.5h8A1.5 1.5 0 0 1 17.5 5v14a1.5 1.5 0 0 1-1.5 1.5H8A1.5 1.5 0 0 1 6.5 19V5A1.5 1.5 0 0 1 8 3.5z', 'M11 17.5h2'],
  logout: ['M15 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h7a2 2 0 0 0 2-2v-2', 'M10 12h10', 'M17 9l3 3-3 3'],
  external: ['M14 4h6v6', 'M20 4l-8.5 8.5', 'M18 14v4a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4'],
  copy: [
    'M9 9h9a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2z',
    'M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1'
  ],
  mail: ['M3.5 6.5h17v11h-17z', 'M3.5 7l8.5 6 8.5-6'],
  user: ['M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8z', 'M4.5 20.5c1.2-3.6 4-5.5 7.5-5.5s6.3 1.9 7.5 5.5'],
  lock: ['M6 10.5h12v9H6z', 'M8.5 10.5V8a3.5 3.5 0 0 1 7 0v2.5'],
  clock: ['M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17z', 'M12 7.5V12l3 2'],
  grid: ['M4 4h7v7H4z', 'M13 4h7v7h-7z', 'M4 13h7v7H4z', 'M13 13h7v7h-7z'],
  spark: ['M12 3v4', 'M12 17v4', 'M3 12h4', 'M17 12h4', 'M6 6l2.5 2.5', 'M15.5 15.5L18 18', 'M18 6l-2.5 2.5', 'M8.5 15.5L6 18'],
  warning: ['M12 4l9 16H3z', 'M12 10v4', 'M12 17h.01'],
  refresh: ['M20 12a8 8 0 1 1-2.6-5.9', 'M20 4v5h-5'],
  id: [
    'M3.5 5.5h17v13h-17z',
    'M8 12a2 2 0 1 0 0-4 2 2 0 0 0 0 4z',
    'M5.5 16c.7-1.7 1.9-2.5 2.5-2.5s1.8.8 2.5 2.5',
    'M13 10h4',
    'M13 13.5h4'
  ]
};

const paths = computed(() => PATHS[props.name] ?? []);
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
    <path v-for="(d, index) in paths" :key="index" :d="d" />
  </svg>
</template>
