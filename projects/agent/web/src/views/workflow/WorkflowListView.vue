<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import {
  ArrowDown,
  Clock,
  Connection,
  CopyDocument,
  Delete,
  EditPen,
  Plus,
  Refresh,
  Search,
  Tickets,
} from '@element-plus/icons-vue'
import {
  copyWorkflow,
  createWorkflow,
  deleteWorkflow,
  listNodeRuns,
  listWorkflowRuns,
  listWorkflows,
  publishWorkflow,
  rerunWorkflowStream,
  unpublishWorkflow,
} from '@/api/modules/workflow'
import type {
  Workflow,
  WorkflowNodeRun,
  WorkflowNodeRunStatus,
  WorkflowRun,
  WorkflowRunStatus,
} from '@/types/workflow'
import { formatMs, formatNumber } from '@/utils/format'
import { formatDateTime } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

const pageSize = ref(12)
const runPageSize = ref(10)
const SEARCH_DEBOUNCE = 400

const route = useRoute()
const router = useRouter()
const { run, isLoading, isRowPending } = useActionLoading('workflow-list')

const workflows = ref<Workflow[]>([])
const total = ref(0)
const page = ref(1)
const loading = ref(false)
const errorMessage = ref('')
const searchText = ref('')

const runStatusLabels: Record<WorkflowRunStatus, string> = {
  pending: '排队中',
  running: '运行中',
  success: '成功',
  failed: '失败',
  cancelled: '已取消',
}

const nodeStatusLabels: Record<WorkflowNodeRunStatus, string> = {
  running: '运行中',
  success: '成功',
  failed: '失败',
  skipped: '跳过',
  cancelled: '已取消',
}

function runStatusType(status: WorkflowRunStatus): 'success' | 'danger' | 'warning' | 'info' {
  if (status === 'success') return 'success'
  if (status === 'failed') return 'danger'
  if (status === 'running' || status === 'pending') return 'warning'
  return 'info'
}

function nodeStatusType(status: WorkflowNodeRunStatus): 'success' | 'danger' | 'warning' | 'info' {
  if (status === 'success') return 'success'
  if (status === 'failed') return 'danger'
  if (status === 'running') return 'warning'
  return 'info'
}

/* ---------- 加载与搜索 ---------- */

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const keyword = searchText.value.trim()
    const result = await listWorkflows({
      page: page.value,
      size: pageSize.value,
      name: keyword || undefined,
    })
    workflows.value = result.items
    total.value = result.total
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '工作流加载失败')
  } finally {
    loading.value = false
  }
}

let searchTimer: ReturnType<typeof setTimeout> | null = null

function onSearchInput(): void {
  if (searchTimer) {
    clearTimeout(searchTimer)
  }
  searchTimer = setTimeout(() => {
    searchTimer = null
    page.value = 1
    void load()
  }, SEARCH_DEBOUNCE)
}

function onSearchClear(): void {
  if (searchTimer) {
    clearTimeout(searchTimer)
    searchTimer = null
  }
  page.value = 1
  void load()
}

function handlePageChange(payload: { page: number; size: number }): void {
  page.value = payload.page
  pageSize.value = payload.size
  void run('page', load)
}

/* ---------- 新建 ---------- */

const showCreate = ref(false)
const creating = ref(false)
const createForm = reactive({ name: '', description: '' })

function openCreate(): void {
  createForm.name = ''
  createForm.description = ''
  showCreate.value = true
}

async function submitCreate(): Promise<void> {
  if (!createForm.name.trim()) {
    ElMessage.warning('请输入工作流名称')
    return
  }
  creating.value = true
  try {
    const created = await createWorkflow({
      name: createForm.name.trim(),
      description: createForm.description.trim(),
      dag: null,
    })
    showCreate.value = false
    ElMessage.success('工作流已创建')
    await router.push(`/workflow/${created.id}/edit`)
  } catch (error) {
    showApiError(error, '创建失败')
  } finally {
    creating.value = false
  }
}

