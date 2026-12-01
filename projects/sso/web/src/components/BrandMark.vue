<script setup lang="ts">
withDefaults(defineProps<{ size?: number }>(), { size: 32 });
</script>

<template>
  <span class="mark" :style="{ width: `${size}px`, height: `${size}px` }">
    <svg viewBox="0 0 24 24" :width="size * 0.6" :height="size * 0.6" aria-hidden="true">
      <rect x="3" y="3" width="7.5" height="7.5" fill="none" stroke="currentColor" stroke-width="1.4" />
      <rect
        x="13.5"
        y="13.5"
        width="7.5"
        height="7.5"
        fill="none"
        stroke="currentColor"
        stroke-width="1.4"
      />
      <path d="M10.5 10.5 13.5 13.5" stroke="currentColor" stroke-width="1.4" />
      <path d="M13.5 10.5h3.2M10.5 13.5v3.2" stroke="currentColor" stroke-width="1.4" opacity="0.55" />
    </svg>
  </span>
</template>

<style scoped>
.mark {
  display: grid;
  place-items: center;
  border-radius: 10px;
  background: var(--signal-soft);
  color: var(--signal);
  flex: none;
}
</style>
