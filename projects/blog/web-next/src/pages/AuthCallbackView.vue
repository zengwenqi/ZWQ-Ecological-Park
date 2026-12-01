<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { exchangeSsoTicket, message } from '@/lib/auth';

const router = useRouter();
const state = ref<'working' | 'error'>('working');
const detail = ref('');

onMounted(async () => {
  const params = new URLSearchParams(location.search);
  const error = params.get('error');
  const ticket = params.get('ticket');
  const redirect = params.get('redirect') || '/';

  if (error) {
    state.value = 'error';
    detail.value = decodeURIComponent(error);
    return;
  }
  if (!ticket) {
    state.value = 'error';
    detail.value = '登录回调缺少票据，请重新登录';
    return;
  }
  try {
    await exchangeSsoTicket(ticket);
    router.replace(redirect.startsWith('/') ? redirect : '/');
  } catch (e) {
    state.value = 'error';
    detail.value = message(e, '登录未完成，请重新登录');
  }
});
</script>

<template>
  <section class="cb">
    <div class="cb-card">
      <template v-if="state === 'working'">
        <span class="cb-ring" aria-hidden="true"></span>
        <h1>正在完成登录</h1>
        <p>正在与统一身份核对你的账号，马上就好。</p>
      </template>
      <template v-else>
        <span class="cb-bang" aria-hidden="true">!</span>
        <h1>登录没有完成</h1>
        <p>{{ detail }}</p>
        <RouterLink class="cb-btn" to="/login">重新登录</RouterLink>
      </template>
    </div>
  </section>
</template>

<style scoped>
.cb {
  display: grid;
  place-items: center;
  min-height: calc(100vh - var(--header-h) - 200px);
  padding-block: var(--sp-6) var(--sp-8);
}
.cb-card {
  width: min(360px, 100%);
  padding: 34px 30px;
  border-radius: var(--radius-lg);
  border: 1px solid var(--line);
  background: var(--surface);
  box-shadow: var(--shadow-2);
  text-align: center;
  font-family: var(--font-ui);
}
.cb-card h1 {
  margin: 18px 0 8px;
  font-size: 18px;
  font-weight: 600;
  color: var(--ink-1);
}
.cb-card p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ink-3);
}
.cb-ring {
  width: 30px;
  height: 30px;
  margin: 0 auto;
  border-radius: 50%;
  border: 2px solid var(--line);
  border-top-color: var(--accent);
  display: block;
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
.cb-bang {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  margin: 0 auto;
  border-radius: 50%;
  background: rgba(220, 90, 90, 0.12);
  color: #d05a5a;
  font-weight: 700;
}
.cb-btn {
  display: inline-block;
  margin-top: 18px;
  padding: 8px 18px;
  border-radius: var(--radius-full);
  background: var(--ink-1);
  color: var(--surface);
  font-size: 12.5px;
  text-decoration: none;
}
</style>
