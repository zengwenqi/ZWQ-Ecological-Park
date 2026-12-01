<script setup lang="ts">
import { computed } from 'vue'
import { enabledModules } from '@/shell/modules'
import { switchTab } from '@/core/routes'

const props = defineProps<{ active: string }>()

const tabs = computed(() => enabledModules.map((item) => ({ id: item.id, title: item.title, ...item.tab })))

function go(id: string, route: string) {
  if (id === props.active) return
  switchTab(route)
}
</script>

<template>
  <view class="ah-tabbar">
    <view
      v-for="tab in tabs"
      :key="tab.id"
      class="ah-tabbar__item"
      :class="{ 'ah-tabbar__item--active': tab.id === active }"
      :hover-stay-time="60"
      @tap="go(tab.id, tab.route)"
    >
      <text class="ah-tabbar__icon">{{ tab.icon }}</text>
      <text class="ah-tabbar__label">{{ tab.title }}</text>
    </view>
  </view>
</template>

<style scoped lang="scss">
.ah-tabbar {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 20;
  display: flex;
  align-items: stretch;
  height: calc(56px + var(--ah-safe-bottom));
  padding-bottom: var(--ah-safe-bottom);
  background: var(--ah-chrome);
  border-top: 1px solid var(--ah-line);
  backdrop-filter: blur(10px);
}

.ah-tabbar__item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  min-height: 44px;
  color: var(--ah-ink-3);
}

.ah-tabbar__item--active {
  color: var(--ah-brand);
}

.ah-tabbar__icon {
  font-size: 18px;
  line-height: 1.2;
}

.ah-tabbar__label {
  font-size: 11px;
  line-height: 1.4;
}
</style>
