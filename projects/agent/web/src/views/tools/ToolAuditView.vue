<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { listUsers } from '@/api/modules/admin'
import {
  downloadAuditLogs,
  downloadToolCallCsv,
  listAuditLogs,
  listToolCallLogs,
} from '@/api/modules/tools'
import type { AdminUser } from '@/types/admin'
import type { AuditLog, ToolCallLog } from '@/types/tool'
import { formatDateTime } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

type TabKey = 'calls' | 'audits'

const { run, isLoading } = useActionLoading('tool-audit')

const tab = ref<TabKey>('calls')
const loading = ref(false)
const errorMessage = ref('')

const calls = ref<ToolCallLog[]>([])
const callTotal = ref(0)
const callPage = ref(1)
const callPageSize = ref(20)
const callTool = ref('')
const callStatus = ref('')
const callUser = ref('')
const callFrom = ref('')
const callTo = ref('')
const userOptions = ref<AdminUser[]>([])

const audits = ref<AuditLog[]>([])
const auditTotal = ref(0)
const auditPage = ref(1)
const auditPageSize = ref(20)
const auditAction = ref('')
const auditResult = ref('')
const exporting = ref(false)

/** datetime-local 值转毫秒时间戳，空值或非法值返回 undefined */
function toEpoch(value: string): number | undefined {
  if (!value) {
    return undefined
  }
  const millis = new Date(value).getTime()
  return Number.isNaN(millis) ? undefined : millis
}

function statusType(status: string): 'success' | 'danger' | 'warning' | 'info' {
  if (status === 'success') return 'success'
  if (status === 'failed') return 'danger'
  if (status === 'timeout') return 'warning'
  return 'info'
}

async function loadCalls(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listToolCallLogs({
      userId: callUser.value || undefined,
      toolName: callTool.value.trim() || undefined,
      status: callStatus.value || undefined,
      from: toEpoch(callFrom.value),
      to: toEpoch(callTo.value),
      page: callPage.value,
      size: callPageSize.value,
    })
    calls.value = result.items
    callTotal.value = result.total
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '调用日志加载失败')
  } finally {
    loading.value = false
  }
}

async function loadAudits(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listAuditLogs({
      action: auditAction.value.trim() || undefined,
      result: auditResult.value || undefined,
      page: auditPage.value,
      size: auditPageSize.value,
    })
    audits.value = result.items
    auditTotal.value = result.total
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '审计日志加载失败')
  } finally {
    loading.value = false
  }
}

function switchTab(next: TabKey): void {
  tab.value = next
  if (next === 'calls') {
    void loadCalls()
  } else {
    void loadAudits()
  }
}

function searchCalls(): Promise<void> {
  callPage.value = 1
  return loadCalls()
}

function searchAudits(): Promise<void> {
  auditPage.value = 1
  return loadAudits()
}

function handleCallPageChange(payload: { page: number; size: number }): void {
  callPage.value = payload.page
  callPageSize.value = payload.size
  void run('call-page', loadCalls)
}

function handleAuditPageChange(payload: { page: number; size: number }): void {
  auditPage.value = payload.page
  auditPageSize.value = payload.size
  void run('audit-page', loadAudits)
}

async function loadUsers(): Promise<void> {
  try {
    const result = await listUsers({ page: 1, size: 100 })
    userOptions.value = result.items
  } catch {
    userOptions.value = []
  }
}

/** T-08：按当前筛选条件导出调用日志 CSV */
async function exportCalls(): Promise<void> {
  exporting.value = true
  try {
    await downloadToolCallCsv({
      userId: callUser.value || undefined,
      toolName: callTool.value.trim() || undefined,
      status: callStatus.value || undefined,
      from: toEpoch(callFrom.value),
      to: toEpoch(callTo.value),
    })
    ElMessage.success('导出已开始')
  } catch (error) {
    showApiError(error, '导出失败')
  } finally {
    exporting.value = false
  }
}