/* ---------- 复制 / 删除 ---------- */

async function removeWorkflow(item: Workflow): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除工作流「${item.name}」？删除后不可恢复。`, '删除工作流', {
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
    await deleteWorkflow(item.id)
    ElMessage.success('工作流已删除')
    if (workflows.value.length === 1 && page.value > 1) {
      page.value -= 1
    }
    await load()
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

async function duplicateWorkflow(item: Workflow): Promise<void> {
  try {
    await copyWorkflow(item.id)
    ElMessage.success('已复制为「副本」')
    await load()
  } catch (error) {
    showApiError(error, '复制失败')
  }
}

/** 发布前二次确认，失败时后端返回具体校验问题 */
async function togglePublish(item: Workflow): Promise<void> {
  const publishing = item.status === 'draft'
  try {
    await ElMessageBox.confirm(
      publishing
        ? `确认发布工作流「${item.name}」？发布前会自动校验流程图，校验不通过将无法发布。`
        : `确认下线工作流「${item.name}」？下线后回到草稿态，运行记录与版本号保留。`,
      publishing ? '发布工作流' : '下线工作流',
      {
        type: 'warning',
        confirmButtonText: publishing ? '发布' : '下线',
        cancelButtonText: '取消',
        closeOnClickModal: false,
        closeOnPressEscape: false,
      },
    )
  } catch {
    return
  }
  try {
    if (publishing) {
      await publishWorkflow(item.id)
      ElMessage.success('工作流已发布')
    } else {
      await unpublishWorkflow(item.id)
      ElMessage.success('工作流已下线')
    }
    await load()
  } catch (error) {
    showApiError(error, publishing ? '发布失败，请进入编辑器检查校验问题' : '下线失败')
  }
}

function handleCardCommand(item: Workflow, command: string): void {
  if (command === 'copy') {
    void run('copy', () => duplicateWorkflow(item), item.id)
  } else if (command === 'publish') {
    void run('publish', () => togglePublish(item), item.id)
  } else if (command === 'delete') {
    void run('remove', () => removeWorkflow(item), item.id)
  }
}

/* ---------- 运行记录 ---------- */

interface RerunStep {
  name: string
  status: string
}

const runWorkflow = ref<Workflow | null>(null)
const runs = ref<WorkflowRun[]>([])
const runTotal = ref(0)
const runPage = ref(1)
const runsLoading = ref(false)
const runError = ref('')
const expandedRunId = ref('')
const nodeRuns = ref<WorkflowNodeRun[]>([])
const nodesLoading = ref(false)
const detailNodeKey = ref('')
const rerunningRunId = ref('')
const rerunSteps = ref<RerunStep[]>([])
const rerunFinished = ref('')

const runModalTitle = computed(() =>
  runWorkflow.value ? `${runWorkflow.value.name} · 运行记录` : '运行记录',
)

function openRuns(item: Workflow): void {
  runWorkflow.value = item
  runPage.value = 1
  runs.value = []
  runTotal.value = 0
  expandedRunId.value = ''
  nodeRuns.value = []
  detailNodeKey.value = ''
  rerunSteps.value = []
  rerunFinished.value = ''
  void loadRuns()
}

function closeRuns(): void {
  runWorkflow.value = null
  expandedRunId.value = ''
  nodeRuns.value = []
  detailNodeKey.value = ''
  rerunSteps.value = []
  rerunFinished.value = ''
}

async function loadRuns(): Promise<void> {
  if (!runWorkflow.value) {
    return
  }
  runsLoading.value = true
  runError.value = ''
  try {
    const result = await listWorkflowRuns(runWorkflow.value.id, {
      page: runPage.value,
      size: runPageSize.value,
    })
    runs.value = result.items
    runTotal.value = result.total
  } catch (error) {
    runError.value = apiErrorMessage(error, '运行记录加载失败')
  } finally {
    runsLoading.value = false
  }
}

function handleRunPageChange(payload: { page: number; size: number }): void {
  runPage.value = payload.page
  runPageSize.value = payload.size
  void run('run-page', loadRuns)
}

async function toggleNodes(run: WorkflowRun): Promise<void> {
  detailNodeKey.value = ''
  if (expandedRunId.value === run.id) {
    expandedRunId.value = ''
    nodeRuns.value = []
    return
  }
  expandedRunId.value = run.id
  nodesLoading.value = true
  nodeRuns.value = []
  try {
    nodeRuns.value = await listNodeRuns(run.id)
  } catch (error) {
    showApiError(error, '节点记录加载失败')
  } finally {
    nodesLoading.value = false
  }
}

function nodeDetailKey(node: WorkflowNodeRun): string {
  return `${node.nodeKey}-${node.attempt}`
}

function toggleNodeDetail(node: WorkflowNodeRun): void {
  const key = nodeDetailKey(node)
  detailNodeKey.value = detailNodeKey.value === key ? '' : key
}

function prettyJson(value: unknown): string {
  if (value === null || value === undefined || value === '') {
    return '（无）'
  }
  if (typeof value === 'string') {
    try {
      return JSON.stringify(JSON.parse(value), null, 2)
    } catch {
      return value
    }
  }
  try {
    return JSON.stringify(value, null, 2)
  } catch {
    return String(value)
  }
}

function rerunStartNode(list: WorkflowNodeRun[]): string {
  const maxAttempt = list.reduce((max, row) => Math.max(max, row.attempt), 0)
  const failed = list.find((row) => row.attempt === maxAttempt && row.status === 'failed')
  if (failed) {
    return failed.nodeKey
  }
  const latest = list.filter((row) => row.attempt === maxAttempt)
  return latest[0]?.nodeKey ?? ''
}

async function rerun(run: WorkflowRun): Promise<void> {
  if (rerunningRunId.value) {
    return
  }
  let startNode = ''
  try {
    startNode = rerunStartNode(await listNodeRuns(run.id))
  } catch (error) {
    showApiError(error, '无法确定重跑起点')
    return
  }
  if (!startNode) {
    ElMessage.warning('该运行没有可复用的节点记录')
    return
  }
  rerunningRunId.value = run.id
  rerunSteps.value = []
  rerunFinished.value = ''
  try {
    await rerunWorkflowStream(run.id, startNode, (message) => {
      if (message.event === 'workflow_node') {
        const payload = JSON.parse(message.data) as { name?: string; status?: string }
        rerunSteps.value.push({
          name: payload.name ?? '',
          status: payload.status ?? '',
        })
      } else if (message.event === 'done') {
        rerunFinished.value = '重跑完成'
      } else if (message.event === 'error') {
        const payload = JSON.parse(message.data) as { message?: string }
        rerunFinished.value = payload.message ?? '重跑失败'
      }
    })
    ElMessage.success('重跑已结束')
    await loadRuns()
    if (expandedRunId.value === run.id) {
      nodeRuns.value = await listNodeRuns(run.id)
    }
  } catch (error) {
    showApiError(error, '重跑失败')
  } finally {
    rerunningRunId.value = ''
  }
}

function stepStatusType(status: string): 'success' | 'danger' | 'warning' | 'info' {
  if (status === 'success') return 'success'
  if (status === 'failed') return 'danger'
  if (status === 'running') return 'warning'
  return 'info'
}

onMounted(() => {
  void load().then(() => {
    const wfId = route.query.wf
    if (typeof wfId === 'string' && wfId) {
      const name = typeof route.query.name === 'string' ? route.query.name : ''
      openRuns({ id: wfId, name } as Workflow)
      void router.replace({ path: '/workflow' })
    }
  })
})

onBeforeUnmount(() => {
  if (searchTimer) {
    clearTimeout(searchTimer)
  }
})
</script>

<template>
  <div class="page wf">
    <header class="wf__header">
      <div>
        <h1 class="wf__title">工作流</h1>
        <p class="text-secondary">可视化编排大模型、工具、知识检索与条件分支，支持试运行与失败节点重跑</p>
      </div>
      <div class="wf__header-actions">
        <el-input
          v-model="searchText"
          class="wf__search"
          placeholder="搜索工作流名称"
          clearable
          :prefix-icon="Search"
          :disabled="loading"
          @input="onSearchInput"
          @clear="onSearchClear"
          @keyup.enter="onSearchClear"
        />
        <el-button :icon="Refresh" :loading="isLoading('refresh')" @click="run('refresh', load)">
          刷新
        </el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建工作流</el-button>
      </div>
    </header>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <div v-if="!errorMessage && loading && !workflows.length" class="wf__hint">加载中…</div>

    <div v-else-if="!workflows.length" class="wf__empty">
      <el-icon class="wf__empty-icon"><Connection /></el-icon>
      <h3 class="wf__empty-title">
        {{ searchText.trim() ? '没有找到匹配的工作流' : '还没有工作流' }}
      </h3>
      <p class="text-secondary">
        {{
          searchText.trim()
            ? '换个关键词试试，或清空搜索查看全部工作流'
            : '从空白画布开始，拖入大模型、工具与检索节点，编排你的第一个自动化流程'
        }}
      </p>
      <el-button
        v-if="!searchText.trim()"
        type="primary"
        size="large"
        :icon="Plus"
        @click="openCreate"
      >
        新建工作流
      </el-button>
    </div>

    <div v-else class="wf__grid" v-loading="loading">
      <article
        v-for="item in workflows"
        :key="item.id"
        class="wf-card"
        @dblclick="router.push(`/workflow/${item.id}/edit`)"
      >
        <div class="wf-card__top">
          <div class="wf-card__badge">
            <el-icon><Connection /></el-icon>
          </div>
          <div class="wf-card__heading">
            <h3 class="wf-card__name" :title="item.name">{{ item.name }}</h3>
            <div class="wf-card__meta">
              <span>v{{ item.version }}</span>
              <span class="wf-card__dot">·</span>
              <span>{{ formatNumber(item.nodeCount) }} 个节点</span>
            </div>
          </div>
          <el-tag
            size="small"
            :type="item.status === 'draft' ? 'info' : 'success'"
            effect="light"
          >
            {{ item.status === 'draft' ? '草稿' : '已发布' }}
          </el-tag>
        </div>

        <p class="wf-card__desc" :title="item.description">{{ item.description || '暂无描述' }}</p>

        <div class="wf-card__time">
          <el-icon><Clock /></el-icon>
          <span v-if="item.status === 'published' && item.publishedAt">
            发布于 {{ formatDateTime(item.publishedAt) }}
          </span>
          <span v-else>更新于 {{ formatDateTime(item.updatedAt) }}</span>
        </div>

        <footer class="wf-card__foot">
          <el-button
            text
            type="primary"
            :icon="EditPen"
            :disabled="isRowPending(item.id)"
            @click="router.push(`/workflow/${item.id}/edit`)"
          >
            编辑
          </el-button>
          <el-button
            text
            :icon="Tickets"
            :disabled="isRowPending(item.id)"
            @click="openRuns(item)"
          >
            运行记录
          </el-button>
          <el-dropdown
            class="wf-card__more"
            trigger="click"
            @command="(command: string) => handleCardCommand(item, command)"
          >
            <el-button text :disabled="isRowPending(item.id)">
              更多
              <el-icon class="wf-card__more-icon"><ArrowDown /></el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="publish">
                  {{ item.status === 'draft' ? '发布工作流' : '下线工作流' }}
                </el-dropdown-item>
                <el-dropdown-item command="copy" :icon="CopyDocument">
                  复制工作流
                </el-dropdown-item>
                <el-dropdown-item command="delete" :icon="Delete" divided>删除</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </footer>
      </article>
    </div>

    <TablePager
      v-if="total > 0"
      :total="total"
      :page="page"
      :size="pageSize"
      :page-sizes="[12, 24, 48, 96]"
      :disabled="isLoading('page')"
      @change="handlePageChange"
    />

    <!-- 新建弹窗 -->
    <el-dialog
      v-model="showCreate"
      title="新建工作流"
      width="520px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <div class="wf-form">
        <label class="field">
          <span class="field__label">名称</span>
          <el-input
            v-model="createForm.name"
            maxlength="100"
            show-word-limit
            placeholder="例如：客服工单摘要"
            :disabled="creating"
            @keyup.enter="submitCreate"
          />
        </label>
        <label class="field">
          <span class="field__label">描述</span>
          <el-input
            v-model="createForm.description"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="可选，说明工作流用途，便于后续维护"
            :disabled="creating"
          />
        </label>
        <p class="wf-form__tip text-secondary">
          创建后进入可视化编辑器，从左侧拖入节点即可开始编排
        </p>
      </div>
      <template #footer>
        <el-button :disabled="creating" @click="showCreate = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建并编辑</el-button>
      </template>
    </el-dialog>

    <!-- 运行记录弹窗 -->
    <el-dialog
      :model-value="!!runWorkflow"
      :title="runModalTitle"
      width="min(1080px, calc(100vw - 32px))"
      class="wf-runs-dialog"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
      @update:model-value="closeRuns"
    >
      <div v-if="runWorkflow" class="wf-runs">
        <div class="wf-runs__toolbar">
          <span class="text-secondary">共 {{ runTotal }} 次运行 · 仅所有者可查看与重跑</span>
          <el-button
            size="small"
            :icon="Refresh"
            :loading="isLoading('runs') || runsLoading"
            @click="run('runs', () => loadRuns())"
          >
            刷新
          </el-button>
        </div>

        <el-alert v-if="runError" :title="runError" type="error" show-icon :closable="false" />

        <div v-if="runsLoading" class="wf__hint">加载中…</div>
        <div v-else-if="!runs.length" class="wf__hint">
          暂无运行记录，进入编辑器点击「运行」发起一次试运行
        </div>
        <div v-else class="wf-runs__wrap">
          <table class="wf-table">
            <thead>
              <tr>
                <th>状态</th>
                <th>版本</th>
                <th>开始时间</th>
                <th>耗时</th>
                <th>错误</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <template v-for="run in runs" :key="run.id">
                <tr>
                  <td>
                    <el-tag size="small" :type="runStatusType(run.status)">
                      {{ runStatusLabels[run.status] }}
                    </el-tag>
                  </td>
                  <td>v{{ run.workflowVersion }}</td>
                  <td>{{ run.startedAt ? formatDateTime(run.startedAt) : '—' }}</td>
                  <td>{{ run.durationMs ? formatMs(run.durationMs) : '—' }}</td>
                  <td class="wf-table__error">{{ run.errorMessage || '—' }}</td>
                  <td>
                    <div class="wf-table__actions">
                      <el-button size="small" text type="primary" @click="toggleNodes(run)">
                        {{ expandedRunId === run.id ? '收起详情' : '节点详情' }}
                      </el-button>
                      <el-button
                        v-if="run.status === 'failed' || run.status === 'cancelled'"
                        size="small"
                        text
                        type="warning"
                        :loading="rerunningRunId === run.id"
                        @click="rerun(run)"
                      >
                        重跑
                      </el-button>
                    </div>
                  </td>
                </tr>
                <tr v-if="expandedRunId === run.id" class="wf-table__expand">
                  <td colspan="6">
                    <div class="wf-detail">
                      <div class="wf-detail__block">
                        <span class="wf-detail__label">运行输出</span>
                        <pre class="wf-detail__json">{{
                          prettyJson(run.outputs) || '（无）'
                        }}</pre>
                      </div>
                      <div class="wf-detail__block">
                        <span class="wf-detail__label">运行输入</span>
                        <pre class="wf-detail__json">{{ prettyJson(run.inputs) || '（无）' }}</pre>
                      </div>
                    </div>
                    <div v-if="nodesLoading" class="wf__hint">节点加载中…</div>
                    <div v-else-if="!nodeRuns.length" class="wf__hint">暂无节点记录</div>
                    <table v-else class="wf-table wf-table--node">
                      <thead>
                        <tr>
                          <th>节点</th>
                          <th>轮次</th>
                          <th>状态</th>
                          <th>耗时</th>
                          <th>Token</th>
                          <th>输入 / 输出</th>
                          <th>错误</th>
                        </tr>
                      </thead>
                      <tbody>
                        <template v-for="node in nodeRuns" :key="nodeDetailKey(node)">
                          <tr>
                            <td class="wf-table__mono">{{ node.nodeKey }}</td>
                            <td>#{{ node.attempt }}</td>
                            <td>
                              <el-tag size="small" :type="nodeStatusType(node.status)">
                                {{ nodeStatusLabels[node.status] }}
                              </el-tag>
                            </td>
                            <td>{{ formatMs(node.durationMs) }}</td>
                            <td>{{ node.tokensIn }} / {{ node.tokensOut }}</td>
                            <td>
                              <button
                                type="button"
                                class="wf-table__link"
                                @click="toggleNodeDetail(node)"
                              >
                                {{ detailNodeKey === nodeDetailKey(node) ? '收起' : '查看' }}
                              </button>
                            </td>
                            <td class="wf-table__error">{{ node.errorMessage || '—' }}</td>
                          </tr>
                          <tr v-if="detailNodeKey === nodeDetailKey(node)" class="wf-table__expand">
                            <td colspan="7">
                              <div class="wf-detail">
                                <div class="wf-detail__block">
                                  <span class="wf-detail__label">入参</span>
                                  <pre class="wf-detail__json">{{ prettyJson(node.inputJson) }}</pre>
                                </div>
                                <div class="wf-detail__block">
                                  <span class="wf-detail__label">出参</span>
                                  <pre class="wf-detail__json">{{ prettyJson(node.outputJson) }}</pre>
                                </div>
                              </div>
                            </td>
                          </tr>
                        </template>
                      </tbody>
                    </table>
                  </td>
                </tr>
              </template>
            </tbody>
          </table>
        </div>

        <div v-if="rerunSteps.length || rerunFinished" class="wf-runs__progress">
          <span class="wf-runs__progress-label">重跑进度</span>
          <el-tag
            v-for="(step, index) in rerunSteps"
            :key="index"
            size="small"
            :type="stepStatusType(step.status)"
          >
            {{ step.name }} · {{ step.status }}
          </el-tag>
          <span v-if="rerunFinished" class="wf-runs__progress-final">{{ rerunFinished }}</span>
        </div>

        <TablePager
          v-if="runTotal > 0"
          :total="runTotal"
          :page="runPage"
          :size="runPageSize"
          :page-sizes="[10, 20, 50, 100]"
          :disabled="isLoading('run-page')"
          @change="handleRunPageChange"
        />
      </div>
      <template #footer>
        <el-button type="primary" @click="closeRuns">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.wf {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.wf__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.wf__title {
  font-size: var(--ah-font-size-2xl);
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.wf__header-actions {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.wf__search {
  width: 240px;
}

.wf__hint {
  padding: var(--ah-space-6);
  text-align: center;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.wf__empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--ah-space-3);
  padding: var(--ah-space-16) var(--ah-space-6);
  text-align: center;
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.wf__empty-icon {
  font-size: 44px;
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  padding: var(--ah-space-4);
  border-radius: var(--ah-radius-lg);
}

.wf__empty-title {
  font-size: var(--ah-font-size-lg);
  font-weight: 600;
}

.wf__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
  gap: var(--ah-space-4);
  min-height: 120px;
}

/* ---------- 卡片 ---------- */

.wf-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  box-shadow: var(--ah-shadow-xs);
  transition:
    border-color var(--ah-duration-fast) var(--ah-ease),
    box-shadow var(--ah-duration-fast) var(--ah-ease),
    transform var(--ah-duration-fast) var(--ah-ease);
}

.wf-card:hover {
  border-color: var(--ah-color-brand);
  box-shadow: var(--ah-shadow-md);
  transform: translateY(-2px);
}

.wf-card__top {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
}

.wf-card__badge {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 38px;
  height: 38px;
  border-radius: var(--ah-radius-md);
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  font-size: 18px;
}

.wf-card__heading {
  flex: 1 1 auto;
  min-width: 0;
}

.wf-card__name {
  font-size: var(--ah-font-size-lg);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.wf-card__meta {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  margin-top: 2px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.wf-card__dot {
  color: var(--ah-color-text-muted);
}

.wf-card__desc {
  flex: 1 1 auto;
  margin: 0;
  min-height: 40px;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  line-height: 20px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.wf-card__time {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.wf-card__foot {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  padding-top: var(--ah-space-2);
  border-top: 1px solid var(--ah-color-border);
}

.wf-card__more {
  margin-left: auto;
}

.wf-card__more-icon {
  margin-left: 2px;
  font-size: 12px;
}

/* ---------- 表单 ---------- */

.wf-form {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.wf-form__tip {
  margin: 0;
  font-size: var(--ah-font-size-xs);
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

/* ---------- 运行记录 ---------- */

.wf-runs {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.wf-runs__toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-3);
  font-size: var(--ah-font-size-sm);
}

.wf-runs__wrap {
  max-height: 52vh;
  overflow: auto;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.wf-table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.wf-table th,
.wf-table td {
  padding: var(--ah-space-2) var(--ah-space-3);
  text-align: left;
  border-bottom: 1px solid var(--ah-color-border);
  vertical-align: top;
}

.wf-table th {
  color: var(--ah-color-text-secondary);
  font-weight: 600;
  white-space: nowrap;
  background: var(--ah-color-card-muted);
  position: sticky;
  top: 0;
  z-index: 1;
}

.wf-table tbody tr:last-child td {
  border-bottom: none;
}

.wf-table__actions {
  display: flex;
  gap: var(--ah-space-1);
  flex-wrap: wrap;
}

.wf-table__expand > td {
  background: var(--ah-color-card-muted);
}

.wf-table--node {
  font-size: var(--ah-font-size-xs);
}

.wf-table__error {
  max-width: 240px;
  color: var(--ah-color-danger);
  word-break: break-all;
}

.wf-table__mono {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
}

.wf-table__link {
  padding: 0;
  border: none;
  background: none;
  color: var(--ah-color-brand);
  font-size: var(--ah-font-size-xs);
  cursor: pointer;
}

.wf-table__link:hover {
  text-decoration: underline;
}

.wf-detail {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--ah-space-3);
  padding: var(--ah-space-2) 0;
}

.wf-detail__block {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  min-width: 0;
}

.wf-detail__label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  font-weight: 600;
}

.wf-detail__json {
  margin: 0;
  max-height: 220px;
  overflow: auto;
  padding: var(--ah-space-2);
  border-radius: var(--ah-radius-sm);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-all;
}

.wf-runs__progress {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
  padding: var(--ah-space-2) var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card-muted);
  font-size: var(--ah-font-size-xs);
}

.wf-runs__progress-label {
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.wf-runs__progress-final {
  color: var(--ah-color-text-secondary);
}

@media (max-width: 720px) {
  .wf-detail {
    grid-template-columns: 1fr;
  }

  .wf__search {
    width: 100%;
  }
}
</style>
