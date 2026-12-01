<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { downloadAuditLogs, listAuditLogs, type AuditLogQuery } from '@/api/modules/tools'
import type { AuditLog, AuditLogCategory } from '@/types/tool'
import { formatDateTime } from '@/utils/time'
import { apiErrorMessage, showApiError } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

const { run, isLoading } = useActionLoading('audit-trail')

interface TabItem {
  value: AuditLogCategory
  label: string
  hint: string
}

const tabs: TabItem[] = [
  { value: 'all', label: '全部', hint: '所有留痕记录' },
  { value: 'approval', label: '审批', hint: '权限申请与模板审核' },
  { value: 'tool', label: '工具', hint: '工具调用、服务与模板变更' },
  { value: 'knowledge', label: '知识库', hint: '文档上传、删除与重试' },
  { value: 'account', label: '账号与权限', hint: '用户、角色、模型与 Prompt 变更' },
  { value: 'workflow', label: '工作流', hint: '工作流运行记录' },
  { value: 'other', label: '其它', hint: '未归类的动作' },
]

const ACTION_LABELS: Record<string, string> = {
  'tool.permission.request.create': '提交工具权限申请',
  'tool.permission.request.decide': '审批工具权限申请',
  'tool.template.submit': '提交模板审核',
  'tool.template.review': '审核 MCP 模板',
  'tool.call': '调用工具',
  'tool.permission.update': '更新工具授权',
  'tool.server.create': '新增 MCP 服务',
  'tool.server.update': '修改 MCP 服务',
  'tool.server.delete': '删除 MCP 服务',
  'tool.server.test': '测试 MCP 服务',
  'tool.template.create': '创建模板',
  'tool.template.update': '修改模板',
  'tool.template.publish': '发布模板版本',
  'tool.template.install': '安装模板',
  'tool.template.uninstall': '卸载模板',
  'tool.template.upgrade': '升级模板',
  'admin.user.update': '编辑用户',
  'admin.user.delete': '删除用户',
  'admin.user.reset-password': '重置用户密码',
  'admin.prompt.create': '创建 Prompt',
  'admin.prompt.publish': '发布 Prompt',
  'admin.prompt.rollback': '回滚 Prompt',
  'doc.upload': '上传文档',
  'doc.delete': '删除文档',
  'doc.retry': '重试文档解析',
  'kb.delete': '删除知识库',
  'auth.login': '登录',
  'auth.logout': '登出',
  'workflow.run': '运行工作流',
}

const ACTION_OPTIONS: Record<AuditLogCategory, string[]> = {
  all: Object.keys(ACTION_LABELS),
  approval: [
    'tool.permission.request.create',
    'tool.permission.request.decide',
    'tool.template.submit',
    'tool.template.review',
  ],
  tool: [
    'tool.call',
    'tool.permission.update',
    'tool.server.create',
    'tool.server.update',
    'tool.server.delete',
    'tool.server.test',
    'tool.template.create',
    'tool.template.update',
    'tool.template.publish',
    'tool.template.install',
    'tool.template.uninstall',
    'tool.template.upgrade',
  ],
  knowledge: ['doc.upload', 'doc.delete', 'doc.retry', 'kb.delete'],
  account: [
    'auth.login',
    'auth.logout',
    'admin.user.update',
    'admin.user.delete',
    'admin.user.reset-password',
    'admin.prompt.create',
    'admin.prompt.publish',
    'admin.prompt.rollback',
  ],
  workflow: ['workflow.run'],
  other: [],
}

const activeTab = ref<AuditLogCategory>('all')
const logs = ref<AuditLog[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(8)
const loading = ref(false)
const errorMessage = ref('')
const actionFilter = ref('')
const resultFilter = ref('')
const dateRange = ref<[Date, Date] | null>(null)
const expandedId = ref('')
const exporting = ref<'' | 'csv' | 'json'>('')

const currentTab = computed(() => tabs.find((tab) => tab.value === activeTab.value) ?? tabs[0])
const actionOptions = computed(() =>
  (ACTION_OPTIONS[activeTab.value] ?? []).map((value) => ({
    value,
    label: ACTION_LABELS[value] ?? value,
  })),
)
const hasFilter = computed(
  () => Boolean(actionFilter.value || resultFilter.value || dateRange.value),
)

function actionLabel(action: string): string {
  return ACTION_LABELS[action] ?? action
}

function buildQuery(): AuditLogQuery {
  const query: AuditLogQuery = {
    category: activeTab.value === 'all' ? undefined : activeTab.value,
    action: actionFilter.value || undefined,
    result: resultFilter.value || undefined,
    page: page.value,
    size: pageSize.value,
  }
  if (dateRange.value) {
    const [start, end] = dateRange.value
    const from = new Date(start)
    from.setHours(0, 0, 0, 0)
    const to = new Date(end)
    to.setHours(23, 59, 59, 999)
    query.from = from.getTime()
    query.to = to.getTime()
  }
  return query
}

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const data = await listAuditLogs(buildQuery())
    logs.value = data.items
    total.value = data.total
    expandedId.value = ''
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '留痕记录加载失败')
  } finally {
    loading.value = false
  }
}

