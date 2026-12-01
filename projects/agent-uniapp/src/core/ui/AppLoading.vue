<script setup lang="ts">
withDefaults(defineProps<{ text?: string }>(), { text: '加载中…' })
</script>

<template>
  <view class="ah-loading">
    <view class="ah-loading__dot" />
    <text class="ah-loading__text">{{ text }}</text>
  </view>
</template>

<style scoped lang="scss">
.ah-loading {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 32px 16px;
  color: var(--ah-ink-3);
}

.ah-loading__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--ah-brand);
  animation: ah-pulse 0.9s ease-in-out infinite alternate;
}

.ah-loading__text {
  font-size: 14px;
}

@keyframes ah-pulse {
  from {
    opacity: 0.3;
    transform: scale(0.8);
  }
  to {
    opacity: 1;
    transform: scale(1);
  }
}
</style>
