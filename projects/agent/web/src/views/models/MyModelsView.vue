<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { Refresh } from '@element-plus/icons-vue'
import {
  createMyModelConfig,
  deleteMyModelConfig,
  listMyModelConfigs,
  listOfficialModelConfigs,
  updateMyModelConfig,
  type AdminModelConfig,
} from '@/api/modules/models'
import { showApiError } from '@/utils/errorToast'
import { rsaEncrypt } from '@/utils/crypto'
import { useAuthStore } from '@/stores/auth'
import { useActionLoading } from '@/composables/useActionLoading'

const router = useRouter()
const authStore = useAuthStore()
const { run, isLoading, isRowPending } = useActionLoading('my-models')

/** 官方配置：只读展示，所有用户都能在对话中选择 */
const officialItems = ref<AdminModelConfig[]>([])
/** 个人配置：仅当前用户可增删改 */
const myItems = ref<AdminModelConfig[]>([])

const loading = ref(false)
const saving = ref(false)
const errorMessage = ref('')

const dialogVisible = ref(false)
const editingId = ref('')
const isEditing = computed(() => Boolean(editingId.value))

const form = reactive({
  name: '',
  baseUrl: '',
  modelName: '',
  apiKey: '',
  enabled: true,
})

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  const [official, mine] = await Promise.allSettled([
    listOfficialModelConfigs(),
    listMyModelConfigs(),
  ])
  officialItems.value = official.status === 'fulfilled' ? official.value : []
  myItems.value = mine.status === 'fulfilled' ? mine.value : []
  if (official.status === 'rejected' && mine.status === 'rejected') {
    errorMessage.value = '模型配置加载失败，请稍后重试'
  }
  loading.value = false
}

function resetForm(): void {
  editingId.value = ''
  form.name = ''
  form.baseUrl = ''
  form.modelName = ''
  form.apiKey = ''
  form.enabled = true
}

function openCreate(): void {
  resetForm()
  dialogVisible.value = true
}

function openEdit(item: AdminModelConfig): void {
  editingId.value = item.id
  form.name = item.name
  form.baseUrl = item.baseUrl
  form.modelName = item.modelName
  form.apiKey = ''
  form.enabled = item.enabled
  dialogVisible.value = true
}

async function submit(): Promise<void> {
  if (saving.value) {
    return
  }
  const payload = {
    name: form.name.trim(),
    baseUrl: form.baseUrl.trim(),
    modelName: form.modelName.trim(),
    apiKey: form.apiKey.trim(),
    enabled: form.enabled,
  }
  if (!payload.name || !payload.baseUrl || !payload.modelName) {
    ElMessage.warning('名称、Base URL、模型标识不能为空')
    return
  }
  if (!/^https?:\/\//i.test(payload.baseUrl)) {
    ElMessage.warning('Base URL 需以 http:// 或 https:// 开头')
    return
  }
  if (!isEditing.value && !payload.apiKey) {
    ElMessage.warning('新增模型时必须填写 API Key')
    return
  }
  saving.value = true
  try {
    const encryptedPayload = {
      ...payload,
      apiKey: payload.apiKey ? await rsaEncrypt(payload.apiKey) : payload.apiKey,
    }
    if (editingId.value) {
      await updateMyModelConfig(editingId.value, encryptedPayload)
      ElMessage.success('个人模型配置已更新')
    } else {
      await createMyModelConfig(encryptedPayload)
      ElMessage.success('个人模型配置已新增')
    }
    dialogVisible.value = false
    await load()
  } catch (error) {
    showApiError(error, '保存模型配置失败')
  } finally {
    saving.value = false
  }
}