function search(): void {
  page.value = 1
  void load()
}

function switchTab(tab: AuditLogCategory): void {
  if (activeTab.value === tab) {
    return
  }
  activeTab.value = tab
  actionFilter.value = ''
  page.value = 1
  void load()
}

function reset(): void {
  actionFilter.value = ''
  resultFilter.value = ''
  dateRange.value = null
  page.value = 1
  void load()
}

function handlePageChange(payload: { page: number; size: number }): void {
  page.value = payload.page
  pageSize.value = payload.size
  void run('page', load)
}

function toggleDetail(id: string): void {
  expandedId.value = expandedId.value === id ? '' : id
}

function detailText(log: AuditLog): string {
  if (!log.detail || Object.keys(log.detail).length === 0) {
    return ''
  }
  try {
    return JSON.stringify(log.detail, null, 2)
  } catch {
    return ''
  }
}

async function exportLogs(format: 'csv' | 'json'): Promise<void> {
  exporting.value = format
  try {
    const query = buildQuery()
    delete query.page
    delete query.size
    await downloadAuditLogs({ ...query, format })
    ElMessage.success(`已导出当前分类的${format.toUpperCase()}文件`)
  } catch (error) {
    showApiError(error, '导出失败，请稍后重试')
  } finally {
    exporting.value = ''
  }
}

onMounted(() => {
  void load()
})
</script>

<template>
  <div class="page audit-trail">
    <header class="audit-trail__header">
      <div>
        <h1 class="audit-trail__title">操作留痕</h1>
        <p class="text-secondary">
          审批、工具、知识库、账号与工作流的操作记录，按类型分 tab 查看，仅管理员可见
        </p>
      </div>
      <div class="audit-trail__export">
        <el-button
          size="small"
          :loading="exporting === 'csv'"
          :disabled="Boolean(exporting)"
          @click="exportLogs('csv')"
        >
          导出 CSV
        </el-button>
        <el-button
          size="small"
          :loading="exporting === 'json'"
          :disabled="Boolean(exporting)"
          @click="exportLogs('json')"
        >
          导出 JSON
        </el-button>
      </div>
    </header>

    <nav class="audit-trail__tabs">
      <button
        v-for="tab in tabs"
        :key="tab.value"
        type="button"
        class="audit-trail__tab"
        :class="{ 'is-active': activeTab === tab.value }"
        @click="switchTab(tab.value)"
      >
        {{ tab.label }}
      </button>
    </nav>
    <p class="audit-trail__hint">{{ currentTab.hint }}</p>

    <section class="audit-trail__filters">
      <el-select
        v-model="actionFilter"
        class="audit-trail__select"
        clearable
        placeholder="全部动作"
        :disabled="isLoading('refresh')"
        @change="run('refresh', search)"
      >
        <el-option
          v-for="option in actionOptions"
          :key="option.value"
          :label="option.label"
          :value="option.value"
        />
      </el-select>
      <el-select
        v-model="resultFilter"
        class="audit-trail__select"
        clearable
        placeholder="全部结果"
        :disabled="isLoading('refresh')"
        @change="run('refresh', search)"
      >
        <el-option label="成功" value="success" />
        <el-option label="失败" value="failed" />
      </el-select>
      <el-date-picker
        v-model="dateRange"
        class="audit-trail__date"
        type="daterange"
        range-separator="至"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        :disabled="isLoading('refresh')"
        @change="run('refresh', search)"
      />
      <el-button :loading="isLoading('refresh')" @click="run('refresh', search)">查询</el-button>
      <el-button
        :loading="isLoading('refresh')"
        :disabled="!hasFilter || isLoading('refresh')"
        @click="run('refresh', reset)"
      >
        重置
      </el-button>
    </section>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <div v-if="loading" class="audit-trail__empty">加载中…</div>
    <div v-else-if="!logs.length" class="audit-trail__empty">暂无留痕记录</div>
    <div v-else class="audit-trail__table-wrap">
      <table class="audit-trail__table">
        <thead>
          <tr>
            <th>时间</th>
            <th>操作人</th>
            <th>动作</th>
            <th>资源</th>
            <th>结果</th>
            <th>IP</th>
            <th>详情</th>
          </tr>
        </thead>
        <tbody>
          <template v-for="log in logs" :key="log.id">
            <tr>
              <td class="audit-trail__time">{{ formatDateTime(log.createdAt) }}</td>
              <td>
                <div>{{ log.userName || '系统' }}</div>
                <div class="audit-trail__sub">{{ log.userId || '—' }}</div>
              </td>
              <td>
                <div>{{ actionLabel(log.action) }}</div>
                <div class="audit-trail__sub">{{ log.action }}</div>
              </td>
              <td>
                <div>{{ log.resourceType || '—' }}</div>
                <div class="audit-trail__sub">{{ log.resourceId || '—' }}</div>
              </td>
              <td>
                <el-tag size="small" :type="log.result === 'success' ? 'success' : 'danger'">
                  {{ log.result === 'success' ? '成功' : '失败' }}
                </el-tag>
              </td>
              <td class="audit-trail__sub">{{ log.ip || '—' }}</td>
              <td>
                <el-button
                  v-if="detailText(log)"
                  size="small"
                  text
                  @click="toggleDetail(log.id)"
                >
                  {{ expandedId === log.id ? '收起' : '查看' }}
                </el-button>
                <span v-else class="audit-trail__sub">—</span>
              </td>
            </tr>
            <tr v-if="expandedId === log.id" class="audit-trail__detail-row">
              <td colspan="7">
                <pre class="audit-trail__detail">{{ detailText(log) }}</pre>
                <p class="audit-trail__trace">TraceId：{{ log.traceId || '—' }}</p>
              </td>
            </tr>
          </template>
        </tbody>
      </table>
    </div>

    <TablePager
      v-if="total > 0"
      align="center"
      :total="total"
      :page="page"
      :size="pageSize"
      :page-sizes="[8, 16, 32, 64]"
      :disabled="isLoading('page')"
      @change="handlePageChange"
    />
  </div>
