<script setup lang="ts">
import { useRouter } from 'vue-router'

const router = useRouter()
</script>

<template>
  <div class="error-page">
    <p class="error-page__code">404</p>
    <h1 class="error-page__title">页面不存在</h1>
    <p class="error-page__desc text-secondary">
      你访问的页面不存在或已被移除，请检查地址后重试。
    </p>
    <el-button type="primary" @click="router.replace('/chat')">返回首页</el-button>
  </div>
</template>

<style scoped>
.error-page {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--ah-space-3);
  min-height: 100%;
  padding: var(--ah-space-8);
  text-align: center;
}

.error-page__code {
  font-size: 48px;
  line-height: 1;
  font-weight: 700;
  color: var(--ah-color-brand);
}

.error-page__title {
  font-size: 20px;
  font-weight: 600;
}

.error-page__desc {
  max-width: 420px;
}
</style>
