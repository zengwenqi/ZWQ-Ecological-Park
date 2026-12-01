<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { Check, Delete, Refresh } from '@element-plus/icons-vue'
import {
  clearNotificationsByType,
  deleteNotification,
  deleteNotificationsBatch,
  listNotificationPreferences,
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
  markNotificationsReadBatch,
  updateNotificationPreferences,
} from '@/api/modules/notifications'
import { useNotifications } from '@/composables/useNotifications'
import type {
  AppNotification,
  NotificationPreference,
  NotificationType,
} from '@/types/notification'
import { formatRelative } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

const router = useRouter()
const { run, isLoading, isRowPending } = useActionLoading('notification')
const { refreshUnread } = useNotifications()

const type = ref<'all' | NotificationType>('all')
const unreadOnly = ref(false)
const page = ref(1)
const pageSize = ref(20)
const items = ref<AppNotification[]>([])
const total = ref(0)
const loading = ref(false)
const errorMessage = ref('')
const selectedIds = ref<string[]>([])
const prefOpen = ref(false)
const prefLoading = ref(false)
const prefSaving = ref(false)
const preferences = ref<NotificationPreference[]>([])

const typeOptions: { value: 'all' | NotificationType; label: string }[] = [
  { value: 'all', label: '全部类型' },
  { value: 'quota', label: '配额提醒' },
  { value: 'security', label: '账号安全' },
  { value: 'eval', label: '评测' },
  { value: 'workflow', label: '工作流' },
  { value: 'system', label: '系统' },
  { value: 'tool', label: '工具' },
]

const levelLabels: Record<string, string> = {
  info: '提示',
  success: '成功',
  warning: '警告',
  error: '错误',
}

const currentTypeLabel = computed(
  () => typeOptions.find((option) => option.value === type.value)?.label ?? '全部类型',
)

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  selectedIds.value = []
  try {
    const result = await listNotifications({
      type: type.value === 'all' ? undefined : type.value,
      unreadOnly: unreadOnly.value,
      page: page.value,
      size: pageSize.value,
    })
    items.value = result.items ?? []
    total.value = result.total ?? 0
    void refreshUnread()
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '通知加载失败')
  } finally {
    loading.value = false
  }
}

function handlePageChange(payload: { page: number; size: number }): void {
  page.value = payload.page
  pageSize.value = payload.size
  void run('page', load)
}

function chooseType(command: string): void {
  type.value = command as 'all' | NotificationType
}

watch([type, unreadOnly], () => {
  page.value = 1
  void load()
})

onMounted(() => {
  void load()
})

async function markRead(item: AppNotification): Promise<void> {
  if (item.read) {
    return
  }
  try {
    await markNotificationRead(item.id)
    item.read = true
    await refreshUnread()
  } catch (error) {
    showApiError(error, '标记已读失败')
  }
}

async function markAll(): Promise<void> {
  try {
    await markAllNotificationsRead()
    items.value = items.value.map((item) => ({ ...item, read: true }))
    await refreshUnread()
    ElMessage.success('已全部标记为已读')
  } catch (error) {
    showApiError(error, '操作失败')
  }
}

