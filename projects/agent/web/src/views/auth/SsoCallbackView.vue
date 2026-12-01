<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '@/api/errors'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const errorMessage = ref('')

function resolveRedirect(): string {
  const redirect = route.query.redirect
  if (typeof redirect === 'string' && redirect.startsWith('/') && !redirect.startsWith('//')) {
    return redirect
  }
  return '/chat'
}

function describe(error: unknown): string {
  if (error instanceof ApiError) {
    return error.message
  }
  return error instanceof Error && error.message ? error.message : '统一身份登录失败，请重试'
}

onMounted(async () => {
  const ticket = route.query.ticket
  if (typeof ticket !== 'string' || !ticket) {
    errorMessage.value = '登录票据缺失，请重新发起登录'
    return
  }
  try {
    await authStore.exchangeSso(ticket)
    // replace 避免用户回退到带 ticket 的地址
    await router.replace(resolveRedirect())
  } catch (error) {
    errorMessage.value = describe(error)
  }
})
</script>

<template>
  <div class="callback">
    <header class="callback__header">
      <h1 class="callback__title">{{ errorMessage ? '登录未完成' : '正在登录' }}</h1>
      <p class="callback__desc">
        {{ errorMessage || '统一身份校验通过，正在为你建立会话…' }}
      </p>
    </header>

    <div v-if="!errorMessage" class="callback__spinner" aria-hidden="true"></div>

    <router-link v-else class="callback__back" to="/login">返回登录页</router-link>
  </div>
</template>

<style scoped>
.callback {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}

.callback__header {
  margin-bottom: 26px;
}

.callback__title {
  font-size: 21px;
  line-height: 30px;
  font-weight: 600;
  color: var(--ah-color-text-primary);
}

.callback__desc {
  margin-top: 6px;
  font-size: 13px;
  line-height: 20px;
  color: var(--ah-color-text-secondary);
}

.callback__spinner {
  width: 28px;
  height: 28px;
  border: 2px solid var(--ah-color-border);
  border-top-color: var(--ah-color-brand);
  border-radius: 50%;
  animation: callback-spin 0.8s linear infinite;
}

.callback__back {
  font-size: 13px;
  color: var(--ah-color-brand);
  text-decoration: none;
}

.callback__back:hover {
  opacity: 0.82;
}

@keyframes callback-spin {
  to {
    transform: rotate(360deg);
  }
}
</style>
