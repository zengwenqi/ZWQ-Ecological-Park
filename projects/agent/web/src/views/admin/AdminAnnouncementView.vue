<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { Delete, Plus, Refresh } from '@element-plus/icons-vue'
import {
  createAnnouncement,
  deleteAnnouncement,
  fetchAnnouncementReadStats,
  listAdminAnnouncements,
  publishAnnouncement,
} from '@/api/modules/announcements'
import type {
  Announcement,
  AnnouncementLevel,
  AnnouncementReadStats,
  AnnouncementStatus,
} from '@/types/announcement'
import { formatRelative } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

const { run, isLoading, isRowPending } = useActionLoading('admin-announcement')

const items = ref<Announcement[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const loading = ref(false)
const saving = ref(false)
const publishingId = ref('')
const errorMessage = ref('')
const statusFilter = ref<'all' | AnnouncementStatus>('all')
const showCompose = ref(false)
const statsVisible = ref(false)
const statsLoading = ref(false)
const statsTitle = ref('')
const stats = ref<AnnouncementReadStats | null>(null)

const readRate = computed(() => {
  if (!stats.value || !stats.value.totalUsers) {
    return '0%'
  }
  return `${Math.round((stats.value.readCount / stats.value.totalUsers) * 100)}%`
})

const form = reactive({
  title: '',
  content: '',
  level: 'info' as AnnouncementLevel,
  status: 'published' as AnnouncementStatus,
  publishAt: '' as string,
  pinned: false,
  expiresAt: '' as string,
})

const levelOptions: Array<{ value: AnnouncementLevel; label: string }> = [
  { value: 'info', label: '提示' },
  { value: 'success', label: '成功' },
  { value: 'warning', label: '警告' },
  { value: 'error', label: '重要' },
]

const statusOptions: Array<{ value: AnnouncementStatus; label: string }> = [
  { value: 'published', label: '立即发布' },
  { value: 'scheduled', label: '定时发布' },
  { value: 'draft', label: '存为草稿' },
]

const statusLabels: Record<string, string> = {
  published: '已发布',
  scheduled: '待发布',
  draft: '草稿',
}

const statusFilterOptions: Array<{ value: 'all' | AnnouncementStatus; label: string }> = [
  { value: 'all', label: '全部' },
  { value: 'published', label: '已发布' },
  { value: 'scheduled', label: '待发布' },
  { value: 'draft', label: '草稿' },
]

const levelLabels: Record<string, string> = {
  info: '提示',
  success: '成功',
  warning: '警告',
  error: '重要',
}

const submitLabel = computed(() => {
  if (form.status === 'draft') {
    return '保存草稿'
  }
  return form.status === 'scheduled' ? '加入定时' : '发布公告'
})

function resetForm(): void {
  form.title = ''
  form.content = ''
  form.level = 'info'
  form.status = 'published'
  form.publishAt = ''
  form.pinned = false
  form.expiresAt = ''
}

function openCompose(): void {
  resetForm()
  showCompose.value = true
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listAdminAnnouncements(
      page.value,
      pageSize.value,
      statusFilter.value === 'all' ? undefined : statusFilter.value,
    )
    items.value = result.items ?? []
    total.value = result.total ?? 0
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '公告加载失败')
  } finally {
    loading.value = false
  }
}

function handlePageChange(payload: { page: number; size: number }): void {
  page.value = payload.page
  pageSize.value = payload.size
  void run('page', load)
}

function chooseStatusFilter(value: 'all' | AnnouncementStatus): void {
  if (statusFilter.value === value) {
    return
  }
  statusFilter.value = value
  page.value = 1
  void load()
}

function resolveExpiresAt(): number | null {
  if (!form.expiresAt) {
    return null
  }
  const ts = new Date(form.expiresAt).getTime()
  return Number.isNaN(ts) ? null : ts
}

function resolvePublishAt(): number | null {
  if (!form.publishAt) {
    return null
  }
  const ts = new Date(form.publishAt).getTime()
  return Number.isNaN(ts) ? null : ts
}

