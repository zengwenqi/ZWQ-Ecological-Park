<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { listMcpTemplates, reviewMcpTemplate } from '@/api/modules/tools'
import type { McpTemplate } from '@/types/tool'
import { formatRelative } from '@/utils/time'
import { showApiError } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'

/**
 * 管理员模板待审核面板：复用市场列表（管理员口径返回全部）本地过滤 pending。
 */
const { run, isLoading, isRowPending } = useActionLoading('template-review')

const templates = ref<McpTemplate[]>([])
const loading = ref(false)

const pendingTemplates = computed(() =>
  templates.value.filter((template) => template.reviewStatus === 'pending'),
)

const emit = defineEmits<{
  (e: 'reviewed'): void
}>()

async function load(): Promise<void> {
  loading.value = true
  try {
    const result = await listMcpTemplates({})
    templates.value = result.items
  } catch (error) {
    showApiError(error, '模板列表加载失败')
  } finally {
    loading.value = false
  }
}

async function approve(template: McpTemplate): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认通过模板「${template.name}」（slug: ${template.slug}）？通过后将在服务市场对所有人可见。`,
      '审核通过',
      { type: 'info', confirmButtonText: '通过', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await reviewMcpTemplate(template.id, { action: 'approve' })
    ElMessage.success('已审核通过并上架')
    emit('reviewed')
    await load()
  } catch (error) {
    showApiError(error, '审核失败')
  }
}

async function reject(template: McpTemplate): Promise<void> {
  let comment: string
  try {
    const result = await ElMessageBox.prompt('请填写驳回意见（将通知提交者）', '驳回模板', {
      type: 'warning',
      confirmButtonText: '驳回',
      cancelButtonText: '取消',
      inputValidator: (value: string) => (value.trim() ? true : '驳回意见不能为空'),
    })
    comment = result.value.trim()
  } catch {
    return
  }
  try {
    await reviewMcpTemplate(template.id, { action: 'reject', comment })
    ElMessage.success('已驳回并通知提交者')
    emit('reviewed')
    await load()
  } catch (error) {
    showApiError(error, '审核失败')
  }
}

defineExpose({ refresh: load })

onMounted(load)
</script>

<template>
  <div class="template-review">
    <header class="template-review__head">
      <h2 class="template-review__title">待审核模板</h2>
      <span v-if="pendingTemplates.length" class="template-review__count">
        {{ pendingTemplates.length }} 个待处理
      </span>
      <el-button size="small" :loading="isLoading('refresh') || loading" @click="run('refresh', load)">刷新</el-button>
    </header>
    <div v-if="loading && !templates.length" class="template-review__hint">加载中…</div>
    <div v-else-if="!pendingTemplates.length" class="template-review__hint">暂无待审核模板</div>
    <ul v-else class="template-review__list">
      <li v-for="template in pendingTemplates" :key="template.id" class="template-review__item">
        <div class="template-review__main">
          <div class="template-review__meta">
            <strong>{{ template.name }}</strong>
            <code class="template-review__slug">{{ template.slug }}</code>
            <span class="template-review__muted">{{ template.category }}</span>
            <span class="template-review__muted">v{{ template.version }}</span>
            <span class="template-review__muted">{{ formatRelative(template.createdAt) }}</span>
          </div>
          <p class="template-review__summary">{{ template.summary || '暂无简介' }}</p>
        </div>
        <div class="template-review__actions">
          <el-button
            size="small"
            type="primary"
            :loading="isLoading('approve', template.id)"
            :disabled="isRowPending(template.id)"
            @click="run('approve', () => approve(template), template.id)"
          >通过</el-button>
          <el-button
            size="small"
            type="danger"
            plain
            :loading="isLoading('reject', template.id)"
            :disabled="isRowPending(template.id)"
            @click="run('reject', () => reject(template), template.id)"
          >驳回</el-button>
        </div>
      </li>
    </ul>
  </div>
</template>

<style scoped>
.template-review {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  border: 1px solid var(--ah-color-border);
  border-radius: 10px;
  background: var(--ah-color-card);
}

.template-review__head {
  display: flex;
  align-items: center;
  gap: 12px;
}

.template-review__title {
  margin: 0;
  font-size: 15px;
}

.template-review__count {
  color: var(--el-color-warning);
  font-size: 13px;
}

.template-review__head .el-button {
  margin-left: auto;
}

.template-review__hint {
  color: var(--ah-color-text-secondary);
  font-size: 13px;
  padding: 8px 0;
}

.template-review__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.template-review__item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid var(--ah-color-border);
  border-radius: 8px;
}

.template-review__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.template-review__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
}

.template-review__muted {
  color: var(--ah-color-text-secondary);
  font-size: 12px;
}

.template-review__slug {
  background: var(--ah-color-card-muted);
  border-radius: 4px;
  padding: 1px 6px;
  font-size: 12px;
}

.template-review__summary {
  margin: 0;
  color: var(--ah-color-text);
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.template-review__actions {
  display: flex;
  gap: 8px;
  flex-shrink: 0;
}
</style>
