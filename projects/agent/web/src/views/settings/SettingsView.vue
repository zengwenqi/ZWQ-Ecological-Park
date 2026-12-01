<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import {
  getPreferences,
  listTrustedDevices,
  revokeAllTrustedDevices,
  revokeTrustedDevice,
  updatePreferences,
} from '@/api/modules/auth'
import type { TrustedDevice, UserPreferences } from '@/api/modules/auth'
import {
  createAccessToken,
  listAccessTokenUsage,
  listAccessTokens,
  revokeAccessToken,
} from '@/api/modules/accessTokens'
import { listKnowledgeBases } from '@/api/modules/knowledge'
import { useAuthStore } from '@/stores/auth'
import { useAppStore } from '@/stores/app'
import type {
  AccessToken,
  AccessTokenUsage,
  CreatedAccessToken,
  TokenScope,
} from '@/types/accessToken'
import type { ChatMode } from '@/types/domain'
import type { KnowledgeBase } from '@/types/knowledge'
import { copyText } from '@/utils/clipboard'
import { getDeviceId } from '@/utils/device'
import { formatRelative } from '@/utils/time'
import { showApiError } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'

type SectionKey = 'profile' | 'security' | 'tokens' | 'preferences'

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const appStore = useAppStore()
const { run, isLoading, isRowPending } = useActionLoading('settings')

const sections: Array<{ key: SectionKey; label: string; hint: string }> = [
  { key: 'profile', label: '个人资料', hint: '昵称与头像' },
  { key: 'security', label: '账号安全', hint: '登录设备（密码在身份中心）' },
  { key: 'tokens', label: '访问令牌', hint: 'API 与命令行调用凭证' },
  { key: 'preferences', label: '使用偏好', hint: '主题、默认模式与知识库' },
]

const activeSection = computed<SectionKey>(() => {
  const value = route.query.section
  if (value === 'security' || value === 'preferences' || value === 'tokens') {
    return value
  }
  return 'profile'
})

function switchSection(key: SectionKey): void {
  void router.replace({ path: '/settings', query: { section: key } })
}

/* ---------- 个人资料（只读，统一由身份中心维护） ---------- */

const profile = reactive({ nickname: '', avatarUrl: '' })
const avatarInitial = computed(() => {
  const name = profile.nickname || authStore.user?.username || ''
  return name.trim().slice(0, 1).toUpperCase() || 'U'
})
/** 身份中心账号页地址，由后端 /system/config 运行时下发 */
const ssoBaseUrl = computed(() => appStore.ssoUrl.replace(/\/$/, ''))
const ssoAccountUrl = computed(() => (ssoBaseUrl.value ? `${ssoBaseUrl.value}/account` : ''))
/** 密码与安全页，统一由身份中心维护 */
const ssoSecurityUrl = computed(() =>
  ssoBaseUrl.value ? `${ssoBaseUrl.value}/account?tab=security` : '',
)

function syncProfile(): void {
  profile.nickname = authStore.user?.nickname ?? ''
  profile.avatarUrl = authStore.user?.avatarUrl ?? ''
}

/* ---------- 登录设备 ---------- */

const devices = ref<TrustedDevice[]>([])
const devicesLoading = ref(false)
const currentDeviceId = getDeviceId()

async function loadDevices(): Promise<void> {
  devicesLoading.value = true
  try {
    devices.value = await listTrustedDevices()
  } catch (error) {
    showApiError(error, '设备列表加载失败')
  } finally {
    devicesLoading.value = false
  }
}