async function submit(): Promise<void> {
  if (!form.title.trim() || !form.content.trim()) {
    ElMessage.warning('请填写公告标题与正文')
    return
  }
  const publishAt = form.status === 'scheduled' ? resolvePublishAt() : null
  if (form.status === 'scheduled') {
    if (publishAt === null) {
      ElMessage.warning('请选择定时发布时间')
      return
    }
    if (publishAt <= Date.now()) {
      ElMessage.warning('定时发布时间必须晚于当前时间')
      return
    }
  }
  const expiresAt = resolveExpiresAt()
  if (expiresAt !== null && expiresAt <= Date.now()) {
    ElMessage.warning('过期时间必须晚于当前时间')
    return
  }
  if (expiresAt !== null && publishAt !== null && expiresAt <= publishAt) {
    ElMessage.warning('过期时间必须晚于发布时间')
    return
  }
  saving.value = true
  try {
    await createAnnouncement({
      title: form.title.trim(),
      content: form.content.trim(),
      level: form.level,
      status: form.status,
      publishAt,
      pinned: form.pinned,
      expiresAt,
    })
    ElMessage.success(
      form.status === 'published'
        ? '公告已发布，并已推送站内通知'
        : form.status === 'scheduled'
          ? '公告已加入定时队列'
          : '草稿已保存',
    )
    showCompose.value = false
    resetForm()
    page.value = 1
    await load()
  } catch (error) {
    showApiError(error, '发布失败')
  } finally {
    saving.value = false
  }
}

