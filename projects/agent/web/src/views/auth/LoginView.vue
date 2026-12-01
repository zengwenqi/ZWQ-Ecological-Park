<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import type { FormInstance, FormRules } from 'element-plus'
import { ApiError } from '@/api/errors'
import { getSsoStatus, ssoLoginHref } from '@/api/modules/auth'
import { useAuthStore } from '@/stores/auth'
import { rsaEncrypt } from '@/utils/crypto'
import { getDeviceId } from '@/utils/device'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()

const CHALLENGE_TTL_SECONDS = 300

const formRef = ref<FormInstance>()
const form = reactive({
  account: '',
  password: '',
  rememberMe: false,
})
const submitting = ref(false)
const errorMessage = ref(typeof route.query.error === 'string' ? route.query.error : '')
const errorTraceId = ref('')

/** 统一身份入口：状态接口不可用时降级为不展示，账号密码登录不受影响 */
const ssoEnabled = ref(false)
const ssoRedirecting = ref(false)

/** 新设备挑战状态：非空时展示验证码输入面板（后端此时未签发任何令牌） */
const challenge = ref<{ challengeId: string; maskedEmail: string } | null>(null)
const code = ref('')
const verifying = ref(false)
const countdown = ref(0)
let countdownTimer: ReturnType<typeof setInterval> | null = null

const rules: FormRules = {
  account: [{ required: true, message: '请输入账号', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

function resolveRedirect(): string {
  const redirect = route.query.redirect
  if (typeof redirect === 'string' && redirect.startsWith('/') && !redirect.startsWith('//')) {
    return redirect
  }
  return '/chat'
}

/** 统一身份登录：整页跳转到后端授权入口，回跳路径与设备标识随 state 一起保存 */
function handleSsoLogin(): void {
  if (ssoRedirecting.value) {
    return
  }
  ssoRedirecting.value = true
  window.location.assign(ssoLoginHref(resolveRedirect(), getDeviceId()))
}

async function handleSubmit(): Promise<void> {
  if (!formRef.value || submitting.value) {
    return
  }
  try {
    await formRef.value.validate()
  } catch {
    return
  }

  submitting.value = true
  errorMessage.value = ''
  errorTraceId.value = ''

  try {
    const result = await authStore.login({
      account: form.account.trim(),
      password: await rsaEncrypt(form.password),
      rememberMe: form.rememberMe,
      deviceId: getDeviceId(),
    })
    if (result.challengeId) {
      enterChallenge(result.challengeId, result.maskedEmail ?? '绑定邮箱')
      return
    }
    await router.replace(resolveRedirect())
  } catch (error) {
    showApiError(error)
  } finally {
    submitting.value = false
  }
}

function enterChallenge(challengeId: string, maskedEmail: string): void {
  challenge.value = { challengeId, maskedEmail }
  code.value = ''
  errorMessage.value = ''
  errorTraceId.value = ''
  void scrollToTop()
  countdown.value = CHALLENGE_TTL_SECONDS
  stopCountdown()
  countdownTimer = setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) {
      stopCountdown()
      exitChallenge()
      errorMessage.value = '验证码已过期，请重新登录'
    }
  }, 1000)
}

function stopCountdown(): void {
  if (countdownTimer) {
    clearInterval(countdownTimer)
    countdownTimer = null
  }
}

function exitChallenge(): void {
  stopCountdown()
  challenge.value = null
  code.value = ''
}

/** 表单与验证码面板高度不同，切换后同步复位滚动，避免卡片顶部被视口裁切 */
async function scrollToTop(): Promise<void> {
  await nextTick()
  window.scrollTo(0, 0)
}

async function handleVerify(): Promise<void> {
  const current = challenge.value
  if (!current || verifying.value) {
    return
  }
  const trimmed = code.value.trim()
  if (trimmed.length !== 6) {
    errorMessage.value = '请输入 6 位邮箱验证码'
    return
  }
  verifying.value = true
  errorMessage.value = ''
  errorTraceId.value = ''
  try {
    await authStore.verifyChallenge(current.challengeId, trimmed)
    stopCountdown()
    await router.replace(resolveRedirect())
  } catch (error) {
    showApiError(error)
  } finally {
    verifying.value = false
  }
}

