<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import type { FormInstance, FormRules } from 'element-plus'
import { ApiError } from '@/api/errors'
import { useAuthStore } from '@/stores/auth'
import { rsaEncrypt } from '@/utils/crypto'

const router = useRouter()
const authStore = useAuthStore()

const formRef = ref<FormInstance>()
const form = reactive({
  username: '',
  email: '',
  nickname: '',
  password: '',
  confirmPassword: '',
})
const submitting = ref(false)
const errorMessage = ref('')
const errorTraceId = ref('')

const rules: FormRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { min: 3, max: 32, message: '用户名长度为 3-32 个字符', trigger: 'blur' },
  ],
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' },
  ],
  nickname: [{ required: true, message: '请输入昵称', trigger: 'blur' }],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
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
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    {
      validator: (_rule: unknown, value: string, callback: (error?: Error) => void) => {
        if (value !== form.password) {
          callback(new Error('两次输入的密码不一致'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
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
    await authStore.register({
      username: form.username.trim(),
      email: form.email.trim(),
      nickname: form.nickname.trim(),
      password: await rsaEncrypt(form.password),
    })
    ElMessage.success('注册成功，请登录')
    await router.replace('/login')
  } catch (error) {
    if (error instanceof ApiError) {
      errorMessage.value = error.message
      errorTraceId.value = error.traceId ?? ''
    } else {
      errorMessage.value =
        error instanceof Error && error.message ? error.message : '注册失败，请稍后重试'
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="register">
    <header class="register__header">
      <h1 class="register__title">创建账号</h1>
      <p class="register__desc">注册后即可使用企业智能体工作台</p>
    </header>

    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      class="register__form"
      @submit.prevent="handleSubmit"
    >
      <el-form-item prop="username">
        <el-input
          v-model="form.username"
          placeholder="用户名（3-32 个字符）"
          autocomplete="username"
          :disabled="submitting"
        />
      </el-form-item>

      <el-form-item prop="email">
        <el-input
          v-model="form.email"
          placeholder="邮箱（用于找回密码与登录验证）"
          autocomplete="email"
          :disabled="submitting"
        />
      </el-form-item>

      <el-form-item prop="nickname">
        <el-input v-model="form.nickname" placeholder="昵称" :disabled="submitting" />
      </el-form-item>

      <el-form-item prop="password">
        <el-input
          v-model="form.password"
          type="password"
          show-password
          placeholder="密码（8-32 位，含字母与数字）"
          autocomplete="new-password"
          :disabled="submitting"
        />
      </el-form-item>

      <el-form-item prop="confirmPassword">
        <el-input
          v-model="form.confirmPassword"
          type="password"
          show-password
          placeholder="确认密码"
          autocomplete="new-password"
          :disabled="submitting"
        />
      </el-form-item>

      <el-alert
        v-if="errorMessage"
        class="register__error"
        type="error"
        :closable="false"
        show-icon
      >
        <div>{{ errorMessage }}</div>
        <div v-if="errorTraceId" class="register__trace">追踪号：{{ errorTraceId }}</div>
      </el-alert>

      <el-button
        type="primary"
        native-type="submit"
        class="register__submit"
        :loading="submitting"
      >
        创建账号
      </el-button>
    </el-form>

    <p class="register__switch">
      已有账号？
      <router-link class="register__link" to="/login">直接登录</router-link>
    </p>
  </div>
</template>

<style scoped>
.register__header {
  margin-bottom: 26px;
}

.register__title {
  font-size: 21px;
  line-height: 30px;
  font-weight: 600;
  color: var(--ah-color-text-primary);
}

.register__desc {
  margin-top: 6px;
  font-size: 13px;
  line-height: 20px;
  color: var(--ah-color-text-secondary);
}

.register__error {
  margin-bottom: 16px;
}

.register__trace {
  margin-top: 4px;
  font-size: 12px;
  color: var(--ah-color-text-secondary);
  word-break: break-all;
}

.register__submit {
  width: 100%;
  margin-top: 4px;
}

.register__switch {
  margin-top: 22px;
  padding-top: 18px;
  border-top: 1px solid var(--ah-color-border);
  font-size: 13px;
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.register__link {
  color: var(--ah-color-brand);
  text-decoration: none;
}

.register__link:hover {
  opacity: 0.82;
}
</style>
