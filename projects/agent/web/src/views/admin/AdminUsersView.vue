<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { deleteUser, listUsers, resetUserPassword, updateUser } from '@/api/modules/admin'
import type { AdminUser } from '@/types/admin'
import type { UserRole } from '@/types/domain'
import { rsaEncrypt } from '@/utils/crypto'
import { formatDateTime } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import { useAuthStore } from '@/stores/auth'
import TablePager from '@/components/common/TablePager.vue'

const { run, isLoading } = useActionLoading('admin-users')
const authStore = useAuthStore()

const keyword = ref('')
const statusFilter = ref('')
const users = ref<AdminUser[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const loading = ref(false)
const errorMessage = ref('')

function statusLabel(status: number): string {
  return status === 1 ? '启用' : '禁用'
}

function roleLabel(role: string): string {
  return role === 'admin' ? '管理员' : '普通用户'
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listUsers({
      keyword: keyword.value.trim() || undefined,
      status: statusFilter.value ? Number(statusFilter.value) : undefined,
      page: page.value,
      size: pageSize.value,
    })
    users.value = result.items
    total.value = result.total
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '用户列表加载失败')
  } finally {
    loading.value = false
  }
}

function search(): Promise<void> {
  page.value = 1
  return load()
}

function handlePageChange(payload: { page: number; size: number }): void {
  page.value = payload.page
  pageSize.value = payload.size
  void run('page', load)
}

const showEdit = ref(false)
const editSaving = ref(false)
const editingUser = ref<AdminUser | null>(null)
const editForm = reactive({
  status: 1,
  dailyTokenQuota: 100000,
  role: 'user' as UserRole,
})

function openEdit(user: AdminUser): void {
  editingUser.value = user
  editForm.status = user.status === 2 ? 2 : 1
  editForm.dailyTokenQuota = user.dailyTokenQuota
  editForm.role = user.role
  showEdit.value = true
}

async function submitEdit(): Promise<void> {
  if (!editingUser.value) {
    return
  }
  const quota = Number(editForm.dailyTokenQuota)
  if (!Number.isFinite(quota) || quota <= 0) {
    ElMessage.warning('每日配额需为正整数')
    return
  }
  editSaving.value = true
  try {
    await updateUser(editingUser.value.id, {
      status: editForm.status,
      dailyTokenQuota: quota,
      role: editForm.role,
    })
    ElMessage.success('用户信息已更新')
    showEdit.value = false
    await load()
  } catch (error) {
    showApiError(error, '保存失败')
  } finally {
    editSaving.value = false
  }
}

const showReset = ref(false)
const resetSaving = ref(false)
const resettingUser = ref<AdminUser | null>(null)
const resetForm = reactive({
  newPassword: '',
  confirmPassword: '',
})
const PASSWORD_PATTERN = /^(?=.*[A-Za-z])(?=.*\d).{8,64}$/

function openReset(user: AdminUser): void {
  resettingUser.value = user
  resetForm.newPassword = ''
  resetForm.confirmPassword = ''
  showReset.value = true
}

async function submitReset(): Promise<void> {
  if (!resettingUser.value) {
    return
  }
  if (!PASSWORD_PATTERN.test(resetForm.newPassword)) {
    ElMessage.warning('密码需为 8-64 位且同时包含字母和数字')
    return
  }
  if (resetForm.newPassword !== resetForm.confirmPassword) {
    ElMessage.warning('两次输入的密码不一致')
    return
  }
  resetSaving.value = true
  try {
    await resetUserPassword(resettingUser.value.id, await rsaEncrypt(resetForm.newPassword))
    ElMessage.success('密码已重置，该用户所有会话已失效')
    showReset.value = false
  } catch (error) {
    showApiError(error, '重置密码失败')
  } finally {
    resetSaving.value = false
  }
}

const showDelete = ref(false)
const deletingUser = ref<AdminUser | null>(null)
const deleteSaving = ref(false)
const deleteConfirm = ref('')

const deleteConfirmMatched = computed(() => {
  const target = deletingUser.value
  return target !== null && deleteConfirm.value.trim() === target.username
})

function isSelf(user: AdminUser): boolean {
  return authStore.user?.id === user.id
}

function openDelete(user: AdminUser): void {
  deletingUser.value = user
  deleteConfirm.value = ''
  showDelete.value = true
}

