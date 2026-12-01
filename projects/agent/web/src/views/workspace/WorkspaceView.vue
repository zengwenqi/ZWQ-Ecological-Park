<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import {
  CaretRight,
  Check,
  Delete,
  Document,
  Download,
  EditPen,
  Folder,
  FolderAdd,
  FolderOpened,
  Picture,
  Plus,
  Refresh,
  Upload,
} from '@element-plus/icons-vue'
import * as workspaceApi from '@/api/modules/workspace'
import type { WorkspaceNode } from '@/api/modules/workspace'
import CodePreviewDialog from '@/components/workspace/CodePreviewDialog.vue'
import type { WorkspaceFileText } from '@/types/domain'
import { apiErrorMessage, showApiError } from '@/utils/errorToast'
import { formatDateTime } from '@/utils/time'
import { useActionLoading } from '@/composables/useActionLoading'

interface FolderRow {
  node: WorkspaceNode
  depth: number
}

interface MoveTarget {
  id: string | null
  name: string
  depth: number
  current: boolean
}

const nodes = ref<WorkspaceNode[]>([])
const loading = ref(false)
const uploading = ref(false)
const creating = ref(false)

const { run, isLoading, isRowPending } = useActionLoading('workspace-view')
const currentFolderId = ref<string | null>(null)
const expandedIds = ref<Set<string>>(new Set())
const selectedId = ref<string | null>(null)
const errorMessage = ref('')

const previewVisible = ref(false)
const previewNode = ref<WorkspaceNode | null>(null)
const previewLoading = ref(false)
const previewKind = ref<'image' | 'pdf' | 'none'>('none')
const previewUrl = ref('')

const textPreviewOpen = ref(false)
const textPreviewFile = ref<WorkspaceFileText | null>(null)
const textPreviewLoading = ref(false)
const textPreviewError = ref('')

const moveVisible = ref(false)
const moving = ref(false)
const moveNode = ref<WorkspaceNode | null>(null)
const moveTargetId = ref<string | null>(null)

const nodeMap = computed(() => {
  const map = new Map<string, WorkspaceNode>()
  for (const node of nodes.value) {
    map.set(node.id, node)
  }
  return map
})

const folderBuckets = computed(() => {
  const buckets = new Map<string | null, WorkspaceNode[]>()
  for (const node of nodes.value) {
    if (node.nodeType !== 'folder') {
      continue
    }
    const key = node.parentId
    const list = buckets.get(key) ?? []
    list.push(node)
    buckets.set(key, list)
  }
  return buckets
})

/** 只输出父级已展开的文件夹，形成逐层展开的树 */
const visibleFolderRows = computed<FolderRow[]>(() => {
  const rows: FolderRow[] = []
  const walk = (parentId: string | null, depth: number): void => {
    const list = (folderBuckets.value.get(parentId) ?? []).slice().sort(
      (a, b) => a.name.localeCompare(b.name, 'zh-CN'),
    )
    for (const node of list) {
      rows.push({ node, depth })
      if (expandedIds.value.has(node.id)) {
        walk(node.id, depth + 1)
      }
    }
  }
  walk(null, 0)
  return rows
})

function hasChildFolders(id: string): boolean {
  return (folderBuckets.value.get(id) ?? []).length > 0
}

function toggleExpand(id: string): void {
  const next = new Set(expandedIds.value)
  if (next.has(id)) {
    next.delete(id)
  } else {
    next.add(id)
  }
  expandedIds.value = next
}

/** 展开目标文件夹的祖先链，让左侧树始终能定位到当前目录 */
function revealFolder(id: string, expandSelf = false): void {
  const next = new Set(expandedIds.value)
  if (expandSelf) {
    next.add(id)
  }
  let cursor = nodeMap.value.get(id)
  while (cursor?.parentId) {
    next.add(cursor.parentId)
    cursor = nodeMap.value.get(cursor.parentId)
  }
  expandedIds.value = next
}

