<script setup lang="ts">
withDefaults(defineProps<{ message: string; retryText?: string }>(), { retryText: '重新加载' })

const emit = defineEmits<{ (e: 'retry'): void }>()
</script>

<template>
  <view class="ah-error">
    <text class="ah-error__text">{{ message }}</text>
    <view class="ah-error__retry" @tap="emit('retry')">
      <text>{{ retryText }}</text>
    </view>
  </view>
</template>

<style scoped lang="scss">
.ah-error {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 40px 16px;
}

.ah-error__text {
  font-size: 14px;
  color: var(--ah-ink-3);
  text-align: center;
}

.ah-error__retry {
  padding: 10px 20px;
  border-radius: 999px;
  border: 1px solid var(--ah-line);
  background: var(--ah-card);
  color: var(--ah-brand);
  font-size: 14px;
}
</style>