/** 重新发送：退出挑战面板后用同一账号密码重新登录，由后端下发新验证码 */
async function handleResend(): Promise<void> {
  if (submitting.value) {
    return
  }
  exitChallenge()
  await handleSubmit()
}

function handleBackToLogin(): void {
  exitChallenge()
  errorMessage.value = ''
  void scrollToTop()
}

function showApiError(error: unknown): void {
  if (error instanceof ApiError) {
    errorMessage.value = error.message
    errorTraceId.value = error.traceId ?? ''
  } else {
    errorMessage.value =
      error instanceof Error && error.message ? error.message : '登录失败，请稍后重试'
  }
}

async function copyTraceId(): Promise<void> {
  if (!errorTraceId.value) {
    return
  }
  try {
    await navigator.clipboard.writeText(errorTraceId.value)
    ElMessage.success('追踪号已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择追踪号')
  }
}

onBeforeUnmount(stopCountdown)

onMounted(async () => {
  try {
    const status = await getSsoStatus()
    ssoEnabled.value = status.enabled
  } catch {
    ssoEnabled.value = false
  }
})
</script>

<template>
  <div class="login">
    <template v-if="challenge">
      <header class="login__header">
        <h1 class="login__title">安全验证</h1>
        <p class="login__desc">
          为保护账号安全，新设备登录需邮箱验证。验证码已发送至
          <strong class="login__email">{{ challenge.maskedEmail }}</strong>
        </p>
      </header>

      <div class="login__challenge" @keyup.enter="handleVerify">
        <el-input
          v-model="code"
          class="login__code"
          placeholder="请输入 6 位验证码"
          maxlength="6"
          inputmode="numeric"
          autocomplete="one-time-code"
          :disabled="verifying"
        />
        <p class="login__meta">{{ countdown }}s 后失效 · 仅可验证一次</p>

        <el-alert
          v-if="errorMessage"
          class="login__error"
          type="error"
          :closable="false"
          show-icon
        >
          <div>{{ errorMessage }}</div>
          <div v-if="errorTraceId" class="login__trace">
            追踪号：{{ errorTraceId }}
            <button type="button" class="login__trace-copy" @click="copyTraceId">复制</button>
          </div>
        </el-alert>

        <el-button
          type="primary"
          class="login__submit"
          :loading="verifying"
          :disabled="code.trim().length !== 6"
          @click="handleVerify"
        >
          验证并登录
        </el-button>

        <div class="login__challenge-actions">
          <button type="button" class="login__link" @click="handleResend">重新发送验证码</button>
          <button type="button" class="login__link" @click="handleBackToLogin">返回登录</button>
        </div>
      </div>
    </template>

    <template v-else>
      <header class="login__header">
        <h1 class="login__title">账号登录</h1>
        <p class="login__desc">使用账号或邮箱登录枢栈跃迁</p>
      </header>

      <el-alert
        v-if="route.query.kicked === '1'"
        class="login__error"
        type="warning"
        :closable="false"
        show-icon
        title="您的账号已在其他设备登录，此设备已下线"
      />
      <el-alert
        v-else-if="route.query.expired === '1'"
        class="login__error"
        type="warning"
        :closable="false"
        show-icon
        title="登录已过期，请重新登录"
      />

      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        class="login__form"
        @submit.prevent="handleSubmit"
        @keyup.enter="handleSubmit"
      >
        <el-form-item prop="account">
          <el-input
            v-model="form.account"
            placeholder="账号 / 邮箱"
            autocomplete="username"
            :disabled="submitting"
          />
        </el-form-item>

        <el-form-item prop="password">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            placeholder="密码"
            autocomplete="current-password"
            :disabled="submitting"
          />
        </el-form-item>

        <div class="login__options">
          <el-checkbox v-model="form.rememberMe" :disabled="submitting">记住我</el-checkbox>
          <router-link class="login__link" to="/forgot-password">忘记密码？</router-link>
        </div>

        <el-alert
          v-if="errorMessage"
          class="login__error"
          type="error"
          :closable="false"
          show-icon
        >
          <div>{{ errorMessage }}</div>
          <div v-if="errorTraceId" class="login__trace">
            追踪号：{{ errorTraceId }}
            <button type="button" class="login__trace-copy" @click="copyTraceId">复制</button>
          </div>
        </el-alert>

        <el-button
          type="primary"
          native-type="submit"
          class="login__submit"
          :loading="submitting"
        >
          登录
        </el-button>
      </el-form>

      <template v-if="ssoEnabled">
        <div class="login__divider"><span>或</span></div>
        <el-button class="login__sso" :loading="ssoRedirecting" @click="handleSsoLogin">
          使用统一身份登录
        </el-button>
      </template>

      <p class="login__hint">新设备登录将通过邮箱验证码二次确认</p>

      <p class="login__switch">
        还没有账号？
        <router-link class="login__link" to="/register">创建账号</router-link>
      </p>
    </template>
  </div>
