<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download } from '@element-plus/icons-vue'
import DiffView from '@/components/workspace/DiffView.vue'
import CodePreviewDialog from '@/components/workspace/CodePreviewDialog.vue'
import {
  decideWorkspaceChange,
  downloadWorkspaceArchive,
  fetchWorkspaceFileText,
  fetchWorkspaceTree,
  getWorkspaceChange,
  type WorkspaceNode,
} from '@/api/modules/workspace'
import type { WorkspaceChange, WorkspaceChangeDetail, WorkspaceFileText } from '@/types/domain'
import { apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'

const props = defineProps<{
  open: boolean
  conversationId: string
  rootFolderId: string
  changes: WorkspaceChange[]
  loading?: boolean
}>()

const emit = defineEmits<{
  (event: 'update:open', value: boolean): void
  (event: 'refresh'): void
}>()

type TabKey = 'changes' | 'files'

const tab = ref<TabKey>('changes')
const selectedId = ref('')
const detail = ref<WorkspaceChangeDetail | null>(null)
const detailLoading = ref(false)
const decidingId = ref('')
const bulkBusy = ref(false)

const { run, isLoading, isRowPending } = useActionLoading('workspace-panel')

const tree = ref<WorkspaceNode[]>([])
const treeLoading = ref(false)
const archiveBusy = ref(false)
const expanded = ref<Set<string>>(new Set())
const previewOpen = ref(false)
const previewFile = ref<WorkspaceFileText | null>(null)
const previewLoading = ref(false)
const previewError = ref('')

const opLabels: Record<string, string> = {
  create: '新建',
  modify: '修改',
  delete: '删除',
}

const pending = computed(() => props.changes.filter((item) => item.status === 'pending'))

/** 会话绑定的根目录节点，用于展示项目名与打包下载 */
const rootNode = computed(() => tree.value.find((node) => node.id === props.rootFolderId) ?? null)

const treeItems = computed(() => {
  const children = new Map<string, WorkspaceNode[]>()
  for (const node of tree.value) {
    const key = node.parentId ?? ''
    const list = children.get(key) ?? []
    list.push(node)
    children.set(key, list)
  }
  const sorted = (list: WorkspaceNode[]) =>
    [...list].sort((left, right) => {
      if (left.nodeType !== right.nodeType) {
        return left.nodeType === 'folder' ? -1 : 1
      }
      return left.name.localeCompare(right.name, 'zh-Hans-CN')
    })
  const items: Array<{ node: WorkspaceNode; depth: number }> = []
  const walk = (parentId: string, depth: number): void => {
    for (const node of sorted(children.get(parentId) ?? [])) {
      items.push({ node, depth })
      if (node.nodeType === 'folder' && expanded.value.has(node.id)) {
        walk(node.id, depth + 1)
      }
    }
  }
  if (props.rootFolderId) {
    walk(props.rootFolderId, 0)
  }
  return items
})

watch(
  () => [props.open, tab.value, props.rootFolderId] as const,
  ([open, currentTab]) => {
    if (!open) {
      return
    }
    if (currentTab === 'files') {
      void loadTree()
    }
  },
  { immediate: true },
)

watch(
  () => props.conversationId,
  () => {
    selectedId.value = ''
    detail.value = null
    tree.value = []
    expanded.value = new Set()
  },
)

function close(): void {
  emit('update:open', false)
}

async function loadTree(): Promise<void> {
  if (!props.rootFolderId || treeLoading.value) {
    return
  }
  treeLoading.value = true
  try {
    tree.value = await fetchWorkspaceTree()
    expanded.value = new Set([props.rootFolderId, ...expanded.value])
  } catch (error) {
    ElMessage.error(apiErrorMessage(error, '文件列表加载失败'))
  } finally {
    treeLoading.value = false
  }
}

function toggleFolder(node: WorkspaceNode): void {
  const next = new Set(expanded.value)
  if (next.has(node.id)) {
    next.delete(node.id)
  } else {
    next.add(node.id)
  }
  expanded.value = next
}

async function openChange(change: WorkspaceChange): Promise<void> {
  selectedId.value = change.id
  detail.value = null
  detailLoading.value = true
  try {
    detail.value = await getWorkspaceChange(change.id)
  } catch (error) {
    ElMessage.error(apiErrorMessage(error, '差异加载失败'))
  } finally {
    detailLoading.value = false
  }
}

function backToList(): void {
  selectedId.value = ''
  detail.value = null
}

async function decide(change: WorkspaceChange, action: 'approve' | 'revert'): Promise<void> {
  if (decidingId.value) {
    return
  }
  if (action === 'revert') {
    try {
      await ElMessageBox.confirm(
        `将按变更前的内容还原 ${change.path}，确定继续？`,
        '还原文件',
        { type: 'warning', confirmButtonText: '还原', cancelButtonText: '取消' },
      )
    } catch {
      return
    }
  }
  decidingId.value = change.id
  try {
    await decideWorkspaceChange(change.id, action)
    if (action === 'revert' && selectedId.value === change.id) {
      backToList()
    }
    ElMessage.success(action === 'approve' ? '已保留改动' : '已还原文件')
    emit('refresh')
  } catch (error) {
    ElMessage.error(apiErrorMessage(error, action === 'approve' ? '保留失败' : '还原失败'))
  } finally {
    decidingId.value = ''
  }
}

/** 详情面板的保留/还原：直接锁定当前选中的变更 */
function decideDetail(action: 'approve' | 'revert'): void {
  const change = detail.value?.change
  if (change) {
    void run(action, () => decide(change, action))
  }
}

async function bulkDecide(action: 'approve' | 'revert'): Promise<void> {
  const targets = pending.value.filter((item) => item.revertible || action === 'approve')
  if (!targets.length || bulkBusy.value) {
    return
  }
  if (action === 'revert') {
    try {
      await ElMessageBox.confirm(
        `将还原 ${targets.length} 个文件到变更前的内容，确定继续？`,
        '全部还原',
        { type: 'warning', confirmButtonText: '全部还原', cancelButtonText: '取消' },
      )
    } catch {
      return
    }
  }
  bulkBusy.value = true
  let failed = 0
  for (const change of targets) {
    try {
      await decideWorkspaceChange(change.id, action)
    } catch {
      failed++
    }
  }
  bulkBusy.value = false
  backToList()
  if (failed) {
    ElMessage.warning(`${failed} 个文件处理失败，请单独重试`)
  } else {
    ElMessage.success(action === 'approve' ? '已全部保留' : '已全部还原')
  }
  emit('refresh')
}

async function openFile(node: WorkspaceNode): Promise<void> {
  if (node.nodeType !== 'file') {
    return
  }
  previewOpen.value = true
  previewLoading.value = true
  previewError.value = ''
  previewFile.value = null
  try {
    previewFile.value = await fetchWorkspaceFileText(node.id)
  } catch (error) {
    previewError.value = apiErrorMessage(error, '文件读取失败')
  } finally {
    previewLoading.value = false
  }
}

/** 把整个绑定目录打包成 ZIP 下载 */
async function downloadProject(): Promise<void> {
  const root = rootNode.value
  if (!root || archiveBusy.value) {
    return
  }
  archiveBusy.value = true
  try {
    ElMessage.info(`正在打包 ${root.name}…`)
    await downloadWorkspaceArchive(root)
  } catch (error) {
    ElMessage.error(apiErrorMessage(error, '项目打包失败'))
  } finally {
    archiveBusy.value = false
  }
}
</script>

<template>
  <aside v-show="open" class="ws-panel" aria-label="工作空间面板">
    <header class="ws-panel__head">
      <span class="ws-panel__title">工作空间</span>
      <button type="button" class="ws-panel__close" aria-label="收起面板" @click="close">×</button>
    </header>

    <div class="ws-panel__tabs">
      <button
        type="button"
        class="ws-panel__tab"
        :class="{ 'ws-panel__tab--active': tab === 'changes' }"
        @click="tab = 'changes'"
      >
        变更
        <span v-if="pending.length" class="ws-panel__badge">{{ pending.length }}</span>
      </button>
      <button
        type="button"
        class="ws-panel__tab"
        :class="{ 'ws-panel__tab--active': tab === 'files' }"
        @click="tab = 'files'"
      >
        文件
      </button>
    </div>

    <div class="ws-panel__body">
      <template v-if="tab === 'changes'">
        <div v-if="selectedId" class="ws-panel__detail">
          <div class="ws-panel__detail-bar">
            <button type="button" class="ws-panel__link" @click="backToList">← 返回变更列表</button>
            <div class="ws-panel__detail-actions">
              <el-button
                size="small"
                :loading="isLoading('revert')"
                :disabled="Boolean(decidingId)"
                @click="decideDetail('revert')"
              >
                还原
              </el-button>
              <el-button
                size="small"
                type="primary"
                :loading="isLoading('approve')"
                :disabled="Boolean(decidingId)"
                @click="decideDetail('approve')"
              >
                保留
              </el-button>
            </div>
          </div>
          <DiffView :detail="detail" :loading="detailLoading" />
        </div>

        <template v-else>
          <p v-if="loading" class="ws-panel__state">正在加载变更…</p>
          <p v-else-if="!pending.length" class="ws-panel__state">暂无待确认的文件变更</p>
          <ul v-else class="ws-panel__list">
            <li v-for="change in pending" :key="change.id" class="ws-panel__item">
              <button type="button" class="ws-panel__item-main" @click="run('detail', () => openChange(change))">
                <span class="ws-panel__path" :title="change.path">{{ change.path }}</span>
                <span class="ws-panel__meta">
                  <span class="ws-panel__op">{{ opLabels[change.op] ?? change.op }}</span>
                  <span class="ws-panel__stat ws-panel__stat--add">+{{ change.additions }}</span>
                  <span class="ws-panel__stat ws-panel__stat--del">-{{ change.deletions }}</span>
                  <span v-if="!change.revertible" class="ws-panel__warn">不可还原</span>
                </span>
              </button>
              <div class="ws-panel__item-actions">
                <el-button
                  size="small"
                  :loading="isLoading('revert', change.id)"
                  :disabled="isRowPending(change.id) || Boolean(decidingId)"
                  @click="run('revert', () => decide(change, 'revert'), change.id)"
                >
                  拒绝
                </el-button>
                <el-button
                  size="small"
                  type="primary"
                  :loading="isLoading('approve', change.id)"
                  :disabled="isRowPending(change.id) || Boolean(decidingId)"
                  @click="run('approve', () => decide(change, 'approve'), change.id)"
                >
                  同意
                </el-button>
              </div>
            </li>
          </ul>
          <div v-if="pending.length" class="ws-panel__footer">
            <el-button
              size="small"
              :loading="isLoading('bulk-revert')"
              :disabled="bulkBusy"
              @click="run('bulk-revert', () => bulkDecide('revert'))"
            >
              全部还原
            </el-button>
            <el-button
              size="small"
              type="primary"
              :loading="isLoading('bulk-approve')"
              :disabled="bulkBusy"
              @click="run('bulk-approve', () => bulkDecide('approve'))"
            >
              全部保留
            </el-button>
          </div>
        </template>
      </template>

      <template v-else>
        <div class="ws-panel__filebar">
          <span class="ws-panel__filebar-name" :title="rootNode?.path">
            {{ rootNode?.name ?? '项目文件' }}
          </span>
          <el-button
            size="small"
            :icon="Download"
            :loading="archiveBusy"
            :disabled="!rootNode"
            @click="downloadProject"
          >
            下载项目
          </el-button>
        </div>
        <p v-if="treeLoading" class="ws-panel__state">正在加载文件…</p>
        <p v-else-if="!treeItems.length" class="ws-panel__state">绑定目录下暂无文件</p>
        <ul v-else class="ws-panel__list">
          <li v-for="item in treeItems" :key="item.node.id">
            <button
              type="button"
              class="ws-panel__file"
              :style="{ paddingLeft: `${8 + item.depth * 14}px` }"
              :class="{ 'ws-panel__file--folder': item.node.nodeType === 'folder' }"
              @click="item.node.nodeType === 'folder' ? toggleFolder(item.node) : run('open', () => openFile(item.node))"
            >
              <span class="ws-panel__file-icon">
                {{ item.node.nodeType === 'folder' ? (expanded.has(item.node.id) ? '▾' : '▸') : '·' }}
              </span>
              <span class="ws-panel__file-name" :title="item.node.path">{{ item.node.name }}</span>
            </button>
          </li>
        </ul>
      </template>
    </div>

    <CodePreviewDialog
      v-model="previewOpen"
      :file="previewFile"
      :loading="previewLoading"
      :error="previewError"
    />
  </aside>
</template>

<style scoped>
.ws-panel {
  display: flex;
  flex: 0 0 360px;
  flex-direction: column;
  min-height: 0;
  background: var(--ah-color-bg-elevated);
  border-left: 1px solid var(--ah-color-border);
}

.ws-panel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--ah-space-2) var(--ah-space-3);
  border-bottom: 1px solid var(--ah-color-border);
}

