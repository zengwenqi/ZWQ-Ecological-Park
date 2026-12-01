<script setup lang="ts">
import { useAppStore } from '@/stores/app'

const appStore = useAppStore()
</script>

<template>
  <footer class="status-bar">
    <span>开发环境 · v0.1.0 · 自动模式</span>
    <span class="status-bar__network">
      <i class="status-bar__dot" :class="{ 'is-offline': !appStore.online }" />
      {{ appStore.online ? '在线' : '离线' }}
    </span>
  </footer>
</template>

<style scoped>
.status-bar {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: space-between;
  height: var(--ah-statusbar-height);
  padding: 0 var(--ah-space-5);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
  background: var(--ah-color-topbar);
  backdrop-filter: saturate(180%) blur(14px);
  -webkit-backdrop-filter: saturate(180%) blur(14px);
  border-top: 1px solid var(--ah-color-border);
}

.status-bar__network {
  display: inline-flex;
  align-items: center;
  gap: var(--ah-space-1);
}

.status-bar__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--ah-color-success);
}

.status-bar__dot.is-offline {
  background: var(--ah-color-danger);
}
</style>