async function removeDevice(device: TrustedDevice): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认撤销设备「${device.deviceName}」的信任？该设备下次登录需重新通过邮箱验证。`,
      '撤销信任',
      {
        type: 'warning',
        confirmButtonText: '撤销',
        cancelButtonText: '取消',
        closeOnClickModal: false,
        closeOnPressEscape: false,
      },
    )
  } catch {
    return
  }
  await run(
    'removeDevice',
    async () => {
      try {
        await revokeTrustedDevice(device.id)
        devices.value = devices.value.filter((item) => item.id !== device.id)
        ElMessage.success('已撤销该设备的信任')
      } catch (error) {
        showApiError(error, '撤销失败')
      }
    },
    device.id,
  )
}

async function removeAllDevices(): Promise<void> {
  try {
    await ElMessageBox.confirm(
      '确认撤销全部信任设备？所有设备（包括当前设备）下次登录都需要重新验证。',
      '撤销全部设备',
      {
        type: 'warning',
        confirmButtonText: '全部撤销',
        cancelButtonText: '取消',
        closeOnClickModal: false,
        closeOnPressEscape: false,
      },
    )
  } catch {
    return
  }
  await run('removeAllDevices', async () => {
    try {
      await revokeAllTrustedDevices()
      devices.value = []
      ElMessage.success('已撤销全部信任设备')
    } catch (error) {
      showApiError(error, '撤销失败')
    }
  })
}

function deviceLoginLabel(device: TrustedDevice): string {
  return device.lastLoginAt ? formatRelative(device.lastLoginAt) : '—'
}

function deviceTrustLabel(device: TrustedDevice): string {
  return device.expiresAt ? `信任至 ${formatRelative(device.expiresAt)}` : '—'
}

/* ---------- 使用偏好 ---------- */

const preferences = reactive<UserPreferences>({
  memoryEnabled: false,
  theme: 'light',
  defaultMode: 'auto',
  defaultKbIds: [],
})
const preferenceSaving = ref(false)
const preferenceLoading = ref(false)
const knowledgeBases = ref<KnowledgeBase[]>([])

async function loadPreferences(): Promise<void> {
  preferenceLoading.value = true
  try {
    const [prefs, kbResult] = await Promise.all([
      getPreferences(),
      listKnowledgeBases({ page: 1, size: 100 }),
    ])
    preferences.memoryEnabled = prefs.memoryEnabled ?? false
    preferences.theme = prefs.theme ?? 'light'
    preferences.defaultMode = prefs.defaultMode ?? 'auto'
    preferences.defaultKbIds = prefs.defaultKbIds ?? []
    knowledgeBases.value = kbResult.items
  } catch (error) {
    showApiError(error, '偏好加载失败')
  } finally {
    preferenceLoading.value = false
  }
}

function toggleKb(id: string, checked: boolean): void {
  const ids = new Set(preferences.defaultKbIds ?? [])
  if (checked) {
    ids.add(id)
  } else {
    ids.delete(id)
  }
  preferences.defaultKbIds = [...ids]
}

async function savePreferences(): Promise<void> {
  preferenceSaving.value = true
  try {
    const updated = await updatePreferences({ ...preferences })
    preferences.memoryEnabled = updated.memoryEnabled ?? preferences.memoryEnabled
    preferences.theme = updated.theme ?? preferences.theme
    preferences.defaultMode = updated.defaultMode ?? preferences.defaultMode
    preferences.defaultKbIds = updated.defaultKbIds ?? preferences.defaultKbIds
    appStore.theme = updated.theme === 'dark' ? 'dark' : 'light'
    if (authStore.user) {
      authStore.user = {
        ...authStore.user,
        memoryEnabled: updated.memoryEnabled ?? authStore.user.memoryEnabled,
        defaultMode: (updated.defaultMode ?? authStore.user.defaultMode) as ChatMode,
      }
    }
    ElMessage.success('偏好已保存')
  } catch (error) {
    showApiError(error, '保存失败')
  } finally {
    preferenceSaving.value = false
  }
}

/* ---------- 访问令牌 ---------- */

const tokens = ref<AccessToken[]>([])
const tokenLoading = ref(false)
const tokenSaving = ref(false)
const tokenDialogVisible = ref(false)
const createdToken = ref<CreatedAccessToken | null>(null)
const tokenForm = reactive({
  name: '',
  expiresInDays: 30,
  scopes: ['read', 'write'] as TokenScope[],
  allowedCidrsText: '',
  rateLimitPerMin: 60,
})

const scopeOptions: Array<{ value: TokenScope; label: string; hint: string }> = [
  { value: 'read', label: '只读', hint: '允许 GET / HEAD / OPTIONS' },
  { value: 'write', label: '写入', hint: '允许创建、修改、删除等写操作' },
]

const usageVisible = ref(false)
const usageLoading = ref(false)
const usageToken = ref<AccessToken | null>(null)
const usageRows = ref<AccessTokenUsage[]>([])

const expiryOptions = [
  { value: 0, label: '永不过期' },
  { value: 7, label: '7 天' },
  { value: 30, label: '30 天' },
  { value: 90, label: '90 天' },
  { value: 365, label: '365 天' },
]

async function loadTokens(): Promise<void> {
  tokenLoading.value = true
  try {
    tokens.value = await listAccessTokens()
  } catch (error) {
    showApiError(error, '令牌加载失败')
  } finally {
    tokenLoading.value = false
  }
}

function openTokenDialog(): void {
  createdToken.value = null
  tokenForm.name = ''
  tokenForm.expiresInDays = 30
  tokenForm.scopes = ['read', 'write']
  tokenForm.allowedCidrsText = ''
  tokenForm.rateLimitPerMin = 60
  tokenDialogVisible.value = true
}

function toggleScope(scope: TokenScope, checked: boolean): void {
  const next = new Set(tokenForm.scopes)
  if (checked) {
    next.add(scope)
  } else {
    next.delete(scope)
  }
  tokenForm.scopes = [...next]
}

async function submitToken(): Promise<void> {
  if (!tokenForm.name.trim()) {
    ElMessage.warning('请填写令牌名称')
    return
  }
  if (!tokenForm.scopes.length) {
    ElMessage.warning('至少选择一个权限范围')
    return
  }
  const rate = Number(tokenForm.rateLimitPerMin)
  if (!Number.isFinite(rate) || rate < 0 || rate > 6000) {
    ElMessage.warning('每分钟请求上限需在 0 ~ 6000 之间')
    return
  }
  const allowedCidrs = tokenForm.allowedCidrsText
    .split(/[\s,，]+/)
    .map((item) => item.trim())
    .filter(Boolean)
  tokenSaving.value = true
  try {
    createdToken.value = await createAccessToken({
      name: tokenForm.name.trim(),
      expiresInDays: tokenForm.expiresInDays,
      scopes: tokenForm.scopes,
      allowedCidrs,
      rateLimitPerMin: Math.round(rate),
    })
    ElMessage.success('令牌已创建')
    await loadTokens()
  } catch (error) {
    showApiError(error, '创建失败')
  } finally {
    tokenSaving.value = false
  }
}

async function openUsage(token: AccessToken): Promise<void> {
  usageToken.value = token
  usageRows.value = []
  usageVisible.value = true
  usageLoading.value = true
  try {
    usageRows.value = await listAccessTokenUsage(token.id, 50)
  } catch (error) {
    showApiError(error, '调用记录加载失败')
  } finally {
    usageLoading.value = false
  }
}

function scopeLabel(scope: string): string {
  return scope === 'read' ? '只读' : scope === 'write' ? '写入' : scope
}

async function copyCreatedToken(): Promise<void> {
  if (!createdToken.value) {
    return
  }
  const ok = await copyText(createdToken.value.token)
  if (ok) {
    ElMessage.success('已复制到剪贴板')
  } else {
    ElMessage.error('复制失败，请手动选中复制')
  }
}

async function removeToken(token: AccessToken): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认吊销令牌「${token.name}」？吊销后立即失效。`, '吊销令牌', {
      type: 'warning',
      confirmButtonText: '吊销',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await revokeAccessToken(token.id)
    tokens.value = tokens.value.filter((item) => item.id !== token.id)
    ElMessage.success('令牌已吊销')
  } catch (error) {
    showApiError(error, '吊销失败')
  }
}