</template>

<style scoped>
.audit-trail {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.audit-trail__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.audit-trail__title {
  margin: 0 0 var(--ah-space-1);
  font-size: var(--ah-font-size-xl);
  color: var(--ah-color-text);
}

.audit-trail__export {
  display: flex;
  gap: var(--ah-space-2);
}

.audit-trail__tabs {
  display: flex;
  gap: var(--ah-space-1);
  padding: 4px;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card-muted);
  overflow-x: auto;
}

.audit-trail__tab {
  flex: 0 0 auto;
  padding: 6px 14px;
  border: none;
  border-radius: var(--ah-radius-sm);
  background: transparent;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
  transition: all var(--ah-duration-fast) var(--ah-ease);
}

.audit-trail__tab:hover {
  color: var(--ah-color-text);
}

.audit-trail__tab.is-active {
  background: var(--ah-color-card);
  color: var(--ah-color-primary);
  font-weight: 600;
  box-shadow: var(--ah-shadow-sm);
}

.audit-trail__hint {
  margin: 0;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.audit-trail__filters {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.audit-trail__select {
  width: 200px;
}

.audit-trail__date {
  width: 260px;
}

.audit-trail__empty {
  padding: var(--ah-space-8) 0;
  text-align: center;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
}

.audit-trail__table-wrap {
  overflow-x: auto;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card);
}

.audit-trail__table {
  width: 100%;
  min-width: 880px;
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.audit-trail__table th,
.audit-trail__table td {
  padding: var(--ah-space-2) var(--ah-space-3);
  text-align: left;
  border-bottom: 1px solid var(--ah-color-border);
  color: var(--ah-color-text);
  vertical-align: top;
}

.audit-trail__table th {
  font-weight: 600;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  white-space: nowrap;
}

.audit-trail__table tbody tr:hover {
  background: var(--ah-color-card-muted);
}

.audit-trail__time {
  white-space: nowrap;
}

.audit-trail__sub {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  word-break: break-all;
}

.audit-trail__detail-row td {
  background: var(--ah-color-card-muted);
}

.audit-trail__detail {
  margin: 0;
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  line-height: 1.6;
  color: var(--ah-color-text);
  white-space: pre-wrap;
  word-break: break-all;
}

.audit-trail__trace {
  margin: var(--ah-space-2) 0 0;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

@media (max-width: 768px) {
  .audit-trail__select,
  .audit-trail__date {
    width: 100%;
  }
}
</style>
