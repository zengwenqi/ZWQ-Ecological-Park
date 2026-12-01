<script setup lang="ts">
import { onBeforeUnmount, watch } from 'vue'
import { useAppStore } from '@/stores/app'
import { anyPending } from '@/composables/useActionLoading'

const appStore = useAppStore()

let transitionTimer: number | undefined

/** 同时写入 dark 类，保证 Element Plus 暗色变量与应用自定义主题同步 */
function applyTheme(isDark: boolean, animate: boolean): void {
  const root = document.documentElement
  if (animate) {
    root.classList.add('theme-transition')
    window.clearTimeout(transitionTimer)
    transitionTimer = window.setTimeout(() => {
      root.classList.remove('theme-transition')
    }, 320)
  }
  root.classList.toggle('theme-dark', isDark)
  root.classList.toggle('dark', isDark)
}

watch(
  () => appStore.theme,
  (theme) => applyTheme(theme === 'dark', true),
  { immediate: true },
)

onBeforeUnmount(() => {
  window.clearTimeout(transitionTimer)
})
</script>

<template>
  <!-- 全局操作进度条：任一异步操作进行中时出现在顶部，不影响点击 -->
  <transition name="ah-indicator">
    <div v-if="anyPending" class="ah-action-indicator" aria-hidden="true">
      <span class="ah-action-indicator__bar" />
    </div>
  </transition>

  <router-view v-slot="{ Component }">
    <transition name="layout-fade" mode="out-in">
      <component :is="Component" />
    </transition>
  </router-view>
</template>