.ws-panel__title {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
}

.ws-panel__close {
  padding: 0 var(--ah-space-2);
  font-size: 18px;
  line-height: 1;
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: none;
  cursor: pointer;
}

.ws-panel__tabs {
  display: flex;
  gap: var(--ah-space-1);
  padding: var(--ah-space-1) var(--ah-space-2);
  border-bottom: 1px solid var(--ah-color-border);
}

.ws-panel__tab {
  display: inline-flex;
  align-items: center;
  gap: var(--ah-space-1);
  padding: var(--ah-space-1) var(--ah-space-3);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: none;
  border-radius: var(--ah-radius-full);
  cursor: pointer;
}

.ws-panel__tab--active {
  color: var(--ah-color-brand);
  background: var(--ah-color-card-muted);
}

.ws-panel__badge {
  min-width: 16px;
  padding: 0 4px;
  font-size: 10px;
  line-height: 16px;
  color: var(--ah-color-brand-contrast);
  text-align: center;
  background: var(--ah-color-brand);
  border-radius: var(--ah-radius-full);
}

.ws-panel__body {
  flex: 1;
  min-height: 0;
  overflow: auto;
  display: flex;
  flex-direction: column;
}

.ws-panel__state {
  padding: var(--ah-space-4);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.ws-panel__filebar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  padding: var(--ah-space-2) var(--ah-space-3);
  border-bottom: 1px solid var(--ah-color-border);
}