/** 移动对话框的目标目录列表：排除节点自身及其子目录 */
const moveTargets = computed<MoveTarget[]>(() => {
  const node = moveNode.value
  if (!node) {
    return []
  }
  const excluded = new Set<string>()
  if (node.nodeType === 'folder') {
    for (const item of nodes.value) {
      if (item.id === node.id || item.path.startsWith(`${node.path}/`)) {
        excluded.add(item.id)
      }
    }
  }
  const currentTarget = node.parentId ?? null
  const list: MoveTarget[] = [
    { id: null, name: '根目录', depth: 0, current: currentTarget === null },
  ]
  const walk = (parentId: string | null, depth: number): void => {
    const folders = (folderBuckets.value.get(parentId) ?? []).slice().sort(
      (a, b) => a.name.localeCompare(b.name, 'zh-CN'),
    )
    for (const folder of folders) {
      if (excluded.has(folder.id)) {
        continue
      }
      list.push({ id: folder.id, name: folder.name, depth, current: folder.id === currentTarget })
      walk(folder.id, depth + 1)
    }
  }
  walk(null, 1)
  return list
})

const currentFolder = computed<WorkspaceNode | null>(
  () => nodes.value.find((node) => node.id === currentFolderId.value) ?? null,
)

const breadcrumb = computed<WorkspaceNode[]>(() => {
  const chain: WorkspaceNode[] = []
  let cursor = currentFolder.value
  while (cursor) {
    chain.unshift(cursor)
    cursor = cursor.parentId
      ? nodes.value.find((node) => node.id === cursor?.parentId) ?? null
      : null
  }
  return chain
})

const children = computed<WorkspaceNode[]>(() => {
  const list = nodes.value.filter((node) => node.parentId === currentFolderId.value)
  return list.sort((a, b) => {
    if (a.nodeType !== b.nodeType) {
      return a.nodeType === 'folder' ? -1 : 1
    }
    return a.name.localeCompare(b.name, 'zh-CN')
  })
})

async function refresh(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    nodes.value = await workspaceApi.fetchWorkspaceTree()
    if (currentFolderId.value && !nodes.value.some((node) => node.id === currentFolderId.value)) {
      currentFolderId.value = null
    } else if (currentFolderId.value) {
      revealFolder(currentFolderId.value)
    }
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '工作空间加载失败')
  } finally {
    loading.value = false
  }
}

function selectFolder(id: string | null): void {
  currentFolderId.value = id
  selectedId.value = null
  if (id) {
    revealFolder(id)
  }
}

function openFolder(node: WorkspaceNode): void {
  currentFolderId.value = node.id
  selectedId.value = null
  revealFolder(node.id, true)
}

async function handleCreateFolder(): Promise<void> {
  let raw = ''
  try {
    const result = (await ElMessageBox.prompt('请输入文件夹名称', '新建文件夹', {
      inputPlaceholder: '例如：项目资料',
      confirmButtonText: '创建',
      cancelButtonText: '取消',
      inputValidator: (value: string) => (value?.trim() ? true : '名称不能为空'),
    })) as { value?: string }
    raw = result.value ?? ''
  } catch {
    return
  }
  const name = raw.trim()
  if (!name || creating.value) {
    return
  }
  creating.value = true
  try {
    await workspaceApi.createFolder(currentFolderId.value, name)
    ElMessage.success('文件夹已创建')
    await refresh()
  } catch (error) {
    showApiError(error, '新建文件夹失败')
  } finally {
    creating.value = false
  }
}

/** el-upload 自定义上传：交给接口模块处理鉴权与进度 */
async function handleUploadRequest(options: { file: File }): Promise<void> {
  uploading.value = true
  try {
    await workspaceApi.uploadWorkspaceFile(currentFolderId.value, options.file)
    ElMessage.success(`已上传 ${options.file.name}`)
    await refresh()
  } catch (error) {
    showApiError(error, '上传失败')
  } finally {
    uploading.value = false
  }
}