function expiryLabel(token: AccessToken): string {
  if (token.expired) {
    return '已过期'
  }
  if (!token.expiresAt) {
    return '永不过期'
  }
  return `到期 ${formatRelative(token.expiresAt)}`
}

async function confirmLogout(): Promise<void> {
  try {
    await ElMessageBox.confirm('确认退出当前账号？', '退出登录', {
      type: 'warning',
      confirmButtonText: '退出',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  await authStore.logout()
}

watch(
  () => authStore.user,
  () => syncProfile(),
  { immediate: true },
)

onMounted(async () => {
  await Promise.all([loadPreferences(), loadTokens(), loadDevices()])
  syncProfile()
})
</script>

<template>
  <div class="page settings">
    <header class="settings__header">
      <div>
        <h1 class="settings__title">设置</h1>
        <p class="text-secondary">管理个人资料、账号安全与使用偏好</p>
      </div>
      <el-button @click="confirmLogout">退出登录</el-button>
    </header>

    <div class="settings__body">
      <nav class="settings__nav">
        <button
          v-for="section in sections"
          :key="section.key"
          type="button"
          class="settings__nav-item"
          :class="{ 'settings__nav-item--active': activeSection === section.key }"
          @click="switchSection(section.key)"
        >
          <span class="settings__nav-label">{{ section.label }}</span>
          <span class="settings__nav-hint">{{ section.hint }}</span>
        </button>
      </nav>

      <section class="settings__panel">
        <template v-if="activeSection === 'profile'">
          <h2 class="settings__panel-title">个人资料</h2>
          <el-alert
            class="profile-readonly-notice"
            type="info"
            :closable="false"
            show-icon
            title="昵称与头像由统一身份中心维护，此处只读"
            description="为保证各系统资料一致，请前往身份中心修改，修改后会实时同步到工作台。"
          >
            <template v-if="ssoAccountUrl" #default>
              <a :href="ssoAccountUrl" target="_blank" rel="noopener" class="profile-sso-link">
                前往身份中心修改 →
              </a>
            </template>
          </el-alert>
          <div class="field">
            <span class="field__label">昵称</span>
            <span class="settings__static">{{ profile.nickname || authStore.user?.username }}</span>
          </div>
          <div class="field">
            <span class="field__label">头像</span>
            <div class="avatar-uploader__preview">
              <img
                v-if="profile.avatarUrl"
                :src="profile.avatarUrl"
                alt="头像"
                class="avatar-uploader__image"
              />
              <span v-else class="avatar-uploader__initial">{{ avatarInitial }}</span>
            </div>
          </div>
          <div class="field">
            <span class="field__label">账号</span>
            <span class="settings__static">{{ authStore.user?.username }}</span>
          </div>
          <div class="field">
            <span class="field__label">邮箱</span>
            <span class="settings__static">{{ authStore.user?.email || '未绑定' }}</span>
          </div>
          <div class="field">
            <span class="field__label">角色</span>
            <el-tag size="small" :type="authStore.isAdmin ? 'success' : 'info'">
              {{ authStore.isAdmin ? '管理员' : '普通用户' }}
            </el-tag>
          </div>
        </template>

        <template v-else-if="activeSection === 'security'">
          <h2 class="settings__panel-title">修改密码</h2>
          <el-alert
            class="profile-readonly-notice"
            type="info"
            :closable="false"
            show-icon
            title="密码由统一身份中心维护，此处不可修改"
            description="修改密码会同步撤销各业务系统的会话，请前往身份中心操作。"
          >
            <template v-if="ssoSecurityUrl" #default>
              <a :href="ssoSecurityUrl" target="_blank" rel="noopener" class="profile-sso-link">
                前往身份中心修改密码 →
              </a>
            </template>
          </el-alert>

          <div class="settings__panel-head settings__devices-head">
            <h2 class="settings__panel-title">登录设备</h2>
            <el-button
              size="small"
              :disabled="!devices.length || isLoading('removeAllDevices')"
              @click="removeAllDevices"
            >
              撤销全部
            </el-button>
          </div>
          <p class="text-secondary">
            新设备首次登录需通过邮箱验证码（发送至个人资料中的邮箱），验证通过后信任 30 天，
            每次登录自动续期。出差换 IP 不会触发验证，仅会收到提醒通知。
          </p>
          <p v-if="devicesLoading" class="text-secondary">加载中…</p>
          <p v-else-if="!devices.length" class="text-muted">暂无信任设备</p>
          <ul v-else class="token-list">
            <li
              v-for="device in devices"
              :key="device.id"
              class="token-item"
              :class="{ 'token-item--pending': isRowPending(device.id) }"
            >
              <div class="token-item__main">
                <div class="token-item__head">
                  <span class="token-item__name">{{ device.deviceName }}</span>
                  <el-tag v-if="device.deviceId === currentDeviceId" size="small" type="success">
                    当前设备
                  </el-tag>
                  <el-tag size="small" type="info">{{ deviceTrustLabel(device) }}</el-tag>
                </div>
                <div class="token-item__meta text-muted">
                  最近登录 {{ deviceLoginLabel(device) }} · {{ device.lastRegion || '未知' }}<template
                    v-if="device.lastIp"
                  >
                    · {{ device.lastIp }}</template
                  >
                </div>
              </div>
              <el-button
                size="small"
                text
                type="danger"
                :loading="isLoading('removeDevice', device.id)"
                :disabled="isRowPending(device.id) || isLoading('removeAllDevices')"
                @click="removeDevice(device)"
              >
                撤销
              </el-button>
            </li>
          </ul>
        </template>

        <template v-else-if="activeSection === 'tokens'">
          <div class="settings__panel-head">
            <h2 class="settings__panel-title">访问令牌</h2>
            <el-button size="small" type="primary" @click="openTokenDialog">新建令牌</el-button>
          </div>
          <p class="text-secondary">
            令牌用于 API、命令行等非浏览器场景调用，明文仅在创建时展示一次，请妥善保存。
          </p>
          <p v-if="tokenLoading" class="text-secondary">加载中…</p>
          <p v-else-if="!tokens.length" class="text-muted">还没有访问令牌</p>
          <ul v-else class="token-list">
            <li v-for="token in tokens" :key="token.id" class="token-item">
              <div class="token-item__main">
                <div class="token-item__head">
                  <span class="token-item__name">{{ token.name }}</span>
                  <el-tag v-if="token.expired" size="small" type="danger">已过期</el-tag>
                  <el-tag v-else size="small" type="info">{{ expiryLabel(token) }}</el-tag>
                </div>
                <div class="token-item__meta text-muted">
                  <code>{{ token.prefix }}…</code>
                  <span>创建于 {{ token.createdAt ? formatRelative(token.createdAt) : '—' }}</span>
                  <span>
                    {{
                      token.lastUsedAt
                        ? `最近使用 ${formatRelative(token.lastUsedAt)}`
                        : '尚未使用'
                    }}
                  </span>
                  <span class="token-item__scopes">
                    <el-tag v-for="scope in token.scopes" :key="scope" size="small" type="info">
                      {{ scopeLabel(scope) }}
                    </el-tag>
                  </span>
                  <span>
                    {{ token.rateLimitPerMin > 0 ? `${token.rateLimitPerMin} 次/分钟` : '不限频' }}
                  </span>
                  <span>
                    {{
                      token.allowedCidrs?.length
                        ? `IP 白名单 ${token.allowedCidrs.join('、')}`
                        : 'IP 不限制'
                    }}
                  </span>
                </div>
              </div>
              <div class="token-item__ops">
                <el-button
                  link
                  size="small"
                  :loading="isLoading('usage', token.id)"
                  :disabled="isRowPending(token.id)"
                  @click="run('usage', () => openUsage(token), token.id)"
                >
                  调用记录
                </el-button>
                <el-button
                  link
                  size="small"
                  type="danger"
                  :loading="isLoading('revoke', token.id)"
                  :disabled="isRowPending(token.id)"
                  @click="run('revoke', () => removeToken(token), token.id)"
                >
                  吊销
                </el-button>
              </div>
            </li>
          </ul>
        </template>

        <template v-else>
          <h2 class="settings__panel-title">使用偏好</h2>
          <div v-if="preferenceLoading" class="text-secondary">加载中…</div>
          <template v-else>
            <label class="field">
              <span class="field__label">主题</span>
              <el-select v-model="preferences.theme" class="settings__select">
                <el-option label="浅色" value="light" />
                <el-option label="深色" value="dark" />
              </el-select>
            </label>
            <label class="field">
              <span class="field__label">默认回答模式</span>
              <el-select v-model="preferences.defaultMode" class="settings__select">
                <el-option label="自动路由" value="auto" />
                <el-option label="快速" value="fast" />
                <el-option label="深度" value="deep" />
              </el-select>
            </label>
            <el-checkbox v-model="preferences.memoryEnabled">开启长期记忆</el-checkbox>

            <div class="field">
              <span class="field__label">默认知识库（可多选）</span>
              <div v-if="!knowledgeBases.length" class="text-muted">暂无可选知识库</div>
              <div v-else class="settings__kb-list">
                <el-checkbox
                  v-for="kb in knowledgeBases"
                  :key="kb.id"
                  :model-value="(preferences.defaultKbIds ?? []).includes(kb.id)"
                  @change="toggleKb(kb.id, $event as boolean)"
                >
                  {{ kb.name }}
                </el-checkbox>
              </div>
            </div>

            <div class="settings__actions">
              <el-button type="primary" :loading="preferenceSaving" @click="savePreferences">
                保存偏好
              </el-button>
            </div>
          </template>
        </template>
      </section>
    </div>

    <el-dialog
      v-model="tokenDialogVisible"
      title="新建访问令牌"
      width="520px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <template v-if="createdToken">
        <p class="text-secondary">令牌已创建，请立即复制保存。关闭后将无法再次查看完整令牌。</p>
        <div class="token-secret">
          <code>{{ createdToken.token }}</code>
        </div>
        <div class="settings__actions">
          <el-button type="primary" @click="copyCreatedToken">复制令牌</el-button>
          <el-button @click="tokenDialogVisible = false">我已保存</el-button>
        </div>
      </template>
      <template v-else>
        <label class="field">
          <span class="field__label">令牌名称</span>
          <el-input
            v-model="tokenForm.name"
            maxlength="64"
            placeholder="例如：本地 CLI"
            :disabled="tokenSaving"
          />
        </label>
        <label class="field">
          <span class="field__label">有效期</span>
          <el-select
            v-model.number="tokenForm.expiresInDays"
            class="settings__select"
            :disabled="tokenSaving"
          >
            <el-option
              v-for="option in expiryOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
        </label>
        <div class="field">
          <span class="field__label">权限范围</span>
          <div class="settings__kb-list">
            <el-checkbox
              v-for="option in scopeOptions"
              :key="option.value"
              :model-value="tokenForm.scopes.includes(option.value)"
              :disabled="tokenSaving"
              @change="toggleScope(option.value, $event as boolean)"
            >
              {{ option.label }}
            </el-checkbox>
          </div>
          <span class="text-muted token-scope-hint">
            只读：GET / HEAD / OPTIONS；写入：创建、修改、删除等操作
          </span>
        </div>
        <label class="field">
          <span class="field__label">IP 白名单（可选）</span>
          <el-input
            v-model="tokenForm.allowedCidrsText"
            placeholder="例如：127.0.0.1, 10.0.0.0/8"
            :disabled="tokenSaving"
          />
          <span class="text-muted token-scope-hint">
            支持单个 IPv4 与 CIDR，多个用逗号或空格分隔；留空表示不限制来源
          </span>
        </label>
        <label class="field">
          <span class="field__label">每分钟请求上限</span>
          <el-input-number
            v-model.number="tokenForm.rateLimitPerMin"
            :min="0"
            :max="6000"
            :step="1"
            :precision="0"
            controls-position="right"
            class="settings__select"
            :disabled="tokenSaving"
          />
          <span class="text-muted token-scope-hint">0 表示不限频，默认 60，上限 6000</span>
        </label>
      </template>
      <template #footer>
        <div v-if="!createdToken" class="settings__actions">
          <el-button :disabled="tokenSaving" @click="tokenDialogVisible = false">取消</el-button>
          <el-button type="primary" :loading="tokenSaving" @click="submitToken">创建</el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-model="usageVisible"
      :title="usageToken ? `调用记录 · ${usageToken.name}` : '调用记录'"
      width="640px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <p class="text-secondary">按时间倒序展示最近的令牌调用，最多保留 100 条。</p>
      <p v-if="usageLoading" class="text-secondary">加载中…</p>
      <p v-else-if="!usageRows.length" class="text-muted">该令牌还没有调用记录</p>
      <ul v-else class="usage-list">
        <li v-for="row in usageRows" :key="row.id" class="usage-item">
          <span
            class="usage-item__method"
            :class="{ 'usage-item__method--write': row.method !== 'GET' }"
          >
            {{ row.method }}
          </span>
          <code class="usage-item__path">{{ row.path }}</code>
          <el-tag size="small" :type="row.status < 400 ? 'success' : 'danger'">
            {{ row.status }}
          </el-tag>
          <span class="usage-item__time text-muted">
            {{ row.createdAt ? formatRelative(row.createdAt) : '—' }}
          </span>
        </li>
      </ul>
    </el-dialog>
  </div>
</template>

<style scoped>
.settings {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.settings__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
}

.settings__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.settings__body {
  display: flex;
  gap: var(--ah-space-4);
  align-items: flex-start;
}

.settings__nav {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  width: 200px;
  flex: 0 0 auto;
}

.settings__nav-item {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  padding: var(--ah-space-2) var(--ah-space-3);
  border: 1px solid transparent;
  border-radius: var(--ah-radius-md);
  background: transparent;
  color: var(--ah-color-text-secondary);
  cursor: pointer;
  text-align: left;
}

.settings__nav-item:hover {
  background: var(--ah-color-brand-soft);
}

.settings__nav-item--active {
  background: var(--ah-color-brand-soft);
  border-color: var(--ah-color-brand);
  color: var(--ah-color-brand);
}

.settings__nav-label {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.settings__nav-hint {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.settings__panel {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-5);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.settings__panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.settings__panel-title {
  font-size: 16px;
  font-weight: 600;
}

/* 登录设备块与修改密码表单的间距 */
.settings__devices-head {
  margin-top: var(--ah-space-8);
}

.token-item--pending {
  opacity: 0.65;
}

.token-list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.token-item {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--ah-space-3);
  padding: var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-bg-elevated);
}

.token-item__main {
  flex: 1 1 200px;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.token-item__head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.token-item__name {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.token-item__meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-3);
  font-size: var(--ah-font-size-xs);
}

.token-item__ops {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: var(--ah-space-1);
}

.token-item__scopes {
  display: inline-flex;
  align-items: center;
  gap: var(--ah-space-1);
}

.token-scope-hint {
  font-size: var(--ah-font-size-xs);
}

.usage-list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  margin: var(--ah-space-2) 0 0;
  padding: 0;
  max-height: 360px;
  overflow-y: auto;
  list-style: none;
}

.usage-item {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  padding: var(--ah-space-2);
  border-radius: var(--ah-radius-sm);
  background: var(--ah-color-bg-elevated);
  font-size: var(--ah-font-size-xs);
}

.usage-item__method {
  flex: 0 0 auto;
  width: 52px;
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.usage-item__method--write {
  color: var(--ah-color-warning);
}

.usage-item__path {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.usage-item__time {
  flex: 0 0 auto;
}

.token-secret {
  margin: var(--ah-space-2) 0;
  padding: var(--ah-space-3);
  border: 1px dashed var(--ah-color-brand);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-brand-soft);
  word-break: break-all;
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
}

.settings__static {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text);
}

.settings__select {
  width: 180px;
}

.settings__kb-list {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
}

.settings__actions {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--ah-space-2);
}

.field {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
}

.field__label {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.avatar-uploader {
  display: inline-flex;
}

.avatar-uploader :deep(.el-upload) {
  width: 64px;
  height: 64px;
  border-radius: var(--ah-radius-full);
}

.avatar-uploader__preview {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 64px;
  height: 64px;
  overflow: hidden;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  background: linear-gradient(135deg, #0e7490, #22d3ee);
  color: #ffffff;
  font-size: 22px;
  font-weight: 600;
  cursor: pointer;
  transition:
    border-color var(--ah-duration-fast) var(--ah-ease),
    box-shadow var(--ah-duration-fast) var(--ah-ease);
}

.avatar-uploader .el-upload:hover .avatar-uploader__preview,
.avatar-uploader :deep(.el-upload:focus-visible) .avatar-uploader__preview {
  border-color: var(--ah-color-brand);
  box-shadow: 0 0 0 3px var(--ah-color-brand-soft);
}

.avatar-uploader__image {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.avatar-uploader__mask {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(0, 0, 0, 0.45);
  color: #ffffff;
  font-size: var(--ah-font-size-xs);
  font-weight: 500;
  opacity: 0;
  transition: opacity var(--ah-duration-fast) var(--ah-ease);
}

.avatar-uploader .el-upload:hover .avatar-uploader__mask,
.avatar-uploader :deep(.el-upload:focus-visible) .avatar-uploader__mask,
.avatar-uploader__preview--loading .avatar-uploader__mask {
  opacity: 1;
}

.avatar-uploader__hint {
  font-size: var(--ah-font-size-xs);
}

.profile-readonly-notice {
  margin-bottom: var(--ah-space-4, 16px);
}

.profile-sso-link {
  color: var(--el-color-primary);
  font-weight: 600;
  text-decoration: none;
}

.profile-sso-link:hover {
  text-decoration: underline;
}
</style>