</template>

<style scoped>
.login__header {
  margin-bottom: 26px;
}

.login__title {
  font-size: 21px;
  line-height: 30px;
  font-weight: 600;
  color: var(--ah-color-text-primary);
}

.login__desc {
  margin-top: 6px;
  font-size: 13px;
  line-height: 20px;
  color: var(--ah-color-text-secondary);
}

.login__email {
  font-weight: 500;
  color: var(--ah-color-text-primary);
}

.login__options {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin: -2px 0 20px;
}

.login__options :deep(.el-checkbox__label) {
  font-size: 13px;
  color: var(--ah-color-text-secondary);
}

.login__link {
  padding: 0;
  border: none;
  background: none;
  font-size: 13px;
  color: var(--ah-color-brand);
  text-decoration: none;
  cursor: pointer;
}

.login__link:hover {
  opacity: 0.82;
}

.login__error {
  margin-bottom: 16px;
}

.login__trace {
  margin-top: 4px;
  font-size: 12px;
  color: var(--ah-color-text-secondary);
  word-break: break-all;
}

.login__trace-copy {
  margin-left: 4px;
  padding: 0;
  border: none;
  background: none;
  color: var(--ah-color-brand);
  font-size: 12px;
  cursor: pointer;
}

.login__submit {
  width: 100%;
}

.login__divider {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 20px 0 16px;
  font-size: 12px;
  color: var(--ah-color-text-muted);
}

.login__divider::before,
.login__divider::after {
  content: '';
  flex: 1;
  height: 1px;
  background: var(--ah-color-border);
}

.login__sso {
  width: 100%;
}

.login__hint {
  margin-top: 16px;
  font-size: 12px;
  line-height: 18px;
  color: var(--ah-color-text-muted);
  text-align: center;
}

.login__switch {
  margin-top: 22px;
  padding-top: 18px;
  border-top: 1px solid var(--ah-color-border);
  font-size: 13px;
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.login__challenge {
  display: flex;
  flex-direction: column;
}

.login__code :deep(.el-input__inner) {
  letter-spacing: 10px;
  text-align: center;
  font-size: 17px;
  font-weight: 500;
}

/* 占位文案不继承字距，避免被拉成「请 输 入 6 位 验 证 码」 */
.login__code :deep(.el-input__inner::placeholder) {
  letter-spacing: normal;
  font-size: 14px;
  font-weight: 400;
}

.login__meta {
  margin: 10px 0 20px;
  font-size: 12px;
  color: var(--ah-color-text-muted);
  text-align: center;
}

.login__challenge-actions {
  display: flex;
  justify-content: space-between;
  margin-top: 16px;
}
</style>