async function handleRename(node: WorkspaceNode): Promise<void> {
  let raw = ''
  try {
    const result = (await ElMessageBox.prompt('请输入新的名称', '重命名', {
      inputValue: node.name,
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputValidator: (value: string) => (value?.trim() ? true : '名称不能为空'),
    })) as { value?: string }
    raw = result.value ?? ''
  } catch {
    return
  }
  const name = raw.trim()
  if (!name || name === node.name) {
    return
  }
  try {
    await workspaceApi.renameWorkspaceNode(node.id, name)
    ElMessage.success('已重命名')
    await refresh()
  } catch (error) {
    showApiError(error, '重命名失败')
  }
}

function openMoveDialog(node: WorkspaceNode): void {
  moveNode.value = node
  moveTargetId.value = node.parentId ?? null
  moveVisible.value = true
}

function resetMove(): void {
  moveNode.value = null
  moveTargetId.value = null
  moving.value = false
}

async function confirmMove(): Promise<void> {
  const node = moveNode.value
  if (!node || moving.value) {
    return
  }
  if ((node.parentId ?? null) === moveTargetId.value) {
    moveVisible.value = false
    return
  }
  moving.value = true
  try {
    await workspaceApi.moveWorkspaceNode(node.id, moveTargetId.value)
    ElMessage.success(`已移动「${node.name}」`)
    moveVisible.value = false
    await refresh()
  } catch (error) {
    showApiError(error, '移动失败')
  } finally {
    moving.value = false
  }
}

async function handleDelete(node: WorkspaceNode): Promise<void> {
  const tip = node.nodeType === 'folder'
    ? `删除后文件夹内的所有内容都会一并移除，确认删除「${node.name}」？`
    : `删除后不可恢复，确认删除「${node.name}」？`
  try {
    await ElMessageBox.confirm(tip, '删除', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await workspaceApi.deleteWorkspaceNode(node.id)
    ElMessage.success('已删除')
    await refresh()
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

async function handleDownload(node: WorkspaceNode): Promise<void> {
  try {
    await workspaceApi.downloadWorkspaceFile(node)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '下载失败')
  }
}

/** 下载文件夹（项目）为 ZIP 压缩包 */
async function handleDownloadFolder(node: WorkspaceNode): Promise<void> {
  try {
    ElMessage.info(`正在打包 ${node.name}…`)
    await workspaceApi.downloadWorkspaceArchive(node)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '项目打包失败')
  }
}

/** 打包下载当前目录 */
function downloadCurrentFolder(): void {
  const folder = currentFolder.value
  if (folder) {
    void run('download-folder', () => handleDownloadFolder(folder))
  }
}

/** 预览弹窗内的兜底下载 */
function downloadPreviewFile(): void {
  const node = previewNode.value
  if (node) {
    void run('download', () => handleDownload(node))
  }
}

function resetPreview(): void {
  if (previewUrl.value) {
    URL.revokeObjectURL(previewUrl.value)
  }
  previewUrl.value = ''
  previewKind.value = 'none'
  previewNode.value = null
}

const TEXT_EXTENSIONS = new Set([
  'java', 'py', 'ts', 'tsx', 'js', 'jsx', 'mjs', 'cjs', 'json', 'vue', 'html', 'htm', 'css',
  'scss', 'less', 'sql', 'yml', 'yaml', 'xml', 'md', 'markdown', 'sh', 'bash', 'go', 'rs',
  'c', 'h', 'cpp', 'hpp', 'php', 'rb', 'kt', 'kts', 'cs', 'txt', 'toml', 'ini', 'properties',
  'log', 'conf', 'env',
])

function isTextPreviewable(node: WorkspaceNode, mime: string): boolean {
  if (mime.startsWith('image/') || mime === 'application/pdf') {
    return false
  }
  if (mime.startsWith('text/') || /json|xml|javascript|yaml|sql|markdown/.test(mime)) {
    return true
  }
  const name = node.name.toLowerCase()
  if (name === 'dockerfile' || name === '.env' || name === '.gitignore') {
    return true
  }
  const dot = name.lastIndexOf('.')
  return dot >= 0 && TEXT_EXTENSIONS.has(name.slice(dot + 1))
}

/** 文本文件统一走语法高亮预览弹窗，图片与 PDF 保持原有流式预览 */
async function openTextPreview(node: WorkspaceNode): Promise<void> {
  textPreviewOpen.value = true
  textPreviewLoading.value = true
  textPreviewError.value = ''
  textPreviewFile.value = null
  try {
    textPreviewFile.value = await workspaceApi.fetchWorkspaceFileText(node.id)
  } catch (error) {
    textPreviewError.value = apiErrorMessage(error, '文件读取失败')
  } finally {
    textPreviewLoading.value = false
  }
}

async function handlePreview(node: WorkspaceNode): Promise<void> {
  const mime = node.mimeType ?? ''
  if (isTextPreviewable(node, mime)) {
    void openTextPreview(node)
    return
  }
  resetPreview()
  previewNode.value = node
  previewVisible.value = true
  previewLoading.value = true
  try {
    const blob = await workspaceApi.fetchWorkspacePreview(node.id)
    if (mime.startsWith('image/')) {
      previewKind.value = 'image'
      previewUrl.value = URL.createObjectURL(blob)
    } else if (mime === 'application/pdf') {
      previewKind.value = 'pdf'
      previewUrl.value = URL.createObjectURL(blob)
    }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '预览失败')
  } finally {
    previewLoading.value = false
  }
}

