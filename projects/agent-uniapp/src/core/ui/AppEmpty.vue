<script setup lang="ts">
withDefaults(defineProps<{ text?: string; actionText?: string }>(), {
  text: '这里还没有内容',
  actionText: '',
})

const emit = defineEmits<{ (e: 'action'): void }>()
</script>

<template>
  <view class="ah-empty">
    <text class="ah-empty__icon">◌</text>
    <text class="ah-empty__text">{{ text }}</text>
    <view v-if="actionText" class="ah-empty__action" @tap="emit('action')">
      <text>{{ actionText }}</text>
    </view>
  </view>
</template>

<style scoped lang="scss">
.ah-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 48px 16px;
  color: var(--ah-ink-3);
}

.ah-empty__icon {
  font-size: 32px;
  line-height: 1;
}

.ah-empty__text {
  font-size: 14px;
  text-align: center;
}

.ah-empty__action {
  margin-top: 6px;
  padding: 10px 18px;
  border-radius: 999px;
  background: var(--ah-brand-soft);
  color: var(--ah-brand);
  font-size: 14px;
}
</style>
