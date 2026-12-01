<script setup lang="ts">
import { computed, ref } from 'vue';
import { login, message, register, verifyLogin } from '@/lib/auth';

const mode = ref<'login' | 'register'>('login');
const step = ref<'form' | 'verify'>('form');
const loading = ref(false);
const error = ref('');
const notice = ref('');

const account = ref('');
const password = ref('');
const username = ref('');
const email = ref('');
const nickname = ref('');
const code = ref('');
const challengeId = ref('');
const maskedEmail = ref('');

const redirect = computed(() => {
  const next = new URLSearchParams(location.search).get('next') || '/';
  return next.startsWith('/') ? next : '/';
});

function go() {
  location.href = redirect.value;
}

function switchMode(next: 'login' | 'register') {
  mode.value = next;
  step.value = 'form';
  error.value = '';
  notice.value = '';
}

async function submitLogin() {
  if (loading.value) return;
  error.value = '';
  if (!account.value.trim() || !password.value) {
    error.value = '请输入账号与密码';
    return;
  }
  loading.value = true;
  try {
    const result = await login(account.value.trim(), password.value);
    if (result.challengeId) {
      challengeId.value = result.challengeId;
      maskedEmail.value = result.maskedEmail || '';
      step.value = 'verify';
      notice.value = '为该设备发送了邮箱验证码，请查收';
      return;
    }
    go();
  } catch (e) {
    error.value = message(e, '登录失败，请稍后重试');
  } finally {
    loading.value = false;
  }
}

async function submitVerify() {
  if (loading.value) return;
  error.value = '';
  if (!code.value.trim()) {
    error.value = '请输入邮箱验证码';
    return;
  }
  loading.value = true;
  try {
    await verifyLogin(challengeId.value, code.value.trim());
    go();
  } catch (e) {
    error.value = message(e, '验证码校验失败');
  } finally {
    loading.value = false;
  }
}

async function submitRegister() {
  if (loading.value) return;
  error.value = '';
  if (!/^[A-Za-z0-9_]{3,32}$/.test(username.value.trim())) {
    error.value = '用户名需为 3-32 位字母、数字或下划线';
    return;
  }
  if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email.value.trim())) {
    error.value = '请输入正确的邮箱';
    return;
  }
  if (password.value.length < 8 || !/[A-Za-z]/.test(password.value) || !/\d/.test(password.value)) {
    error.value = '密码至少 8 位，且需同时包含字母与数字';
    return;
  }
  loading.value = true;
  try {
    await register(username.value.trim(), email.value.trim(), password.value, nickname.value.trim());
    go();
  } catch (e) {
    error.value = message(e, '注册失败，请稍后重试');
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <div class="lp">
    <div class="lp-tabs">
      <button
        type="button"
        class="lp-tab"
        :class="{ 'is-on': mode === 'login' }"
        @click="switchMode('login')"
      >
        登录
      </button>
      <button
        type="button"
        class="lp-tab"
        :class="{ 'is-on': mode === 'register' }"
        @click="switchMode('register')"
      >
        注册
      </button>
    </div>

    <form v-if="step === 'form' && mode === 'login'" class="lp-form" @submit.prevent="submitLogin">
      <label class="lp-field">
        <span>账号</span>
        <input v-model="account" type="text" autocomplete="username" placeholder="用户名或邮箱" />
      </label>
      <label class="lp-field">
        <span>密码</span>
        <input v-model="password" type="password" autocomplete="current-password" placeholder="请输入密码" />
      </label>
      <button class="lp-submit" type="submit" :disabled="loading">
        {{ loading ? '登录中…' : '登录' }}
      </button>
      <p class="lp-tip">登录由统一身份中心签发，密码在浏览器内加密后传输。</p>
    </form>

    <form v-else-if="step === 'verify'" class="lp-form" @submit.prevent="submitVerify">
      <p class="lp-notice">{{ notice }}<span v-if="maskedEmail">（{{ maskedEmail }}）</span></p>
      <label class="lp-field">
        <span>邮箱验证码</span>
        <input v-model="code" type="text" inputmode="numeric" autocomplete="one-time-code" maxlength="8" />
      </label>
      <button class="lp-submit" type="submit" :disabled="loading">
        {{ loading ? '校验中…' : '完成登录' }}
      </button>
      <button class="lp-link" type="button" @click="step = 'form'">返回重新登录</button>
    </form>

    <form v-else class="lp-form" @submit.prevent="submitRegister">
      <label class="lp-field">
        <span>用户名</span>
        <input v-model="username" type="text" autocomplete="username" placeholder="3-32 位字母、数字或下划线" />
      </label>
      <label class="lp-field">
        <span>邮箱</span>
        <input v-model="email" type="email" autocomplete="email" placeholder="用于找回账号" />
      </label>
      <label class="lp-field">
        <span>昵称</span>
        <input v-model="nickname" type="text" autocomplete="nickname" placeholder="可留空，默认同用户名" />
      </label>
      <label class="lp-field">
        <span>密码</span>
        <input v-model="password" type="password" autocomplete="new-password" placeholder="至少 8 位，含字母与数字" />
      </label>
      <button class="lp-submit" type="submit" :disabled="loading">
        {{ loading ? '提交中…' : '注册并登录' }}
      </button>
    </form>

    <p v-if="error" class="lp-error">{{ error }}</p>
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
.lp-tabs {
  display: flex;
  gap: 4px;
  margin-bottom: 20px;
  padding: 4px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.04);
}
.lp-tab {
  flex: 1;
  padding: 7px 0;
  border: 0;
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font: inherit;
  font-size: var(--fs-small);
  cursor: pointer;
}
.lp-tab.is-on {
  background: var(--surface);
  color: var(--ink);
  box-shadow: var(--shadow-1);
}
.lp-form {
  display: grid;
  gap: 14px;
}
.lp-field {
  display: grid;
  gap: 6px;
  font-size: var(--fs-small);
  color: var(--ink-2);
}
.lp-field input {
  height: 40px;
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--bg);
  color: var(--ink);
  font: inherit;
  font-size: var(--fs-body);
}
.lp-field input:focus {
  outline: 2px solid var(--ink);
  outline-offset: -1px;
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
.lp-link {
  border: 0;
  background: transparent;
  color: var(--ink-2);
  font: inherit;
  font-size: var(--fs-small);
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 3px;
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
.lp-error {
  margin: 14px 0 0;
  font-size: var(--fs-small);
  color: #b42318;
}
</style>