async function remove(item: AppNotification): Promise<void> {
  try {
    await deleteNotification(item.id)
    items.value = items.value.filter((current) => current.id !== item.id)
    total.value = Math.max(0, total.value - 1)
    await refreshUnread()
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

async function open(item: AppNotification): Promise<void> {
  if (!item.read) {
    await markRead(item)
  }
  if (item.link) {
    void router.push(item.link)
  }
}

const allSelected = computed(
  () => items.value.length > 0 && selectedIds.value.length === items.value.length,
)

function isSelected(id: string): boolean {
  return selectedIds.value.includes(id)
}

function toggleSelect(id: string, checked: boolean): void {
  if (checked) {
    if (!selectedIds.value.includes(id)) {
      selectedIds.value = [...selectedIds.value, id]
    }
  } else {
    selectedIds.value = selectedIds.value.filter((current) => current !== id)
  }
}

function toggleSelectAll(checked: boolean): void {
  selectedIds.value = checked ? items.value.map((item) => item.id) : []
}

async function batchRead(): Promise<void> {
  if (!selectedIds.value.length) {
    return
  }
  try {
    const count = await markNotificationsReadBatch(selectedIds.value)
    const chosen = new Set(selectedIds.value)
    items.value = items.value.map((item) =>
      chosen.has(item.id) ? { ...item, read: true } : item,
    )
    selectedIds.value = []
    await refreshUnread()
    ElMessage.success(`已标记 ${count} 条为已读`)
  } catch (error) {
    showApiError(error, '批量标记失败')
  }
}

async function batchRemove(): Promise<void> {
  if (!selectedIds.value.length) {
    return
  }
  try {
    await ElMessageBox.confirm(`确认删除选中的 ${selectedIds.value.length} 条通知？`, '批量删除', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    const count = await deleteNotificationsBatch(selectedIds.value)
    const chosen = new Set(selectedIds.value)
    items.value = items.value.filter((item) => !chosen.has(item.id))
    total.value = Math.max(0, total.value - count)
    selectedIds.value = []
    await refreshUnread()
    ElMessage.success(`已删除 ${count} 条通知`)
  } catch (error) {
    showApiError(error, '批量删除失败')
  }
}

const prefLabels: Record<string, string> = {
  quota: '配额提醒',
  security: '账号安全',
  eval: '评测结果',
  workflow: '工作流',
  system: '系统公告',
}

async function togglePrefPanel(): Promise<void> {
  prefOpen.value = !prefOpen.value
  if (!prefOpen.value || preferences.value.length) {
    return
  }
  prefLoading.value = true
  try {
    preferences.value = await listNotificationPreferences()
  } catch (error) {
    showApiError(error, '通知偏好加载失败')
  } finally {
    prefLoading.value = false
  }
}

async function savePref(type: NotificationType, inApp: boolean): Promise<void> {
  const target = preferences.value.find((item) => item.type === type)
  if (!target || target.locked) {
    return
  }
  target.inApp = inApp
  await persistPreferences()
}

/** K-3：把所有类型的偏好一次性提交，避免部分字段被重置 */
function preferencePayload(): Array<{
  type: NotificationType
  inApp: boolean
  dndEnabled: boolean
  dndStart: string | null
  dndEnd: string | null
}> {
  return preferences.value.map((item) => {
    const dnd = !item.locked && item.dndEnabled
    return {
      type: item.type,
      inApp: item.locked ? true : item.inApp,
      dndEnabled: dnd,
      dndStart: dnd ? item.dndStart : null,
      dndEnd: dnd ? item.dndEnd : null,
    }
  })
}

async function persistPreferences(): Promise<void> {
  prefSaving.value = true
  try {
    preferences.value = await updateNotificationPreferences(preferencePayload())
    ElMessage.success('通知偏好已保存')
  } catch (error) {
    showApiError(error, '保存失败')
    try {
      preferences.value = await listNotificationPreferences()
    } catch {
      // 保留当前本地状态，等待用户重试
    }
  } finally {
    prefSaving.value = false
  }
}

async function toggleDnd(pref: NotificationPreference, enabled: boolean): Promise<void> {
  if (pref.locked) {
    return
  }
  pref.dndEnabled = enabled
  if (enabled) {
    pref.dndStart = pref.dndStart || '22:00'
    pref.dndEnd = pref.dndEnd || '08:00'
  }
  await persistPreferences()
}

async function saveDnd(pref: NotificationPreference): Promise<void> {
  if (!pref.dndEnabled) {
    return
  }
  if (!pref.dndStart || !pref.dndEnd) {
    ElMessage.warning('请填写完整的免打扰时段')
    return
  }
  await persistPreferences()
}

const clearing = ref(false)

/** K-3：按当前筛选类型清空通知 */
async function clearCurrentType(): Promise<void> {
  if (type.value === 'all') {
    return
  }
  const label = currentTypeLabel.value
  try {
    await ElMessageBox.confirm(`确认清空全部「${label}」通知？该操作不可恢复。`, '清空通知', {
      type: 'warning',
      confirmButtonText: '清空',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  clearing.value = true
  try {
    const count = await clearNotificationsByType(type.value)
    ElMessage.success(`已清空 ${count} 条${label}通知`)
    page.value = 1
    await load()
  } catch (error) {
    showApiError(error, '清空失败')
  } finally {
    clearing.value = false
  }
}

async function confirmClear(): Promise<void> {
  try {
    await ElMessageBox.confirm('将清除全部未读标记，确认继续？', '全部已读', {
      type: 'warning',
      confirmButtonText: '确认',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  await markAll()
}
</script>

<template>
  <section class="notify-page">
    <header class="notify-page__head">
      <div>
        <h2 class="notify-page__title">通知中心</h2>
        <p class="notify-page__sub">共 {{ total }} 条记录，未读 {{ items.filter((item) => !item.read).length }} 条</p>
      </div>
      <div class="notify-page__actions">
        <el-button
          :icon="Refresh"
          size="small"
          :loading="isLoading('refresh') || loading"
          @click="run('refresh', load)"
        >
          刷新
        </el-button>
        <el-button size="small" :loading="prefLoading" @click="togglePrefPanel">
          {{ prefOpen ? '收起偏好' : '通知偏好' }}
        </el-button>
        <el-button
          :icon="Check"
          size="small"
          type="primary"
          plain
          :loading="isLoading('readAll')"
          @click="run('readAll', confirmClear)"
        >
          全部已读
        </el-button>
      </div>
    </header>

    <div v-if="prefOpen" class="notify-prefs">
      <div class="notify-prefs__head">
        <span class="notify-prefs__title">站内通知类型</span>
        <span class="text-muted">关闭后将不再收到该类型的站内通知，账号安全类通知始终开启。</span>
      </div>
      <p v-if="prefLoading" class="text-secondary">加载中…</p>
      <div v-else class="notify-prefs__list">
        <div
          v-for="pref in preferences"
          :key="pref.type"
          class="notify-prefs__row"
          :class="{ 'notify-prefs__row--locked': pref.locked }"
        >
          <el-checkbox
            :model-value="pref.inApp"
            :disabled="pref.locked || prefSaving"
            @change="savePref(pref.type, $event as boolean)"
          >
            {{ prefLabels[pref.type] ?? pref.type }}
          </el-checkbox>
          <span v-if="pref.locked" class="text-muted">始终开启</span>
          <template v-else>
            <el-checkbox
              :model-value="pref.dndEnabled"
              :disabled="prefSaving"
              @change="toggleDnd(pref, $event as boolean)"
            >
              免打扰
            </el-checkbox>
            <template v-if="pref.dndEnabled">
              <el-time-picker
                v-model="pref.dndStart"
                format="HH:mm"
                value-format="HH:mm"
                class="notify-prefs__time"
                :disabled="prefSaving"
                @change="saveDnd(pref)"
              />
              <span class="text-muted">至</span>
              <el-time-picker
                v-model="pref.dndEnd"
                format="HH:mm"
                value-format="HH:mm"
                class="notify-prefs__time"
                :disabled="prefSaving"
                @change="saveDnd(pref)"
              />
              <span class="text-muted">免打扰时段内该类型通知不会入库</span>
            </template>
          </template>
        </div>
      </div>
    </div>

    <div class="notify-page__filters">
      <button
        type="button"
        class="notify-chip"
        :class="{ 'notify-chip--on': !unreadOnly }"
        @click="unreadOnly = false"
      >
        全部
      </button>
      <button
        type="button"
        class="notify-chip"
        :class="{ 'notify-chip--on': unreadOnly }"
        @click="unreadOnly = true"
      >
        未读
      </button>

      <el-dropdown trigger="click" @command="chooseType">
        <button type="button" class="notify-chip notify-chip--drop">
          {{ currentTypeLabel }} ▾
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item v-for="option in typeOptions" :key="option.value" :command="option.value">
              {{ option.label }}
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>

      <span class="notify-page__spacer" />

      <el-button
        v-if="type !== 'all'"
        size="small"
        type="danger"
        plain
        :loading="clearing"
        @click="clearCurrentType"
      >
        清空{{ currentTypeLabel }}
      </el-button>
      <el-checkbox
        :model-value="allSelected"
        :disabled="!items.length"
        @change="toggleSelectAll($event as boolean)"
      >
        全选本页
      </el-checkbox>
      <el-button
        size="small"
        :loading="isLoading('batchRead')"
        :disabled="!selectedIds.length || isLoading('batchRead')"
        @click="run('batchRead', batchRead)"
      >
        批量已读{{ selectedIds.length ? ` (${selectedIds.length})` : '' }}
      </el-button>
      <el-button
        size="small"
        type="danger"
        plain
        :loading="isLoading('batchRemove')"
        :disabled="!selectedIds.length || isLoading('batchRemove')"
        @click="run('batchRemove', batchRemove)"
      >
        批量删除{{ selectedIds.length ? ` (${selectedIds.length})` : '' }}
      </el-button>
    </div>

    <el-alert v-if="errorMessage" type="error" :closable="false" show-icon :title="errorMessage" />

    <p v-if="loading" class="notify-page__hint">加载中…</p>
    <p v-else-if="!items.length" class="notify-page__hint">暂无通知</p>

    <ul v-else class="notify-list">
      <li
        v-for="item in items"
        :key="item.id"
        class="notify-item"
        :class="{ 'notify-item--unread': !item.read }"
      >
        <el-checkbox
          class="notify-item__check"
          :model-value="isSelected(item.id)"
          @change="toggleSelect(item.id, $event as boolean)"
        />
        <span class="notify-item__dot" :class="{ 'notify-item__dot--on': !item.read }" />
        <div class="notify-item__main" @click="open(item)">
          <div class="notify-item__head">
            <span class="notify-item__title">{{ item.title }}</span>
            <el-tag size="small" :type="item.level === 'error' ? 'danger' : item.level === 'warning' ? 'warning' : item.level === 'success' ? 'success' : 'info'">
              {{ levelLabels[item.level] ?? item.level }}
            </el-tag>
            <span class="notify-item__time">{{ item.createdAt ? formatRelative(item.createdAt) : '' }}</span>
          </div>
          <p class="notify-item__content">{{ item.content }}</p>
        </div>
        <div class="notify-item__ops">
          <el-button
            v-if="!item.read"
            link
            size="small"
            type="primary"
            :loading="isLoading('read', item.id)"
            :disabled="isRowPending(item.id)"
            @click="run('read', () => markRead(item), item.id)"
          >
            已读
          </el-button>
          <el-button
            :icon="Delete"
            link
            size="small"
            type="danger"
            :loading="isLoading('remove', item.id)"
            :disabled="isRowPending(item.id)"
            @click="run('remove', () => remove(item), item.id)"
          >
            删除
          </el-button>
        </div>
      </li>
    </ul>

    <TablePager
      v-if="total > 0"
      :total="total"
      :page="page"
      :size="pageSize"
      :page-sizes="[10, 20, 50, 100]"
      :disabled="isLoading('page')"
      @change="handlePageChange"
    />
  </section>
</template>

<style scoped>
.notify-page {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-5);
  max-width: 960px;
}

.notify-page__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-3);
}

.notify-page__title {
  margin: 0;
  font-size: var(--ah-font-size-lg);
}

.notify-page__sub {
  margin: var(--ah-space-1) 0 0;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-xs);
}

.notify-page__actions {
  display: flex;
  gap: var(--ah-space-2);
}

.notify-page__filters {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.notify-page__spacer {
  flex: 1 1 auto;
}

.notify-prefs {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-bg-elevated);
}

.notify-prefs__head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  font-size: var(--ah-font-size-xs);
}

.notify-prefs__title {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
}

.notify-prefs__list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.notify-prefs__row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
}

.notify-prefs__time {
  --el-date-editor-width: 110px;
}

.notify-item__check {
  margin-top: 2px;
}

.notify-chip {
  padding: 3px 10px;
  border: 1px solid var(--ah-color-border);
  border-radius: 999px;
  background: transparent;
  color: var(--ah-color-text-secondary);
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  cursor: pointer;
}

.notify-chip--on,
.notify-chip:hover {
  border-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
}

.notify-page__hint {
  padding: var(--ah-space-6) 0;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  text-align: center;
}

.notify-list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  margin: 0;
  padding: 0;
  list-style: none;
}

.notify-item {
  display: flex;
  align-items: flex-start;
  gap: var(--ah-space-2);
  padding: var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-bg-elevated);
}

.notify-item--unread {
  border-color: var(--ah-color-brand);
}

.notify-item__dot {
  flex: 0 0 auto;
  width: 8px;
  height: 8px;
  margin-top: 7px;
  border-radius: 50%;
  background: var(--ah-color-border);
}

.notify-item__dot--on {
  background: var(--ah-color-brand);
}

.notify-item__main {
  flex: 1 1 auto;
  min-width: 0;
  cursor: pointer;
}

.notify-item__head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.notify-item__title {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
}

.notify-item__time {
  margin-left: auto;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-xs);
}

.notify-item__content {
  margin: var(--ah-space-1) 0 0;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-xs);
  line-height: 1.6;
}

.notify-item__ops {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: var(--ah-space-1);
}
</style>
