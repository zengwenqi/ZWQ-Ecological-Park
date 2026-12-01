<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { loadSsoStatus, ssoEnabled, startSso } from '@/lib/auth';

const router = useRouter();
const loading = ref(false);

const redirect = computed(() => {
  const next = new URLSearchParams(location.search).get('next') || '/';
  return next.startsWith('/') ? next : '/';
});

function go() {
  router.push(redirect.value);
}

function ssoLogin() {
  loading.value = true;
  startSso(redirect.value);
}

onMounted(() => void loadSsoStatus());
</script>

<template>
  <div class="lp">
    <div class="lp-sso">
      <button v-if="ssoEnabled" class="lp-submit lp-sso-btn" type="button" :disabled="loading" @click="ssoLogin">
        <span class="lp-mark" aria-hidden="true">A</span>
        使用 AgentHub 统一身份登录
      </button>

      <div v-else class="lp-offline">
        <p class="lp-notice">统一身份中心暂时不可用，稍后再试。</p>
        <button class="lp-submit" type="button" @click="go">返回首页</button>
      </div>

      <p v-if="ssoEnabled" class="lp-tip">登录一次，博客 / 控制台 / 门户通用；密码不会经过本站。</p>
    </div>
  </div>
</template>

<style scoped>
.lp {
  width: 100%;
  max-width: 420px;
  padding: 28px 30px 32px;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface);
  box-shadow: var(--shadow-2);
  font-family: var(--font-ui);
}
.lp-sso {
  display: grid;
  gap: 12px;
}
.lp-sso-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 9px;
}
.lp-mark {
  width: 20px;
  height: 20px;
  border-radius: 6px;
  display: grid;
  place-items: center;
  font-size: 11px;
  font-weight: 700;
  background: rgba(255, 255, 255, 0.2);
}
.lp-submit {
  height: 42px;
  margin-top: 4px;
  border: 0;
  border-radius: var(--radius-md);
  background: var(--ink);
  color: var(--surface);
  font: inherit;
  font-size: var(--fs-body);
  cursor: pointer;
  transition: opacity 160ms linear;
}
.lp-submit:disabled {
  opacity: 0.6;
  cursor: progress;
}
.lp-tip,
.lp-notice {
  margin: 0;
  font-size: var(--fs-xs);
  color: var(--ink-3);
}
.lp-notice {
  color: var(--ink-2);
}
.lp-offline {
  display: grid;
  gap: 10px;
}
</style>
