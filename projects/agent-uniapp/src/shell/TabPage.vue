<script setup lang="ts">
import TabBar from './tabbar/TabBar.vue'

defineProps<{ active: string }>()
</script>

<template>
  <view class="ah-tab-page">
    <slot />
    <view class="ah-tabbar-space" />
    <TabBar :active="active" />
  </view>
</template>

<style scoped lang="scss">
.ah-tab-page {
  min-height: 100vh;
  overflow-x: clip;
}
</style>