async function exportAudits(format: 'json' | 'csv'): Promise<void> {
  exporting.value = true
  try {
    await downloadAuditLogs({
      action: auditAction.value.trim() || undefined,
      result: auditResult.value || undefined,
      format,
    })
    ElMessage.success('导出已开始')
  } catch (error) {
    showApiError(error, '导出失败')
  } finally {
    exporting.value = false
  }
}

function pretty(detail?: Record<string, unknown> | null): string {
  if (!detail) {
    return '—'
  }
  return JSON.stringify(detail)
}

onMounted(() => {
  void loadCalls()
  void loadUsers()
})
</script>

<template>
  <div class="page audit">
    <header class="audit__header">
      <div>
        <h1 class="audit__title">调用审计</h1>
        <p class="text-secondary">查看工具调用明细与后台操作记录，管理员可见全量</p>
      </div>
    </header>

    <nav class="audit__tabs">
      <button
        type="button"
        class="audit__tab"
        :class="{ 'audit__tab--active': tab === 'calls' }"
        @click="switchTab('calls')"
      >
        工具调用日志
      </button>
      <button
        type="button"
        class="audit__tab"
        :class="{ 'audit__tab--active': tab === 'audits' }"
        @click="switchTab('audits')"
      >
        操作审计
      </button>
    </nav>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <template v-if="tab === 'calls'">
      <section class="audit__filters">
        <el-input
          v-model="callTool"
          class="audit__search"
          placeholder="按工具名筛选，如 weather.get_weather"
          clearable
          :disabled="isLoading('search')"
          @keyup.enter="run('search', searchCalls)"
          @clear="run('search', searchCalls)"
        />
        <el-select
          v-model="callStatus"
          class="audit__select"
          :disabled="isLoading('search')"
          @change="run('search', searchCalls)"
        >
          <el-option label="全部状态" value="" />
          <el-option label="成功" value="success" />
          <el-option label="失败" value="failed" />
          <el-option label="超时" value="timeout" />
          <el-option label="已取消" value="cancelled" />
        </el-select>
        <el-select
          v-model="callUser"
          class="audit__select"
          :disabled="isLoading('search')"
          @change="run('search', searchCalls)"
        >
          <el-option label="全部用户" value="" />
          <el-option
            v-for="user in userOptions"
            :key="user.id"
            :label="user.nickname || user.username"
            :value="user.id"
          />
        </el-select>
        <el-date-picker
          v-model="callFrom"
          type="datetime"
          value-format="YYYY-MM-DDTHH:mm"
          class="audit__date"
          aria-label="开始时间"
          :disabled="isLoading('search')"
        />
        <span class="audit__range">至</span>
        <el-date-picker
          v-model="callTo"
          type="datetime"
          value-format="YYYY-MM-DDTHH:mm"
          class="audit__date"
          aria-label="结束时间"
          :disabled="isLoading('search')"
        />
        <el-button :loading="isLoading('search')" @click="run('search', searchCalls)">查询</el-button>
        <el-button :loading="exporting" @click="exportCalls">导出 CSV</el-button>
      </section>

      <div v-if="loading" class="audit__hint">加载中…</div>
      <div v-else-if="!calls.length" class="audit__hint">暂无调用记录</div>
      <div v-else class="audit__table-wrap">
        <table class="audit__table">
          <thead>
            <tr>
              <th>时间</th>
              <th>工具</th>
              <th>调用人</th>
              <th>状态</th>
              <th>耗时</th>
              <th>入参摘要</th>
              <th>链路</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in calls" :key="row.id">
              <td>{{ formatDateTime(row.createdAt) }}</td>
              <td class="audit__mono">{{ row.toolName }}</td>
              <td>{{ row.userName || row.userId }}</td>
              <td>
                <el-tag size="small" :type="statusType(row.status)">{{ row.status }}</el-tag>
              </td>
              <td>{{ row.durationMs }}ms</td>
              <td class="audit__digest">{{ row.argsDigest || '—' }}</td>
              <td class="audit__mono">{{ row.traceId }}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <TablePager
        v-if="callTotal > 0"
        :total="callTotal"
        :page="callPage"
        :size="callPageSize"
        :page-sizes="[10, 20, 50, 100]"
        :disabled="isLoading('call-page')"
        @change="handleCallPageChange"
      />
    </template>

    <template v-else>
      <section class="audit__filters">
        <el-input
          v-model="auditAction"
          class="audit__search"
          placeholder="按动作筛选，如 tool.call"
          clearable
          :disabled="isLoading('search')"
          @keyup.enter="run('search', searchAudits)"
          @clear="run('search', searchAudits)"
        />
        <el-select
          v-model="auditResult"
          class="audit__select"
          :disabled="isLoading('search')"
          @change="run('search', searchAudits)"
        >
          <el-option label="全部结果" value="" />
          <el-option label="成功" value="success" />
          <el-option label="失败" value="failed" />
        </el-select>
        <el-button :loading="isLoading('search')" @click="run('search', searchAudits)">查询</el-button>
        <el-button :loading="exporting" @click="exportAudits('json')">导出 JSON</el-button>
        <el-button :loading="exporting" @click="exportAudits('csv')">导出 CSV</el-button>
      </section>

      <div v-if="loading" class="audit__hint">加载中…</div>
      <div v-else-if="!audits.length" class="audit__hint">暂无审计记录</div>
      <div v-else class="audit__table-wrap">
        <table class="audit__table">
          <thead>
            <tr>
              <th>时间</th>
              <th>动作</th>
              <th>操作人</th>
              <th>资源</th>
              <th>结果</th>
              <th>IP</th>
              <th>详情</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in audits" :key="row.id">
              <td>{{ formatDateTime(row.createdAt) }}</td>
              <td class="audit__mono">{{ row.action }}</td>
              <td>{{ row.userName || row.userId || '系统' }}</td>
              <td class="audit__mono">{{ row.resourceType }} / {{ row.resourceId }}</td>
              <td>
                <el-tag size="small" :type="row.result === 'success' ? 'success' : 'danger'">
                  {{ row.result }}
                </el-tag>
              </td>
              <td class="audit__mono">{{ row.ip || '—' }}</td>
              <td class="audit__digest">{{ pretty(row.detail) }}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <TablePager
        v-if="auditTotal > 0"
        :total="auditTotal"
        :page="auditPage"
        :size="auditPageSize"
        :page-sizes="[10, 20, 50, 100]"
        :disabled="isLoading('audit-page')"
        @change="handleAuditPageChange"
      />
    </template>
  </div>
