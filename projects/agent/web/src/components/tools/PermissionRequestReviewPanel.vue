<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import TablePager from '@/components/common/TablePager.vue'
import { decideToolPermissionRequest, listToolPermissionRequests } from '@/api/modules/tools'
import type { ToolPermissionRequest } from '@/types/tool'
import { formatRelative } from '@/utils/time'
import { showApiError } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'

/**
 * 管理员待处理权限申请面板：加载 pending 申请，支持通过/驳回，
 * 分页复用统一分页器（每页条数可选、支持跳页）。
 */
const { run, isLoading, isRowPending } = useActionLoading('permission-review')

const requests = ref<ToolPermissionRequest[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const loading = ref(false)
/** 默认收起，避免申请较多时把下方授权矩阵挤出首屏 */
const collapsed = ref(true)

const totalPages = () => Math.max(1, Math.ceil(total.value / pageSize.value))

async function load(): Promise<void> {
  loading.value = true
  try {
    const result = await listToolPermissionRequests({
      status: 'pending',
      page: page.value,
      size: pageSize.value,
    })
    requests.value = result.items
    total.value = result.total
    if (page.value > totalPages()) {
      page.value = totalPages()
    }
  } catch (error) {
    showApiError(error, '申请列表加载失败')
  } finally {
    loading.value = false
  }
}

function handlePageChange(payload: { page: number; size: number }): void {
  page.value = payload.page
  pageSize.value = payload.size
  void run('page', load)
}

async function approve(request: ToolPermissionRequest): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认批准「${request.nickname || request.username}」使用工具「${request.toolName}」？批准后立即生效。`,
      '批准权限申请',
      { type: 'info', confirmButtonText: '批准', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await decideToolPermissionRequest(request.id, { action: 'approve' })
    ElMessage.success('已批准并开通权限')
    emit('decided', request)
    await load()
  } catch (error) {
    showApiError(error, '审批失败')
  }
}

async function reject(request: ToolPermissionRequest): Promise<void> {
  let comment: string
  try {
    const result = await ElMessageBox.prompt('请填写驳回理由（将通知申请人）', '驳回权限申请', {
      type: 'warning',
      confirmButtonText: '驳回',
      cancelButtonText: '取消',
      inputValidator: (value: string) => (value.trim() ? true : '驳回理由不能为空'),
    })
    comment = result.value.trim()
  } catch {
    return
  }
  try {
    await decideToolPermissionRequest(request.id, { action: 'reject', comment })
    ElMessage.success('已驳回并通知申请人')
    emit('decided', request)
    await load()
  } catch (error) {
    showApiError(error, '审批失败')
  }
}

const emit = defineEmits<{
  (e: 'decided', request: ToolPermissionRequest): void
}>()

defineExpose({ refresh: load })

onMounted(load)
</script>

<template>
  <div class="request-panel">
    <header class="request-panel__head">
      <button type="button" class="request-panel__toggle" @click="collapsed = !collapsed">
        {{ collapsed ? '▸' : '▾' }} 待处理权限申请
      </button>
      <span v-if="total" class="request-panel__count">{{ total }} 条待处理</span>
      <span v-else class="request-panel__muted">暂无待处理</span>
      <div class="request-panel__head-actions">
        <el-button size="small" @click="collapsed = !collapsed">
          {{ collapsed ? '展开' : '收起' }}
        </el-button>
        <el-button size="small" :loading="isLoading('refresh') || loading" @click="run('refresh', load)">刷新</el-button>
      </div>
    </header>
    <div v-show="!collapsed" class="request-panel__body">
      <div v-if="loading && !requests.length" class="request-panel__hint">加载中…</div>
      <div v-else-if="!requests.length" class="request-panel__hint">暂无待处理申请</div>
      <ul v-else class="request-panel__list">
        <li v-for="request in requests" :key="request.id" class="request-panel__item">
          <div class="request-panel__main">
            <div class="request-panel__meta">
              <strong>{{ request.nickname || request.username || request.userId }}</strong>
              <span class="request-panel__muted">（{{ request.username }}）</span>
              <el-tooltip :content="request.toolName" placement="top">
                <code class="request-panel__tool">{{ request.toolName }}</code>
              </el-tooltip>
              <span class="request-panel__muted">{{ request.serverName || request.serverId }}</span>
              <span class="request-panel__muted">{{ formatRelative(request.createdAt) }}</span>
            </div>
            <p class="request-panel__reason">{{ request.reason }}</p>
          </div>
          <div class="request-panel__actions">
            <el-button
              size="small"
              type="primary"
              :loading="isLoading('approve', request.id)"
              :disabled="isRowPending(request.id)"
              @click="run('approve', () => approve(request), request.id)"
            >通过</el-button>
            <el-button
              size="small"
              type="danger"
              plain
              :loading="isLoading('reject', request.id)"
              :disabled="isRowPending(request.id)"
              @click="run('reject', () => reject(request), request.id)"
            >驳回</el-button>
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
    </div>
  </div>
</template>

<style scoped>
.request-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border: 1px solid var(--ah-color-border);
  border-radius: 10px;
  background: var(--ah-color-card);
}

.request-panel__head {
  display: flex;
  align-items: center;
  gap: 12px;
}

.request-panel__toggle {
  border: none;
  background: none;
  padding: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--ah-color-text);
  cursor: pointer;
}

.request-panel__toggle:hover {
  color: var(--el-color-primary);
}

.request-panel__count {
  color: var(--el-color-warning);
  font-size: 13px;
}

.request-panel__head-actions {
  display: flex;
  gap: 8px;
  margin-left: auto;
}

/* 展开后列表在面板内部滚动，避免把下方授权矩阵挤出首屏 */
.request-panel__body {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.request-panel__hint {
  color: var(--ah-color-text-secondary);
  font-size: 13px;
  padding: 8px 0;
}

.request-panel__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
  max-height: 320px;
  overflow-y: auto;
}

.request-panel__item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid var(--ah-color-border);
  border-radius: 8px;
}

.request-panel__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.request-panel__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
}

.request-panel__muted {
  color: var(--ah-color-text-secondary);
  font-size: 12px;
}

.request-panel__tool {
  background: var(--ah-color-card-muted);
  border-radius: 4px;
  padding: 1px 6px;
  font-size: 12px;
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.request-panel__reason {
  margin: 0;
  color: var(--ah-color-text);
  font-size: 13px;
  word-break: break-all;
}

.request-panel__actions {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}
</style>