.ws-panel__filebar-name {
  overflow: hidden;
  font-size: var(--ah-font-size-xs);
  font-weight: 600;
  color: var(--ah-color-text);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.ws-panel__list {
  flex: 1;
  margin: 0;
  padding: var(--ah-space-1) 0;
  overflow: auto;
  list-style: none;
}

.ws-panel__item {
  padding: var(--ah-space-2) var(--ah-space-3);
  border-bottom: 1px solid var(--ah-color-border);
}

.ws-panel__item-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  width: 100%;
  padding: 0;
  text-align: left;
  background: transparent;
  border: none;
  cursor: pointer;
}

.ws-panel__path {
  overflow: hidden;
  font-family: var(--ah-font-mono);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.ws-panel__meta {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  font-size: 11px;
  color: var(--ah-color-text-secondary);
}

.ws-panel__op {
  padding: 0 var(--ah-space-2);
  color: var(--ah-color-brand-contrast);
  background: var(--ah-color-brand);
  border-radius: var(--ah-radius-full);
}

.ws-panel__stat--add {
  color: #22c55e;
}

.ws-panel__stat--del {
  color: #ef4444;
}

.ws-panel__warn {
  color: var(--ah-color-warning);
}

.ws-panel__item-actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-2);
}

.ws-panel__footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--ah-space-2);
  padding: var(--ah-space-2) var(--ah-space-3);
  border-top: 1px solid var(--ah-color-border);
}

.ws-panel__detail {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}

.ws-panel__detail-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  padding: var(--ah-space-2) var(--ah-space-3);
  border-bottom: 1px solid var(--ah-color-border);
}

.ws-panel__detail-actions {
  display: flex;
  gap: var(--ah-space-1);
}

.ws-panel__link {
  padding: 0;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
  background: transparent;
  border: none;
  cursor: pointer;
}

.ws-panel__file {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  width: 100%;
  padding: 4px 8px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text);
  text-align: left;
  background: transparent;
  border: none;
  cursor: pointer;
}

.ws-panel__file:hover {
  background: var(--ah-color-card-muted);
}

.ws-panel__file--folder {
  color: var(--ah-color-text-secondary);
}

.ws-panel__file-icon {
  flex: 0 0 12px;
  color: var(--ah-color-text-muted);
}

.ws-panel__file-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
</style>
