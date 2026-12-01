<script setup lang="ts">
import { useRouter } from 'vue-router'

const router = useRouter()
</script>

<template>
  <section class="mobile-unsupported">
    <div class="mobile-unsupported__card">
      <h2 class="mobile-unsupported__title">该功能暂未适配手机端</h2>
      <p class="mobile-unsupported__desc">
        移动端目前支持登录、对话与基础设置。工作空间、知识库、工具中心、数据看板等功能请使用电脑浏览器访问。
      </p>
      <div class="mobile-unsupported__actions">
        <el-button type="primary" @click="router.push('/chat')">返回对话</el-button>
        <el-button @click="router.push('/settings')">基础设置</el-button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.mobile-unsupported {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100%;
  padding: var(--ah-space-6) var(--ah-space-4);
}

.mobile-unsupported__card {
  width: 100%;
  max-width: 420px;
  padding: var(--ah-space-6);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  background: var(--ah-color-card);
  box-shadow: var(--ah-shadow-sm);
  text-align: center;
}

.mobile-unsupported__title {
  margin: 0 0 var(--ah-space-3);
  font-size: var(--ah-font-size-lg);
  color: var(--ah-color-text);
}

.mobile-unsupported__desc {
  margin: 0 0 var(--ah-space-5);
  font-size: var(--ah-font-size-sm);
  line-height: 1.7;
  color: var(--ah-color-text-secondary);
}

.mobile-unsupported__actions {
  display: flex;
  justify-content: center;
  gap: var(--ah-space-3);
  flex-wrap: wrap;
}
</style>