async function remove(item: AdminModelConfig): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认删除个人模型「${item.name}」？已选择该模型的会话会自动回退到自动路由。`,
      '删除模型',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await deleteMyModelConfig(item.id)
    ElMessage.success('个人模型配置已删除')
    await load()
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

onMounted(load)
</script>

<template>
  <section class="page model-page">
    <header class="model-page__head">
      <div>
        <h2 class="model-page__title">模型配置</h2>
        <p class="model-page__desc text-secondary">
          官方配置由管理员统一维护，所有用户都可以在对话中选择；个人配置仅自己可见、仅自己可用（管理员也可维护自己的个人配置）。密钥加密存储于服务端。
        </p>
      </div>
      <div class="model-page__actions">
        <el-button :loading="isLoading('refresh') || loading" @click="run('refresh', load)">
          <el-icon><Refresh /></el-icon>
          刷新
        </el-button>
        <el-button v-if="authStore.isAdmin" @click="router.push('/admin/models')">
          管理官方配置
        </el-button>
        <el-button type="primary" @click="openCreate">新增个人模型</el-button>
      </div>
    </header>

    <el-alert
      v-if="errorMessage"
      :title="errorMessage"
      type="error"
      show-icon
      :closable="false"
      class="model-page__alert"
    />

    <section class="model-group">
      <div class="model-group__head">
        <h3 class="model-group__title">官方配置</h3>
        <span class="model-group__hint">管理员维护 · 所有用户可用</span>
      </div>
      <div class="model-page__body">
        <table v-if="officialItems.length" class="model-table">
          <thead>
            <tr>
              <th>名称</th>
              <th>模型标识</th>
              <th>Base URL</th>
              <th>状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in officialItems" :key="item.id">
              <td class="model-table__name">
                {{ item.name }}
                <el-tag size="small" effect="plain" class="model-tag">官方</el-tag>
              </td>
              <td class="model-table__mono">{{ item.modelName }}</td>
              <td class="model-table__mono model-table__url">{{ item.baseUrl }}</td>
              <td>
                <el-tag :type="item.enabled ? 'success' : 'info'" size="small" effect="light">
                  {{ item.enabled ? '可用' : '已停用' }}
                </el-tag>
              </td>
            </tr>
          </tbody>
        </table>
        <p v-else-if="!loading" class="model-group__empty">管理员暂未配置官方模型</p>
      </div>
    </section>

    <section class="model-group">
      <div class="model-group__head">
        <h3 class="model-group__title">我的配置</h3>
        <span class="model-group__hint">仅自己可见 · 仅自己可用</span>
      </div>
      <div class="model-page__body">
        <table v-if="myItems.length" class="model-table">
          <thead>
            <tr>
              <th>名称</th>
              <th>模型标识</th>
              <th>Base URL</th>
              <th>API Key</th>
              <th>状态</th>
              <th class="model-table__ops">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="item in myItems" :key="item.id">
              <td class="model-table__name">{{ item.name }}</td>
              <td class="model-table__mono">{{ item.modelName }}</td>
              <td class="model-table__mono model-table__url">{{ item.baseUrl }}</td>
              <td class="model-table__mono">{{ item.apiKeyMasked }}</td>
              <td>
                <el-tag :type="item.enabled ? 'success' : 'info'" size="small" effect="light">
                  {{ item.enabled ? '已启用' : '已停用' }}
                </el-tag>
              </td>
              <td class="model-table__ops">
                <el-button
                  link
                  type="primary"
                  size="small"
                  :disabled="isRowPending(item.id)"
                  @click="openEdit(item)"
                >
                  编辑
                </el-button>
                <el-button
                  link
                  type="danger"
                  size="small"
                  :loading="isLoading('remove', item.id)"
                  :disabled="isRowPending(item.id)"
                  @click="run('remove', () => remove(item), item.id)"
                >
                  删除
                </el-button>
              </td>
            </tr>
          </tbody>
        </table>

        <div v-else-if="!loading" class="model-empty">
          <p class="model-empty__title">还没有个人模型配置</p>
          <p class="model-empty__hint text-muted">
            个人配置不会影响其他用户；新增后即可在对话输入区的模型下拉中选择。
          </p>
          <el-button type="primary" @click="openCreate">新增第一个个人模型</el-button>
        </div>
      </div>
    </section>

    <el-dialog
      v-model="dialogVisible"
      :title="isEditing ? '编辑个人模型' : '新增个人模型'"
      width="560px"
      append-to-body
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <el-form label-position="top" class="model-form" @submit.prevent>
        <el-form-item label="显示名称">
          <el-input v-model="form.name" maxlength="64" placeholder="例如：我的 DeepSeek" :disabled="saving" />
        </el-form-item>
        <el-form-item label="Base URL">
          <el-input
            v-model="form.baseUrl"
            maxlength="512"
            placeholder="https://api.deepseek.com/v1"
            :disabled="saving"
          />
        </el-form-item>
        <el-form-item label="模型标识">
          <el-input
            v-model="form.modelName"
            maxlength="128"
            placeholder="例如：deepseek-chat"
            :disabled="saving"
          />
        </el-form-item>
        <el-form-item :label="isEditing ? 'API Key（留空表示不修改）' : 'API Key'">
          <el-input
            v-model="form.apiKey"
            type="password"
            show-password
            autocomplete="new-password"
            :placeholder="isEditing ? '留空表示不修改' : 'sk-...'"
            :disabled="saving"
          />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" :disabled="saving" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped src="../../styles/model-config.css"></style>

<style scoped>
.model-group {
  margin-bottom: var(--ah-space-5);
}

.model-group__head {
  display: flex;
  align-items: baseline;
  gap: var(--ah-space-2);
  margin-bottom: var(--ah-space-2);
}

.model-group__title {
  margin: 0;
  font-size: var(--ah-font-size-lg);
}

.model-group__hint {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.model-group__empty {
  margin: 0;
  padding: var(--ah-space-8) 0;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.model-tag {
  margin-left: var(--ah-space-1);
  vertical-align: middle;
}
</style>