async function publish(item: Announcement): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认立即发布公告「${item.title}」？`, '发布公告', {
      type: 'warning',
      confirmButtonText: '发布',
      cancelButtonText: '取消',
      closeOnClickModal: false,
      closeOnPressEscape: false,
    })
  } catch {
    return
  }
  publishingId.value = item.id
  try {
    await publishAnnouncement(item.id)
    ElMessage.success('公告已发布')
    await load()
  } catch (error) {
    showApiError(error, '发布失败')
  } finally {
    publishingId.value = ''
  }
}

async function remove(item: Announcement): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除公告「${item.title}」？删除后不可恢复。`, '删除公告', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      closeOnClickModal: false,
      closeOnPressEscape: false,
    })
  } catch {
    return
  }
  try {
    await deleteAnnouncement(item.id)
    ElMessage.success('公告已删除')
    await load()
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

async function openStats(item: Announcement): Promise<void> {
  statsTitle.value = item.title
  stats.value = null
  statsVisible.value = true
  statsLoading.value = true
  try {
    stats.value = await fetchAnnouncementReadStats(item.id)
  } catch (error) {
    showApiError(error, '阅读统计加载失败')
  } finally {
    statsLoading.value = false
  }
}

function expiryText(item: Announcement): string {
  return item.expiresAt ? `有效期至 ${formatRelative(item.expiresAt)}` : '长期有效'
}

function statusTagType(status: string): 'success' | 'warning' | 'info' {
  if (status === 'published') {
    return 'success'
  }
  return status === 'scheduled' ? 'warning' : 'info'
}

function publishTimeText(item: Announcement): string {
  if (!item.publishAt) {
    return ''
  }
  return item.status === 'scheduled'
    ? `将于 ${formatRelative(item.publishAt)} 发布`
    : `发布于 ${formatRelative(item.publishAt)}`
}

onMounted(() => {
  void load()
})
</script>

<template>
  <section class="page ann-page">
    <header class="ann-page__head">
      <div>
        <h1 class="ann-page__title">公告管理</h1>
        <p class="ann-page__sub text-secondary">
          发布后会在所有用户顶部展示，并同步推送一条站内通知；支持定时发布与过期自动下线。
        </p>
      </div>
      <div class="ann-page__actions">
        <el-button
          :icon="Refresh"
          size="small"
          :loading="isLoading('refresh') || loading"
          @click="run('refresh', load)"
        >
          刷新
        </el-button>
        <el-button type="primary" size="small" :icon="Plus" @click="openCompose">
          发布公告
        </el-button>
      </div>
    </header>

    <el-alert v-if="errorMessage" type="error" :closable="false" show-icon :title="errorMessage" />

    <nav class="ann-filters" aria-label="公告状态筛选">
      <button
        v-for="option in statusFilterOptions"
        :key="option.value"
        type="button"
        class="ann-chip"
        :class="{ 'ann-chip--on': statusFilter === option.value }"
        @click="chooseStatusFilter(option.value)"
      >
        {{ option.label }}
      </button>
      <span class="ann-filters__count text-muted">共 {{ total }} 条</span>
    </nav>

    <div v-if="loading" class="ann-empty">加载中…</div>
    <div v-else-if="!items.length" class="ann-empty">
      <p class="ann-empty__title">暂无公告</p>
      <p class="ann-empty__sub">点击右上角「发布公告」创建第一条通知。</p>
    </div>

    <ul v-else class="ann-list">
      <li
        v-for="item in items"
        :key="item.id"
        class="ann-card"
        :class="`ann-card--${item.level}`"
      >
        <div class="ann-card__body">
          <div class="ann-card__head">
            <div class="ann-card__title-line">
              <span class="ann-card__title">{{ item.title }}</span>
              <el-tag v-if="item.pinned" size="small" type="warning">置顶</el-tag>
              <el-tag size="small" :type="statusTagType(item.status)">
                {{ statusLabels[item.status] ?? item.status }}
              </el-tag>
              <el-tag
                size="small"
                :type="item.level === 'error' ? 'danger' : item.level === 'warning' ? 'warning' : item.level === 'success' ? 'success' : 'info'"
              >
                {{ levelLabels[item.level] ?? item.level }}
              </el-tag>
            </div>
            <span class="ann-card__time text-muted">
              {{ item.createdAt ? formatRelative(item.createdAt) : '—' }}
            </span>
          </div>

          <p class="ann-card__content">{{ item.content }}</p>

          <div class="ann-card__meta text-muted">
            <span v-if="item.publisherName">发布人：{{ item.publisherName }}</span>
            <span>{{ expiryText(item) }}</span>
            <span v-if="publishTimeText(item)">{{ publishTimeText(item) }}</span>
          </div>
        </div>

        <div class="ann-card__ops">
          <el-button
            v-if="item.status !== 'published'"
            link
            size="small"
            type="primary"
            :loading="publishingId === item.id"
            :disabled="isRowPending(item.id)"
            @click="run('publish', () => publish(item), item.id)"
          >
            立即发布
          </el-button>
          <el-button
            v-if="item.status === 'published'"
            link
            size="small"
            type="primary"
            :disabled="publishingId === item.id || isRowPending(item.id)"
            @click="openStats(item)"
          >
            阅读统计
          </el-button>
          <el-button
            :icon="Delete"
            link
            size="small"
            type="danger"
            :loading="isLoading('remove', item.id)"
            :disabled="publishingId === item.id || isRowPending(item.id)"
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

    <el-dialog
      v-model="showCompose"
      title="发布公告"
      width="560px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <div class="compose">
        <label class="field">
          <span class="field__label">标题</span>
          <el-input
            v-model="form.title"
            maxlength="120"
            show-word-limit
            placeholder="例如：系统维护通知"
            :disabled="saving"
          />
        </label>
        <label class="field">
          <span class="field__label">正文</span>
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="5"
            maxlength="1000"
            show-word-limit
            placeholder="公告正文，将展示在页面顶部"
            :disabled="saving"
          />
        </label>
        <div class="compose__grid">
          <label class="field">
            <span class="field__label">级别</span>
            <el-select v-model="form.level" :disabled="saving">
              <el-option
                v-for="option in levelOptions"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
          </label>
          <label class="field">
            <span class="field__label">发布方式</span>
            <el-select v-model="form.status" :disabled="saving">
              <el-option
                v-for="option in statusOptions"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
          </label>
          <label v-if="form.status === 'scheduled'" class="field">
            <span class="field__label">定时发布时间</span>
            <el-date-picker
              v-model="form.publishAt"
              type="datetime"
              value-format="YYYY-MM-DDTHH:mm"
              clearable
              placeholder="选择发布时间"
              :disabled="saving"
            />
          </label>
          <label class="field">
            <span class="field__label">过期时间（留空长期有效）</span>
            <el-date-picker
              v-model="form.expiresAt"
              type="datetime"
              value-format="YYYY-MM-DDTHH:mm"
              clearable
              placeholder="选择过期时间"
              :disabled="saving"
            />
          </label>
        </div>
        <div class="compose__extra">
          <el-checkbox v-model="form.pinned" :disabled="saving">置顶展示</el-checkbox>
          <span class="text-muted">发布后立即推送站内通知，可在用户顶部常驻展示</span>
        </div>
      </div>
      <template #footer>
        <el-button :disabled="saving" @click="showCompose = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">
          {{ submitLabel }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="statsVisible"
      title="公告阅读统计"
      width="380px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <p class="ann-stats__title">{{ statsTitle }}</p>
      <p v-if="statsLoading" class="text-secondary">统计中…</p>
      <template v-else-if="stats">
        <div class="ann-stats__row">
          <span class="text-secondary">已读人数</span>
          <strong>{{ stats.readCount }}</strong>
        </div>
        <div class="ann-stats__row">
          <span class="text-secondary">有效用户</span>
          <strong>{{ stats.totalUsers }}</strong>
        </div>
        <div class="ann-stats__row">
          <span class="text-secondary">阅读率</span>
          <strong>{{ readRate }}</strong>
        </div>
      </template>
      <p v-else class="text-secondary">暂无统计数据</p>
    </el-dialog>
  </section>
</template>

<style scoped>
.ann-page {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.ann-page__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.ann-page__title {
  margin: 0 0 var(--ah-space-1);
  font-size: var(--ah-font-size-xl);
  color: var(--ah-color-text);
}

.ann-page__sub {
  margin: 0;
  font-size: var(--ah-font-size-sm);
}

.ann-page__actions {
  display: flex;
  gap: var(--ah-space-2);
}

.ann-filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
}

.ann-filters__count {
  margin-left: auto;
  font-size: var(--ah-font-size-xs);
}

.ann-chip {
  padding: 5px 14px;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-card);
  color: var(--ah-color-text-secondary);
  font-family: inherit;
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
  transition: all var(--ah-duration-fast) var(--ah-ease);
}

.ann-chip:hover {
  border-color: var(--ah-color-brand);
  color: var(--ah-color-brand);
}

.ann-chip--on {
  border-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
  font-weight: 600;
}

.ann-empty {
  padding: var(--ah-space-10) var(--ah-space-4);
  text-align: center;
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
}

.ann-empty__title {
  margin: 0 0 var(--ah-space-1);
  font-size: var(--ah-font-size-base);
  color: var(--ah-color-text);
}

.ann-empty__sub {
  margin: 0;
  font-size: var(--ah-font-size-xs);
}

.ann-list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  margin: 0;
  padding: 0;
  list-style: none;
}

