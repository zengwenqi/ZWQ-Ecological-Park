<script setup lang="ts">
withDefaults(
  defineProps<{
    label: string
    type?: 'primary' | 'ghost' | 'text'
    size?: 'normal' | 'small'
    block?: boolean
    disabled?: boolean
    loading?: boolean
  }>(),
  { type: 'primary', size: 'normal', block: false, disabled: false, loading: false },
)

const emit = defineEmits<{ (e: 'tap'): void }>()

function onTap() {
  emit('tap')
}
</script>

<template>
  <view
    class="ah-btn"
    :class="[`ah-btn--${type}`, `ah-btn--${size}`, { 'ah-btn--block': block, 'ah-btn--disabled': disabled || loading }]"
    hover-class="ah-btn--active"
    :hover-stay-time="60"
    @tap="!disabled && !loading && onTap()"
  >
    <text v-if="loading" class="ah-btn__spinner">···</text>
    <text class="ah-btn__label">{{ label }}</text>
  </view>
</template>

<style scoped lang="scss">
.ah-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-width: 88px;
  height: 44px;
  padding: 0 18px;
  border-radius: 10px;
  font-size: 15px;
  font-weight: 500;
}

.ah-btn--small {
  height: 36px;
  min-width: 64px;
  padding: 0 14px;
  font-size: 13px;
}

.ah-btn--block {
  display: flex;
  width: 100%;
}

.ah-btn--primary {
  background: var(--ah-brand);
  color: #fff;
}

.ah-btn--ghost {
  background: var(--ah-card);
  color: var(--ah-ink);
  border: 1px solid var(--ah-line);
}

.ah-btn--text {
  min-width: 0;
  padding: 0 8px;
  background: transparent;
  color: var(--ah-brand);
}

.ah-btn--active {
  opacity: 0.82;
}

.ah-btn--disabled {
  opacity: 0.5;
}

.ah-btn__spinner {
  font-size: 13px;
}
</style>
