<script setup lang="ts">
withDefaults(defineProps<{ padding?: string }>(), { padding: '14px' })
</script>

<template>
  <view class="ah-card" :style="{ padding }">
    <slot />
  </view>
</template>

<style scoped lang="scss">
.ah-card {
  background: var(--ah-card);
  border-radius: var(--ah-radius);
  box-shadow: var(--ah-shadow);
}
</style>