.ann-card {
  position: relative;
  display: flex;
  align-items: flex-start;
  gap: var(--ah-space-4);
  padding: var(--ah-space-4);
  padding-left: calc(var(--ah-space-4) + 4px);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  background: var(--ah-color-card);
  transition:
    border-color var(--ah-duration-fast) var(--ah-ease),
    box-shadow var(--ah-duration-fast) var(--ah-ease);
}

.ann-card::before {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  left: 0;
  width: 3px;
  border-radius: var(--ah-radius-lg) 0 0 var(--ah-radius-lg);
  background: var(--ah-color-info);
}

.ann-card--success::before {
  background: var(--ah-color-success);
}

.ann-card--warning::before {
  background: var(--ah-color-warning);
}

.ann-card--error::before {
  background: var(--ah-color-danger);
}

.ann-card:hover {
  border-color: var(--ah-color-brand);
  box-shadow: var(--ah-shadow-sm);
}

.ann-card__body {
  flex: 1 1 auto;
  min-width: 0;
}

.ann-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-3);
}

.ann-card__title-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
}

.ann-card__title {
  font-size: var(--ah-font-size-base);
  font-weight: 600;
  color: var(--ah-color-text);
}

.ann-card__time {
  flex: 0 0 auto;
  font-size: var(--ah-font-size-xs);
}

.ann-card__content {
  margin: var(--ah-space-2) 0;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}

.ann-card__meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-1) var(--ah-space-3);
  font-size: var(--ah-font-size-xs);
}

.ann-card__ops {
  display: flex;
  flex: 0 0 auto;
  flex-direction: column;
  align-items: flex-end;
  gap: var(--ah-space-1);
}

.compose {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.compose__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: var(--ah-space-3);
}

.compose__extra {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
  font-size: var(--ah-font-size-xs);
}

.ann-stats__title {
  margin: 0 0 var(--ah-space-3);
  font-weight: 600;
}

.ann-stats__row {
  display: flex;
  justify-content: space-between;
  padding: 8px 0;
  border-bottom: 1px dashed var(--ah-color-border);
}

.ann-stats__row:last-child {
  border-bottom: none;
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

.field :deep(.el-date-editor),
.field :deep(.el-select) {
  width: 100%;
}

@media (max-width: 720px) {
  .ann-card {
    flex-direction: column;
    gap: var(--ah-space-2);
  }

  .ann-card__ops {
    flex-direction: row;
    align-items: center;
  }
}
</style>