function formatSize(bytes: number): string {
  if (!bytes) {
    return '—'
  }
  if (bytes < 1024) {
    return `${bytes} B`
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(1)} KB`
  }
  return `${(bytes / 1024 / 1024).toFixed(2)} MB`
}

function formatUpdatedAt(value: string): string {
  const ts = Date.parse(value)
  return Number.isNaN(ts) ? '—' : formatDateTime(ts).slice(0, 16)
}

function nodeIcon(node: WorkspaceNode) {
  if (node.nodeType === 'folder') {
    return Folder
  }
  return (node.mimeType ?? '').startsWith('image/') ? Picture : Document
}

function nodeTypeLabel(node: WorkspaceNode): string {
  if (node.nodeType === 'folder') {
    return '文件夹'
  }
  const dot = node.name.lastIndexOf('.')
  const ext = dot > 0 ? node.name.slice(dot + 1).toUpperCase() : ''
  return ext ? `${ext} 文件` : '文件'
}

onMounted(refresh)
onBeforeUnmount(resetPreview)
</script>

<template>
  <div class="workspace">
    <aside class="workspace__tree">
      <div class="workspace__tree-head">
        <span>我的空间</span>
        <el-button
          :icon="Refresh"
          size="small"
          circle
          text
          title="刷新"
          :loading="isLoading('refresh')"
          @click="run('refresh', refresh)"
        />
      </div>
      <div class="workspace__tree-body">
        <div
          class="workspace__tree-item"
          :class="{ 'workspace__tree-item--active': currentFolderId === null }"
          role="treeitem"
          tabindex="0"
          @click="selectFolder(null)"
          @keydown.enter="selectFolder(null)"
        >
          <span class="workspace__tree-caret workspace__tree-caret--empty"></span>
          <el-icon class="workspace__tree-icon"><FolderOpened /></el-icon>
          <span class="workspace__tree-name">根目录</span>
        </div>
        <div
          v-for="row in visibleFolderRows"
          :key="row.node.id"
          class="workspace__tree-item"
          :class="{ 'workspace__tree-item--active': currentFolderId === row.node.id }"
          :style="{ paddingLeft: `${8 + (row.depth + 1) * 14}px` }"
          role="treeitem"
          tabindex="0"
          @click="selectFolder(row.node.id)"
          @keydown.enter="selectFolder(row.node.id)"
        >
          <span
            class="workspace__tree-caret"
            :class="{ 'workspace__tree-caret--empty': !hasChildFolders(row.node.id) }"
            @click.stop="hasChildFolders(row.node.id) && toggleExpand(row.node.id)"
          >
            <el-icon v-if="hasChildFolders(row.node.id)">
              <CaretRight :class="{ 'is-open': expandedIds.has(row.node.id) }" />
            </el-icon>
          </span>
          <el-icon class="workspace__tree-icon"><Folder /></el-icon>
          <span class="workspace__tree-name">{{ row.node.name }}</span>
        </div>
        <p v-if="!loading && !visibleFolderRows.length" class="workspace__tree-hint">还没有文件夹</p>
      </div>
    </aside>

    <section class="workspace__main">
      <header class="workspace__head">
        <div class="workspace__crumb">
          <button type="button" class="workspace__crumb-item" @click="selectFolder(null)">
            根目录
          </button>
          <template v-for="folder in breadcrumb" :key="folder.id">
            <span class="workspace__crumb-sep">/</span>
            <button
              type="button"
              class="workspace__crumb-item"
              @click="selectFolder(folder.id)"
            >
              {{ folder.name }}
            </button>
          </template>
        </div>
        <div class="workspace__actions">
          <el-button
            v-if="currentFolder"
            :icon="Download"
            size="small"
            :loading="isLoading('download-folder')"
            @click="downloadCurrentFolder"
          >
            下载项目
          </el-button>
          <el-button :icon="Plus" size="small" :loading="creating" @click="handleCreateFolder">
            新建文件夹
          </el-button>
          <el-upload
            action="#"
            :show-file-list="false"
            :http-request="handleUploadRequest"
            :disabled="uploading"
            multiple
          >
            <el-button :icon="Upload" size="small" type="primary" :loading="uploading">
              上传文件
            </el-button>
          </el-upload>
        </div>
      </header>

      <div class="workspace__body">
        <el-alert
          v-if="errorMessage"
          class="workspace__alert"
          type="error"
          :closable="false"
          show-icon
        >
          {{ errorMessage }}
        </el-alert>

        <p v-if="loading" class="workspace__hint">加载中…</p>
        <div v-else-if="!children.length" class="workspace__empty">
          <el-icon :size="34"><Folder /></el-icon>
          <p>这里还没有内容</p>
          <p class="workspace__empty-sub">上传文件或新建文件夹，也可以直接使用对话产出的代码文件</p>
        </div>

        <template v-else>
          <div class="workspace__list-head">
            <span class="workspace__col workspace__col--name">名称</span>
            <span class="workspace__col workspace__col--time">修改日期</span>
            <span class="workspace__col workspace__col--type">类型</span>
            <span class="workspace__col workspace__col--size">大小</span>
            <span class="workspace__col workspace__col--actions"></span>
          </div>
          <div class="workspace__list-scroll" @click.self="selectedId = null">
            <ul class="workspace__list">
              <li
                v-for="node in children"
                :key="node.id"
                class="workspace__row"
                :class="{
                  'workspace__row--folder': node.nodeType === 'folder',
                  'workspace__row--selected': selectedId === node.id,
                }"
                tabindex="0"
                @click="selectedId = node.id"
                @keydown.enter="node.nodeType === 'folder' ? openFolder(node) : handlePreview(node)"
                @dblclick="node.nodeType === 'folder' ? openFolder(node) : handlePreview(node)"
              >
                <span class="workspace__col workspace__col--name">
                  <el-icon class="workspace__row-icon"><component :is="nodeIcon(node)" /></el-icon>
                  <span class="workspace__row-name" :title="node.name">{{ node.name }}</span>
                </span>
                <span class="workspace__col workspace__col--time">{{ formatUpdatedAt(node.updatedAt) }}</span>
                <span class="workspace__col workspace__col--type">{{ nodeTypeLabel(node) }}</span>
                <span class="workspace__col workspace__col--size">
                  {{ node.nodeType === 'folder' ? '—' : formatSize(node.sizeBytes) }}
                </span>
                <span class="workspace__col workspace__col--actions workspace__row-actions">
                  <template v-if="node.nodeType === 'folder'">
                    <el-button
                      :icon="FolderOpened"
                      text
                      size="small"
                      title="打开"
                      :disabled="isRowPending(node.id)"
                      @click.stop="openFolder(node)"
                    />
                    <el-button
                      :icon="Download"
                      text
                      size="small"
                      title="打包下载"
                      :loading="isLoading('archive', node.id)"
                      :disabled="isRowPending(node.id)"
                      @click.stop="run('archive', () => handleDownloadFolder(node), node.id)"
                    />
                  </template>
                  <el-button
                    v-else
                    :icon="Download"
                    text
                    size="small"
                    title="下载"
                    :loading="isLoading('download', node.id)"
                    :disabled="isRowPending(node.id)"
                    @click.stop="run('download', () => handleDownload(node), node.id)"
                  />
                  <el-button
                    :icon="FolderAdd"
                    text
                    size="small"
                    title="移动到"
                    :disabled="isRowPending(node.id)"
                    @click.stop="openMoveDialog(node)"
                  />
                  <el-button
                    :icon="EditPen"
                    text
                    size="small"
                    title="重命名"
                    :loading="isLoading('rename', node.id)"
                    :disabled="isRowPending(node.id)"
                    @click.stop="run('rename', () => handleRename(node), node.id)"
                  />
                  <el-button
                    :icon="Delete"
                    text
                    size="small"
                    title="删除"
                    :loading="isLoading('remove', node.id)"
                    :disabled="isRowPending(node.id)"
                    @click.stop="run('remove', () => handleDelete(node), node.id)"
                  />
                </span>
              </li>
            </ul>
          </div>
        </template>
      </div>
    </section>

    <el-dialog
      v-model="previewVisible"
      :title="previewNode?.name ?? '预览'"
      width="72%"
      top="7vh"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
      @closed="resetPreview"
    >
      <div class="workspace__preview">
        <p v-if="previewLoading" class="workspace__hint">加载中…</p>
        <img
          v-else-if="previewKind === 'image'"
          class="workspace__preview-image"
          :src="previewUrl"
          :alt="previewNode?.name ?? ''"
        />
        <iframe
          v-else-if="previewKind === 'pdf'"
          class="workspace__preview-frame"
          :src="previewUrl"
        ></iframe>
        <div v-else class="workspace__preview-fallback">
          <p>该类型暂不支持在线预览</p>
          <el-button
            v-if="previewNode"
            type="primary"
            size="small"
            :loading="isLoading('download')"
            @click="downloadPreviewFile"
          >
            下载到本地
          </el-button>
        </div>
      </div>
    </el-dialog>

    <CodePreviewDialog
      v-model="textPreviewOpen"
      :file="textPreviewFile"
      :loading="textPreviewLoading"
      :error="textPreviewError"
    />

    <el-dialog
      v-model="moveVisible"
      :title="moveNode ? `移动「${moveNode.name}」` : '移动到'"
      width="420px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
      @closed="resetMove"
    >
      <p class="workspace__move-tip">选择目标文件夹：</p>
      <div class="workspace__move-list" role="listbox">
        <div
          v-for="option in moveTargets"
          :key="option.id ?? 'root'"
          class="workspace__move-item"
          :class="{ 'workspace__move-item--active': moveTargetId === option.id }"
          :style="{ paddingLeft: `${12 + option.depth * 16}px` }"
          role="option"
          :aria-selected="moveTargetId === option.id"
          @click="!moving && (moveTargetId = option.id)"
        >
          <el-icon class="workspace__move-icon">
            <FolderOpened v-if="option.id === null" />
            <Folder v-else />
          </el-icon>
          <span class="workspace__move-name">{{ option.name }}</span>
          <span v-if="option.current" class="workspace__move-current">当前位置</span>
          <el-icon v-if="moveTargetId === option.id" class="workspace__move-check"><Check /></el-icon>
        </div>
      </div>
      <template #footer>
        <el-button :disabled="moving" @click="moveVisible = false">取消</el-button>
        <el-button type="primary" :loading="moving" @click="confirmMove">移动到这里</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.workspace {
  display: flex;
  height: 100%;
  min-height: 0;
  background: var(--ah-color-bg);
}

.workspace__tree {
  display: flex;
  flex: 0 0 auto;
  flex-direction: column;
  width: 240px;
  min-height: 0;
  background: var(--ah-color-bg-elevated);
  border-right: 1px solid var(--ah-color-border);
}

.workspace__tree-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: var(--ah-space-3) var(--ah-space-3) var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
}

.workspace__tree-body {
  flex: 1 1 auto;
  overflow-y: auto;
  padding: 0 var(--ah-space-2) var(--ah-space-4);
}

.workspace__tree-item {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  width: 100%;
  height: 30px;
  padding: 0 var(--ah-space-2);
  border: none;
  border-radius: var(--ah-radius-sm);
  background: transparent;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  text-align: left;
  cursor: pointer;
  user-select: none;
  transition:
    background-color var(--ah-duration-fast) var(--ah-ease),
    color var(--ah-duration-fast) var(--ah-ease);
}

.workspace__tree-item:hover {
  background: var(--ah-color-hover);
  color: var(--ah-color-text);
}

.workspace__tree-item--active {
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
  font-weight: 600;
}

.workspace__tree-item:focus-visible {
  outline: 2px solid var(--ah-color-brand);
  outline-offset: -2px;
}

.workspace__tree-caret {
  display: flex;
  flex: 0 0 14px;
  align-items: center;
  justify-content: center;
  width: 14px;
  height: 14px;
  color: var(--ah-color-text-muted);
}

.workspace__tree-caret .el-icon {
  font-size: 11px;
  transition: transform var(--ah-duration-fast) var(--ah-ease);
}

.workspace__tree-caret .el-icon.is-open {
  transform: rotate(90deg);
}

.workspace__tree-caret--empty {
  visibility: hidden;
}

.workspace__tree-icon {
  flex: 0 0 auto;
  color: var(--ah-color-brand);
}

.workspace__tree-name {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.workspace__tree-hint {
  padding: var(--ah-space-2) var(--ah-space-3);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.workspace__main {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  container-type: inline-size;
}

.workspace__head {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-3);
  padding: var(--ah-space-3) var(--ah-space-5);
  border-bottom: 1px solid var(--ah-color-border);
  background: var(--ah-color-bg-elevated);
}

.workspace__crumb {
  display: flex;
  align-items: center;
  gap: 2px;
  min-width: 0;
  overflow: hidden;
}

.workspace__crumb-item {
  padding: 2px 6px;
  border: none;
  border-radius: var(--ah-radius-sm);
  background: transparent;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  white-space: nowrap;
  cursor: pointer;
}

.workspace__crumb-item:hover {
  color: var(--ah-color-brand);
  background: var(--ah-color-hover);
}

.workspace__crumb-sep {
  color: var(--ah-color-text-muted);
}

.workspace__actions {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.workspace__body {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}

.workspace__alert {
  margin: var(--ah-space-3) var(--ah-space-5) 0;
}

.workspace__hint {
  padding: var(--ah-space-4) var(--ah-space-5);
  color: var(--ah-color-text-muted);
  font-size: var(--ah-font-size-sm);
}

.workspace__empty {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--ah-space-2);
  padding: var(--ah-space-12) var(--ah-space-5);
  color: var(--ah-color-text-muted);
  text-align: center;
}

.workspace__empty-sub {
  font-size: var(--ah-font-size-xs);
}

.workspace__list-head,
.workspace__row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 158px 104px 92px 104px;
  align-items: center;
  column-gap: var(--ah-space-4);
  padding: 0 var(--ah-space-5);
}

.workspace__list-head {
  flex: 0 0 auto;
  height: 34px;
  border-bottom: 1px solid var(--ah-color-border);
  background: var(--ah-color-card-muted);
  color: var(--ah-color-text-muted);
  font-size: var(--ah-font-size-xs);
  font-weight: 600;
  letter-spacing: 0.02em;
  user-select: none;
}

.workspace__list-scroll {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
}

.workspace__list {
  margin: 0;
  padding: var(--ah-space-1) 0 var(--ah-space-6);
  list-style: none;
}

.workspace__row {
  height: 36px;
  border-left: 2px solid transparent;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  cursor: default;
  transition:
    background-color var(--ah-duration-fast) var(--ah-ease),
    color var(--ah-duration-fast) var(--ah-ease);
}

.workspace__row:hover {
  background: var(--ah-color-hover);
  color: var(--ah-color-text);
}

.workspace__row--folder {
  cursor: pointer;
}

.workspace__row--selected,
.workspace__row--selected:hover {
  border-left-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-text);
}

.workspace__row:focus-visible {
  outline: 2px solid var(--ah-color-brand);
  outline-offset: -2px;
}

.workspace__col {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.workspace__col--name {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.workspace__col--time {
  color: var(--ah-color-text-muted);
  font-variant-numeric: tabular-nums;
}

.workspace__col--type {
  color: var(--ah-color-text-muted);
}

.workspace__col--size {
  color: var(--ah-color-text-muted);
  font-variant-numeric: tabular-nums;
  text-align: right;
}

.workspace__col--actions {
  display: flex;
  justify-content: flex-end;
}

.workspace__row-icon {
  flex: 0 0 auto;
  color: var(--ah-color-text-muted);
}

.workspace__row--folder .workspace__row-icon {
  color: var(--ah-color-brand);
}

.workspace__row-name {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.workspace__row-actions {
  gap: 0;
  opacity: 0;
  pointer-events: none;
  transition: opacity var(--ah-duration-fast) var(--ah-ease);
}

.workspace__row:hover .workspace__row-actions,
.workspace__row--selected .workspace__row-actions,
.workspace__row:focus-within .workspace__row-actions {
  opacity: 1;
  pointer-events: auto;
}

.workspace__row-actions :deep(.el-button) {
  margin-left: 0;
  padding: 4px;
}

/* 容器较窄时逐级收起次要列，保证文件名与操作始终可见 */
@container (max-width: 720px) {
  .workspace__list-head,
  .workspace__row {
    grid-template-columns: minmax(0, 1fr) 132px 92px;
  }

  .workspace__col--type,
  .workspace__col--size {
    display: none;
  }
}

@container (max-width: 440px) {
  .workspace__list-head,
  .workspace__row {
    grid-template-columns: minmax(0, 1fr) 84px;
  }

  .workspace__col--time {
    display: none;
  }
}

.workspace__preview {
  min-height: 220px;
  max-height: 70vh;
  overflow: auto;
}

.workspace__move-tip {
  margin: 0 0 var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.workspace__move-list {
  max-height: 320px;
  overflow-y: auto;
  padding: var(--ah-space-1);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card-muted);
}

.workspace__move-item {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  height: 32px;
  padding-right: var(--ah-space-3);
  border-radius: var(--ah-radius-sm);
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
  user-select: none;
  transition:
    background-color var(--ah-duration-fast) var(--ah-ease),
    color var(--ah-duration-fast) var(--ah-ease);
}

.workspace__move-item:hover {
  background: var(--ah-color-hover);
  color: var(--ah-color-text);
}

.workspace__move-item--active {
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
  font-weight: 600;
}

.workspace__move-icon {
  flex: 0 0 auto;
  color: var(--ah-color-brand);
}

.workspace__move-name {
  flex: 1 1 auto;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.workspace__move-current {
  flex: 0 0 auto;
  font-size: var(--ah-font-size-xs);
  font-weight: 400;
  color: var(--ah-color-text-muted);
}

.workspace__move-check {
  flex: 0 0 auto;
  color: var(--ah-color-brand);
}

.workspace__preview-image {
  display: block;
  max-width: 100%;
  margin: 0 auto;
  border-radius: var(--ah-radius-md);
}

.workspace__preview-frame {
  width: 100%;
  height: 66vh;
  border: none;
}

.workspace__preview-text {
  margin: 0;
  padding: var(--ah-space-3);
  font-family: var(--ah-font-mono);
  font-size: var(--ah-font-size-sm);
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--ah-code-fg);
  background: var(--ah-code-bg);
  border-radius: var(--ah-radius-md);
}

.workspace__preview-fallback {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--ah-space-3);
  padding: var(--ah-space-10) 0;
  color: var(--ah-color-text-secondary);
}
</style>