</template>

<style scoped>
.audit {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.audit__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.audit__tabs {
  display: flex;
  gap: var(--ah-space-2);
  border-bottom: 1px solid var(--ah-color-border);
}

.audit__tab {
  padding: var(--ah-space-2) var(--ah-space-3);
  border: none;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
}

.audit__tab--active {
  color: var(--ah-color-brand);
  border-bottom-color: var(--ah-color-brand);
  font-weight: 600;
}

.audit__filters {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.audit__search {
  max-width: 320px;
}

.audit__select {
  width: 160px;
}

.audit__date {
  --el-date-editor-width: 200px;
  width: 200px;
}

.audit__range {
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
}

.audit__hint {
  padding: var(--ah-space-8);
  text-align: center;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.audit__table-wrap {
  overflow-x: auto;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.audit__table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.audit__table th,
.audit__table td {
  padding: var(--ah-space-2) var(--ah-space-3);
  text-align: left;
  border-bottom: 1px solid var(--ah-color-border);
  vertical-align: top;
}

.audit__table th {
  color: var(--ah-color-text-secondary);
  font-weight: 600;
  white-space: nowrap;
}

.audit__table tbody tr:last-child td {
  border-bottom: none;
}

.audit__mono {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  word-break: break-all;
}

.audit__digest {
  max-width: 320px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
  word-break: break-all;
}
</style>
