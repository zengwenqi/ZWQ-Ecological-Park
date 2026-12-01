<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import type { FormInstance, FormRules } from 'element-plus'
import { forgotPassword, resetPassword } from '@/api/modules/auth'
import { apiErrorMessage } from '@/utils/errorToast'
import { rsaEncrypt } from '@/utils/crypto'

const route = useRoute()
const router = useRouter()

const initialToken = typeof route.query.token === 'string' ? route.query.token : ''
const step = ref<'request' | 'reset'>(initialToken ? 'reset' : 'request')
const submitting = ref(false)
const errorMessage = ref('')
const requested = ref(false)

const requestFormRef = ref<FormInstance>()
const requestForm = reactive({ email: '' })

const resetFormRef = ref<FormInstance>()
const resetForm = reactive({
  token: initialToken,
  newPassword: '',
  confirmPassword: '',
})

const requestRules: FormRules = {
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' },
  ],
}

const resetRules: FormRules = {
  token: [{ required: true, message: '请输入重置令牌', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    {
      validator: (_rule: unknown, value: string, callback: (error?: Error) => void) => {
        if (!/^(?=.*[A-Za-z])(?=.*\d)\S{8,32}$/.test(value)) {
          callback(new Error('密码需 8-32 位，且同时包含字母与数字'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (_rule: unknown, value: string, callback: (error?: Error) => void) => {
        if (value !== resetForm.newPassword) {
          callback(new Error('两次输入的密码不一致'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
}

async function handleRequest(): Promise<void> {
  if (!requestFormRef.value || submitting.value) {
    return
  }
  try {
    await requestFormRef.value.validate()
  } catch {
    return
  }

  submitting.value = true
  errorMessage.value = ''
  try {
    await forgotPassword(requestForm.email.trim())
    requested.value = true
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '提交失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}

async function handleReset(): Promise<void> {
  if (!resetFormRef.value || submitting.value) {
    return
  }
  try {
    await resetFormRef.value.validate()
  } catch {
    return
  }

  submitting.value = true
  errorMessage.value = ''
  try {
    await resetPassword(resetForm.token.trim(), await rsaEncrypt(resetForm.newPassword))
    ElMessage.success('密码已重置，请使用新密码登录')
    await router.replace('/login')
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '重置失败，请稍后重试')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="forgot">
    <header class="forgot__header">
      <h1 class="forgot__title">{{ step === 'request' ? '找回密码' : '设置新密码' }}</h1>
      <p class="forgot__desc">
        {{
          step === 'request'
            ? '输入注册邮箱，我们会向该邮箱发送密码重置链接'
            : '为账号设置一个新的登录密码'
        }}
      </p>
    </header>

    <template v-if="step === 'request'">
      <el-form
        ref="requestFormRef"
        :model="requestForm"
        :rules="requestRules"
        class="forgot__form"
        @submit.prevent="handleRequest"
      >
        <el-form-item prop="email">
          <el-input
            v-model="requestForm.email"
            placeholder="注册时使用的邮箱"
            autocomplete="email"
            :disabled="submitting"
          />
        </el-form-item>

        <el-alert v-if="errorMessage" type="error" :closable="false" show-icon class="forgot__alert">
          {{ errorMessage }}
        </el-alert>

        <el-alert
          v-else-if="requested"
          type="success"
          :closable="false"
          show-icon
          class="forgot__alert"
        >
          如果该邮箱已注册，重置链接已发送，请查收邮件（30 分钟内有效）。若未收到，请检查垃圾邮件或稍后重试。
        </el-alert>

        <el-button type="primary" native-type="submit" class="forgot__submit" :loading="submitting">
          发送重置链接
        </el-button>
      </el-form>

      <p class="forgot__switch">
        已收到邮件？
        <button type="button" class="forgot__link" @click="step = 'reset'">手动输入令牌</button>
      </p>
    </template>

    <template v-else>
      <el-form
        ref="resetFormRef"
        :model="resetForm"
        :rules="resetRules"
        class="forgot__form"
        @submit.prevent="handleReset"
      >
        <el-form-item v-if="!initialToken" prop="token">
          <el-input
            v-model="resetForm.token"
            placeholder="粘贴邮件中的重置令牌"
            :disabled="submitting"
          />
        </el-form-item>

        <el-form-item prop="newPassword">
          <el-input
            v-model="resetForm.newPassword"
            type="password"
            show-password
            placeholder="新密码（8-32 位，含字母与数字）"
            autocomplete="new-password"
            :disabled="submitting"
          />
        </el-form-item>

        <el-form-item prop="confirmPassword">
          <el-input
            v-model="resetForm.confirmPassword"
            type="password"
            show-password
            placeholder="确认新密码"
            autocomplete="new-password"
            :disabled="submitting"
          />
        </el-form-item>

        <el-alert v-if="errorMessage" type="error" :closable="false" show-icon class="forgot__alert">
          {{ errorMessage }}
        </el-alert>

        <el-button type="primary" native-type="submit" class="forgot__submit" :loading="submitting">
          重置密码
        </el-button>
      </el-form>

      <p v-if="!initialToken" class="forgot__switch">
        还没有令牌？
        <button type="button" class="forgot__link" @click="step = 'request'">重新发送邮件</button>
      </p>
    </template>

    <p class="forgot__switch">
      想起密码了？
      <router-link class="forgot__link" to="/login">返回登录</router-link>
    </p>
  </div>
</template>

<style scoped>
.forgot__header {
  margin-bottom: 26px;
}

.forgot__title {
  font-size: 21px;
  line-height: 30px;
  font-weight: 600;
  color: var(--ah-color-text-primary);
}

.forgot__desc {
  margin-top: 6px;
  font-size: 13px;
  line-height: 20px;
  color: var(--ah-color-text-secondary);
}

.forgot__alert {
  margin-bottom: 16px;
}

.forgot__submit {
  width: 100%;
}

.forgot__switch {
  margin-top: 20px;
  font-size: 13px;
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.forgot__switch + .forgot__switch {
  margin-top: 12px;
  padding-top: 16px;
  border-top: 1px solid var(--ah-color-border);
}

.forgot__link {
  padding: 0;
  border: none;
  background: none;
  color: var(--ah-color-brand);
  font-size: inherit;
  text-decoration: none;
  cursor: pointer;
}

.forgot__link:hover {
  opacity: 0.82;
}
</style>
