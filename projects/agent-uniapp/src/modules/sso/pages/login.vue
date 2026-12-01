<script setup lang="ts">
import { ref } from 'vue'
import AppButton from '@/core/ui/AppButton.vue'
import { errorText } from '@/core/http/client'
import { back, switchTab, routes } from '@/core/routes'
import { login } from '../store'

const account = ref('')
const password = ref('')
const remember = ref(true)
const loading = ref(false)
const error = ref('')

function onRememberChange(event: { detail: { value: boolean } }) {
  remember.value = !!event.detail.value
}

async function submit() {
  if (loading.value) return
  if (!account.value.trim() || !password.value) {
    error.value = '请输入账号和密码'
    return
  }
  loading.value = true
  error.value = ''
  try {
    await login(account.value, password.value, remember.value)
    const pages = getCurrentPages()
    if (pages.length > 1) {
      back()
    } else {
      switchTab(routes.sso.profile)
    }
  } catch (err) {
    error.value = errorText(err)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <view class="ah-page login">
    <view class="login__head">
      <text class="login__title">登录 AgentHub</text>
      <text class="login__desc">使用统一身份账号登录，登录状态仅保存在本机</text>
    </view>

    <view class="field">
      <text class="field__label">账号</text>
      <input
        v-model="account"
        class="field__input"
        type="text"
        placeholder="用户名或邮箱"
        placeholder-class="field__placeholder"
        :adjust-position="true"
      />
    </view>

    <view class="field">
      <text class="field__label">密码</text>
      <input
        v-model="password"
        class="field__input"
        password
        placeholder="请输入密码"
        placeholder-class="field__placeholder"
        @confirm="submit"
      />
    </view>

    <view class="remember">
      <text class="remember__label">30 天内免登录</text>
      <switch :checked="remember" color="#3b6ef5" @change="onRememberChange" />
    </view>

    <text v-if="error" class="error">{{ error }}</text>

    <AppButton label="登录" block :loading="loading" @tap="submit" />

    <text class="hint">密码在发送前会用 RSA 公钥加密，明文不会离开本机</text>
  </view>
</template>

<style scoped lang="scss">
.login {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding-top: 32px;
}

.login__head {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 8px;
}

.login__title {
  font-size: 22px;
  font-weight: 600;
}

.login__desc {
  font-size: 13px;
  color: var(--ah-ink-3);
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.field__label {
  font-size: 13px;
  color: var(--ah-ink-2);
}

.field__input {
  height: 46px;
  padding: 0 14px;
  border-radius: 10px;
  background: var(--ah-card);
  border: 1px solid var(--ah-line);
  font-size: 16px;
}

.field__placeholder {
  color: #b3bac7;
}

.remember {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 44px;
}

.remember__label {
  font-size: 13px;
  color: var(--ah-ink-2);
}

.error {
  font-size: 13px;
  color: var(--ah-danger);
  line-height: 1.5;
}

.hint {
  margin-top: 4px;
  font-size: 12px;
  color: var(--ah-ink-3);
  line-height: 1.6;
}
</style>