async function submitDelete(): Promise<void> {
  if (!deletingUser.value || deleteSaving.value) {
    return
  }
  if (!deleteConfirmMatched.value) {
    ElMessage.warning('请输入完整用户名以确认删除')
    return
  }
  deleteSaving.value = true
  try {
    await deleteUser(deletingUser.value.id, deleteConfirm.value.trim())
    ElMessage.success(`账号「${deletingUser.value.username}」已删除`)
    showDelete.value = false
    if (users.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await load()
  } catch (error) {
    showApiError(error, '删除账号失败')
  } finally {
    deleteSaving.value = false
  }
}

onMounted(() => {
  void load()
})
</script>

<template>
  <div class="page admin-users">
    <header class="admin-users__header">
      <div>
        <h1 class="admin-users__title">用户管理</h1>
        <p class="text-secondary">查看全部用户，调整账号状态、角色与每日 Token 配额</p>
      </div>
    </header>

    <section class="admin-users__filters">
      <el-input
        v-model="keyword"
        class="admin-users__search"
        placeholder="按用户名或昵称搜索"
        clearable
        @keyup.enter="search"
        @clear="search"
      />
      <el-select v-model="statusFilter" class="admin-users__select" @change="search">
        <el-option label="全部状态" value="" />
        <el-option label="启用" value="1" />
        <el-option label="禁用" value="2" />
      </el-select>
      <el-button :loading="isLoading('search')" @click="run('search', search)">查询</el-button>
    </section>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <div v-if="loading" class="admin-users__hint">加载中…</div>
    <div v-else-if="!users.length" class="admin-users__hint">暂无用户</div>
    <div v-else class="admin-users__table-wrap">
      <table class="admin-users__table">
        <thead>
          <tr>
            <th>用户</th>
            <th>邮箱</th>
            <th>角色</th>
            <th>状态</th>
            <th>每日配额</th>
            <th>最近登录</th>
            <th>注册时间</th>
            <th>操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="user in users" :key="user.id">
            <td>
              <div class="admin-users__name">{{ user.nickname || user.username }}</div>
              <div class="admin-users__username">{{ user.username }}</div>
            </td>
            <td>{{ user.email || '—' }}</td>
            <td>
              <el-tag size="small" :type="user.role === 'admin' ? 'success' : 'info'">
                {{ roleLabel(user.role) }}
              </el-tag>
            </td>
            <td>
              <el-tag size="small" :type="user.status === 1 ? 'success' : 'danger'">
                {{ statusLabel(user.status) }}
              </el-tag>
            </td>
            <td>{{ user.dailyTokenQuota.toLocaleString('zh-CN') }}</td>
            <td>{{ user.lastLoginAt ? formatDateTime(user.lastLoginAt) : '—' }}</td>
            <td>{{ formatDateTime(user.createdAt) }}</td>
            <td class="admin-users__actions">
              <el-button size="small" @click="openEdit(user)">编辑</el-button>
              <el-button size="small" @click="openReset(user)">重置密码</el-button>
              <el-button
                size="small"
                type="danger"
                plain
                :disabled="isSelf(user)"
                :title="isSelf(user) ? '不能删除当前登录账号' : ''"
                @click="openDelete(user)"
              >
                删除
              </el-button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <TablePager
      v-if="total > 0"
      :total="total"
      :page="page"
      :size="pageSize"
      :page-sizes="[10, 20, 50, 100]"
      :disabled="isLoading('page')"
      @change="handlePageChange"
    />

    <div v-if="showEdit && editingUser" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">编辑用户 · {{ editingUser.username }}</h2>
        <label class="field">
          <span class="field__label">账号状态</span>
          <el-select v-model.number="editForm.status" class="admin-users__select" :disabled="editSaving">
            <el-option label="启用" :value="1" />
            <el-option label="禁用" :value="2" />
          </el-select>
        </label>
        <label class="field">
          <span class="field__label">角色</span>
          <el-select v-model="editForm.role" class="admin-users__select" :disabled="editSaving">
            <el-option label="普通用户" value="user" />
            <el-option label="管理员" value="admin" />
          </el-select>
        </label>
        <label class="field">
          <span class="field__label">每日 Token 配额</span>
          <el-input-number
            v-model.number="editForm.dailyTokenQuota"
            controls-position="right"
            :disabled="editSaving"
          />
        </label>
        <p class="text-muted admin-users__tip">
          禁用或调整角色后该用户所有登录令牌立即失效；配额调整即时生效。
        </p>
        <div class="modal__actions">
          <el-button :disabled="editSaving" @click="showEdit = false">取消</el-button>
          <el-button type="primary" :loading="editSaving" @click="submitEdit">保存</el-button>
        </div>
      </div>
    </div>

    <div v-if="showReset && resettingUser" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">重置密码 · {{ resettingUser.username }}</h2>
        <label class="field">
          <span class="field__label">新密码</span>
          <el-input v-model="resetForm.newPassword" type="password" show-password :disabled="resetSaving" />
        </label>
        <label class="field">
          <span class="field__label">确认新密码</span>
          <el-input
            v-model="resetForm.confirmPassword"
            type="password"
            show-password
            :disabled="resetSaving"
          />
        </label>
        <p class="text-muted admin-users__tip">
          密码需为 8-64 位且同时包含字母和数字；重置成功后该用户全部会话立即失效。
        </p>
        <div class="modal__actions">
          <el-button :disabled="resetSaving" @click="showReset = false">取消</el-button>
          <el-button type="primary" :loading="resetSaving" @click="submitReset">确认重置</el-button>
        </div>
      </div>
    </div>

    <el-dialog
      v-model="showDelete"
      title="删除账号"
      width="460px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <div v-if="deletingUser" class="delete-user">
        <el-alert
          type="warning"
          :closable="false"
          show-icon
          title="删除后该账号将立即失效，且无法在界面中恢复。"
        />
        <div class="delete-user__target">
          <div class="delete-user__avatar">
            {{ (deletingUser.nickname || deletingUser.username).slice(0, 1).toUpperCase() }}
          </div>
          <div class="delete-user__info">
            <div class="delete-user__name">{{ deletingUser.nickname || deletingUser.username }}</div>
            <div class="delete-user__meta">
              {{ deletingUser.username }} · {{ roleLabel(deletingUser.role) }} ·
              {{ deletingUser.email || '未绑定邮箱' }}
            </div>
          </div>
        </div>
        <ul class="delete-user__impact">
          <li>立即失效全部登录会话、刷新令牌与个人访问令牌</li>
          <li>清除该账号全部信任设备，再次登录需重新验证</li>
          <li>账号以软删除保留用于审计追溯，历史数据不再可访问</li>
        </ul>
        <label class="field">
          <span class="field__label">
            请输入用户名 <strong>{{ deletingUser.username }}</strong> 以确认删除
          </span>
          <el-input
            v-model="deleteConfirm"
            :disabled="deleteSaving"
            placeholder="输入完整用户名"
            @keyup.enter="submitDelete"
          />
        </label>
      </div>
      <template #footer>
        <el-button :disabled="deleteSaving" @click="showDelete = false">取消</el-button>
        <el-button
          type="danger"
          :loading="deleteSaving"
          :disabled="!deleteConfirmMatched"
          @click="submitDelete"
        >
          确认删除
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.admin-users {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.admin-users__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.admin-users__filters {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.admin-users__search {
  max-width: 320px;
}

.admin-users__select {
  width: 140px;
}

.admin-users__hint {
  padding: var(--ah-space-8);
  text-align: center;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.admin-users__table-wrap {
  overflow-x: auto;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.admin-users__table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.admin-users__table th,
.admin-users__table td {
  padding: var(--ah-space-2) var(--ah-space-3);
  text-align: left;
  border-bottom: 1px solid var(--ah-color-border);
  vertical-align: middle;
}

.admin-users__table th {
  color: var(--ah-color-text-secondary);
  font-weight: 600;
  white-space: nowrap;
}

.admin-users__table tbody tr:last-child td {
  border-bottom: none;
}

.admin-users__actions {
  display: flex;
  gap: var(--ah-space-1);
  white-space: nowrap;
}

.admin-users__name {
  font-weight: 600;
}

.admin-users__username {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.admin-users__tip {
  font-size: var(--ah-font-size-xs);
}

.modal-mask {
  position: fixed;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--ah-color-overlay);
  z-index: 200;
}

.modal {
  width: min(480px, calc(100vw - 32px));
  max-height: calc(100vh - 64px);
  overflow: auto;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-6);
  background: var(--ah-color-bg-elevated);
  border-radius: var(--ah-radius-lg);
  box-shadow: var(--ah-shadow-lg);
}

.modal__title {
  font-size: 18px;
  font-weight: 600;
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

.modal__actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-2);
}

.delete-user {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.delete-user__target {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
  padding: var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card-muted);
}

.delete-user__avatar {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
  font-weight: 600;
}

.delete-user__name {
  font-weight: 600;
}

.delete-user__meta {
  margin-top: 2px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.delete-user__impact {
  margin: 0;
  padding-left: 18px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  line-height: 1.6;
}

.delete-user .field__label strong {
  color: var(--ah-color-text);
  font-family: var(--ah-font-mono);
}
</style>
