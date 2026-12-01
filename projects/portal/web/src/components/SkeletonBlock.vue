<script setup lang="ts">
import { computed } from 'vue';

const props = withDefaults(
  defineProps<{
    width?: string;
    height?: string;
    radius?: string;
  }>(),
  {
    width: '100%',
    height: '14px',
    radius: '6px'
  }
);

const style = computed(() => ({
  width: props.width,
  height: props.height,
  borderRadius: props.radius
}));
</script>

<template>
  <span class="skeleton" :style="style" aria-hidden="true"></span>
</template>

<style scoped>
.skeleton {
  display: block;
  background: linear-gradient(
    100deg,
    var(--surface) 20%,
    var(--surface-2) 40%,
    var(--surface) 60%
  );
  background-size: 220% 100%;
  animation: shimmer 1.4s ease-in-out infinite;
}

@keyframes shimmer {
  from {
    background-position: 120% 0;
  }
  to {
    background-position: -120% 0;
  }
}

@media (prefers-reduced-motion: reduce) {
  .skeleton {
    animation: none;
  }
}
</style>
