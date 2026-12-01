<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'

const route = useRoute()
const router = useRouter()

const title = computed(() => route.meta.title ?? '页面')
const currentPath = computed(() => route.path)
</script>

<template>
  <div class="page placeholder">
    <h1 class="placeholder__title">{{ title }}</h1>
    <p class="placeholder__status">页面建设中</p>
    <p class="placeholder__desc text-secondary">该页面将在后续步骤实现</p>
    <p class="placeholder__path">
      当前路由：<code>{{ currentPath }}</code>
    </p>
    <el-button type="primary" @click="router.push('/chat')">返回对话</el-button>
  </div>
</template>

<style scoped>
.placeholder {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--ah-space-3);
  max-width: 720px;
}

.placeholder__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
}

.placeholder__status {
  padding: 2px var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  border-radius: var(--ah-radius-sm);
}

.placeholder__path {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.placeholder__path code {
  padding: 2px var(--ah-space-1);
  font-family: var(--ah-font-mono);
  font-size: var(--ah-font-size-sm);
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-sm);
}
</style>
