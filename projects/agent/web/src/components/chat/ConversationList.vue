<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { Fold, MoreFilled, Plus, Search, Sort, Star, Top } from '@element-plus/icons-vue'
import * as conversationApi from '@/api/modules/conversations'
import { fetchWorkspaceTree, type WorkspaceNode } from '@/api/modules/workspace'
import type { Conversation, ConversationSort } from '@/types/domain'
import { formatRelative } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'

const props = defineProps<{ activeId?: string | null }>()
const emit = defineEmits<{
  select: [id: string]
  removed: [id: string]
  collapse: []
}>()

const PAGE_SIZE = 20
/** 固定行高，虚拟滚动按此步长换算可视窗口；K-4 增加了标签行 */
const ITEM_HEIGHT = 68
const OVERSCAN = 6

const { run, isLoading } = useActionLoading('conversation-list')

const items = ref<Conversation[]>([])
const keyword = ref('')
const sort = ref<ConversationSort>('recent')
const nextCursor = ref<string | null>(null)
const hasMore = ref(false)
const loading = ref(false)
const loadingMore = ref(false)
const creating = ref(false)
const errorMessage = ref('')
/** K-4：切换归档箱视图 */
const showArchived = ref(false)
/** K-4：批量管理模式 */
const batchMode = ref(false)
const selectedIds = ref<string[]>([])
const batchBusy = ref(false)

const scrollerRef = ref<HTMLElement | null>(null)
const scrollTop = ref(0)
const viewportHeight = ref(480)
let resizeObserver: ResizeObserver | undefined

// 只采纳最后一次请求的结果，避免搜索输入导致的乱序覆盖
let requestSeq = 0
let searchTimer: number | undefined

const filteredEmptyText = computed(() => {
  if (keyword.value.trim()) {
    return '没有匹配的会话'
  }
  return showArchived.value ? '归档箱为空' : '还没有会话，点击右上角新建'
})

const totalHeight = computed(() => items.value.length * ITEM_HEIGHT)

/** 只渲染可视窗口 + 上下缓冲区的行，长列表滚动时保持 DOM 数量稳定 */
const visibleRows = computed(() => {
  if (!items.value.length) {
    return []
  }
  const start = Math.max(0, Math.floor(scrollTop.value / ITEM_HEIGHT) - OVERSCAN)
  const end = Math.min(
    items.value.length,
    Math.ceil((scrollTop.value + viewportHeight.value) / ITEM_HEIGHT) + OVERSCAN,
  )
  const rows: { item: Conversation; top: number }[] = []
  for (let index = start; index < end; index++) {
    rows.push({ item: items.value[index], top: index * ITEM_HEIGHT })
  }
  return rows
})

function handleScroll(): void {
  scrollTop.value = scrollerRef.value?.scrollTop ?? 0
}

function measure(): void {
  const height = scrollerRef.value?.clientHeight
  if (height && height > 0) {
    viewportHeight.value = height
  }
}

function resetScroll(): void {
  scrollTop.value = 0
  if (scrollerRef.value) {
    scrollerRef.value.scrollTop = 0
  }
}

const sortLabels: Record<ConversationSort, string> = {
  recent: '最近活跃',
  messages: '消息数量',
  created: '创建时间',
}

/* ---------- K-4 归档与批量管理 ---------- */

const allSelected = computed(
  () => items.value.length > 0 && selectedIds.value.length === items.value.length,
)

function toggleArchivedView(): void {
  showArchived.value = !showArchived.value
  batchMode.value = false
  selectedIds.value = []
  void load(true)
}

function toggleBatchMode(): void {
  batchMode.value = !batchMode.value
  selectedIds.value = []
}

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

function handleRowClick(item: Conversation): void {
  if (batchMode.value) {
    toggleSelect(item.id, !isSelected(item.id))
    return
  }
  emit('select', item.id)
}

/** 从当前视图移除已操作的行，并同步父组件当前激活会话 */
function dropRows(ids: string[]): void {
  const chosen = new Set(ids)
  items.value = items.value.filter((item) => !chosen.has(item.id))
  if (props.activeId && chosen.has(props.activeId)) {
    emit('removed', props.activeId)
  }
}

/** 统一解析用户输入的标签串，兼容中英文逗号 */
function parseTagInput(raw: string): string[] {
  return [...new Set(raw.split(/[,，]/).map((tag) => tag.trim()).filter(Boolean))]
}

function validateTags(tags: string[]): boolean {
  if (!tags.length) {
    ElMessage.warning('请输入至少一个标签')
    return false
  }
  if (tags.length > 5) {
    ElMessage.warning('标签最多 5 个')
    return false
  }
  if (tags.some((tag) => tag.length > 12)) {
    ElMessage.warning('单个标签不能超过 12 个字符')
    return false
  }
  return true
}

async function runBatch(action: 'archive' | 'unarchive' | 'delete'): Promise<void> {
  if (!selectedIds.value.length || batchBusy.value) {
    return
  }
  const ids = [...selectedIds.value]
  if (action === 'delete') {
    try {
      await ElMessageBox.confirm(`确认删除选中的 ${ids.length} 个会话？删除后不可恢复。`, '批量删除', {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消',
      })
    } catch {
      return
    }
  }
  batchBusy.value = true
  try {
    const count = await conversationApi.batchConversations({ action, ids })
    const text =
      action === 'delete' ? `已删除 ${count} 个会话`
        : action === 'archive' ? `已归档 ${count} 个会话`
          : `已取消归档 ${count} 个会话`
    ElMessage.success(text)
    dropRows(ids)
    selectedIds.value = []
    if (!items.value.length && hasMore.value) {
      await load(false)
    }
  } catch (error) {
    showApiError(error, '批量操作失败')
  } finally {
    batchBusy.value = false
  }
}

async function batchTag(): Promise<void> {
  if (!selectedIds.value.length || batchBusy.value) {
    return
  }
  let raw = ''
  try {
    const result = (await ElMessageBox.prompt(
      '多个标签用逗号分隔，最多 5 个，单个不超过 12 个字符',
      `为 ${selectedIds.value.length} 个会话打标签`,
      {
        inputPlaceholder: '例如：项目A,重点',
        confirmButtonText: '保存',
        cancelButtonText: '取消',
      },
    )) as { value?: string }
    raw = result.value ?? ''
  } catch {
    return
  }
  const tags = parseTagInput(raw)
  if (!validateTags(tags)) {
    return
  }
  const ids = [...selectedIds.value]
  batchBusy.value = true
  try {
    const count = await conversationApi.batchConversations({ action: 'tag', ids, tags })
    const chosen = new Set(ids)
    items.value = items.value.map((item) =>
      chosen.has(item.id) ? { ...item, tags } : item,
    )
    selectedIds.value = []
    ElMessage.success(`已为 ${count} 个会话设置标签`)
  } catch (error) {
    showApiError(error, '打标签失败')
  } finally {
    batchBusy.value = false
  }
}

async function handleSetTags(item: Conversation): Promise<void> {
  let raw = ''
  try {
    const result = (await ElMessageBox.prompt(
      '多个标签用逗号分隔，最多 5 个，单个不超过 12 个字符；留空表示清除标签',
      '设置标签',
      {
        inputValue: item.tags.join(','),
        inputPlaceholder: '例如：项目A,重点',
        confirmButtonText: '保存',
        cancelButtonText: '取消',
      },
    )) as { value?: string }
    raw = result.value ?? ''
  } catch {
    return
  }
  const tags = parseTagInput(raw)
  if (tags.length && !validateTags(tags)) {
    return
  }
  try {
    const updated = await conversationApi.updateConversation(item.id, { tags })
    item.tags = updated.tags
    ElMessage.success(tags.length ? '标签已保存' : '已清除标签')
  } catch (error) {
    showApiError(error, '标签保存失败')
  }
}

async function handleToggleArchive(item: Conversation): Promise<void> {
  try {
    const updated = await conversationApi.updateConversation(item.id, {
      archived: !item.archived,
    })
    ElMessage.success(updated.archived ? '会话已归档' : '会话已取消归档')
    dropRows([item.id])
    if (!items.value.length && hasMore.value) {
      await load(false)
    }
  } catch (error) {
    showApiError(error, '操作失败')
  }
}

function sortItems(): void {
  items.value.sort((a, b) => {
    if (a.pinned !== b.pinned) {
      return a.pinned ? -1 : 1
    }
    if (sort.value === 'created') {
      return b.createdAt - a.createdAt
    }
    return (b.lastMessageAt ?? b.createdAt) - (a.lastMessageAt ?? a.createdAt)
  })
}

async function load(reset = true): Promise<void> {
  const seq = ++requestSeq
  if (reset) {
    loading.value = true
    nextCursor.value = null
  } else {
    loadingMore.value = true
  }
  errorMessage.value = ''

  try {
    const page = await conversationApi.listConversations({
      keyword: keyword.value.trim() || undefined,
      sort: sort.value,
      archived: showArchived.value || undefined,
      limit: PAGE_SIZE,
      cursor: reset ? undefined : (nextCursor.value ?? undefined),
    })
    if (seq !== requestSeq) {
      return
    }
    const incoming = page.items ?? []
    items.value = reset ? incoming : [...items.value, ...incoming]
    nextCursor.value = page.nextCursor ?? null
    hasMore.value = Boolean(page.hasMore && page.nextCursor)
    if (reset) {
      resetScroll()
    }
    await nextTick()
    measure()
  } catch (error) {
    if (seq !== requestSeq) {
      return
    }
    errorMessage.value = apiErrorMessage(error, '会话列表加载失败')
  } finally {
    if (seq === requestSeq) {
      loading.value = false
      loadingMore.value = false
    }
  }
}

function scheduleSearch(): void {
  window.clearTimeout(searchTimer)
  searchTimer = window.setTimeout(() => {
    void load(true)
  }, 300)
}

watch(keyword, scheduleSearch)

/** 切换排序需丢弃旧游标，重新从第一页拉取 */
function handleSortChange(command: string): void {
  if ((command !== 'recent' && command !== 'created') || command === sort.value) {
    return
  }
  sort.value = command
  void load(true)
}

onMounted(() => {
  void load(true)
})

/** 滚动容器随加载状态挂载/卸载，观察其尺寸以校正可视窗口高度 */
watch(scrollerRef, (el) => {
  resizeObserver?.disconnect()
  resizeObserver = undefined
  if (el && typeof ResizeObserver !== 'undefined') {
    resizeObserver = new ResizeObserver(() => measure())
    resizeObserver.observe(el)
    measure()
  }
})

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  window.clearTimeout(searchTimer)
})

/* ---------- 新建会话：选择绑定的工作空间目录 ---------- */

const createOpen = ref(false)
const createWorkspaceId = ref('')
const workspaceNodes = ref<WorkspaceNode[]>([])
const workspaceLoading = ref(false)
const workspaceError = ref('')

interface FolderOption {
  value: string
  label: string
  children?: FolderOption[]
}

/** 扁平节点按 parentId 组装成目录树，只保留文件夹 */
const workspaceOptions = computed<FolderOption[]>(() => {
  const folders = workspaceNodes.value.filter((node) => node.nodeType === 'folder')
  const map = new Map<string, FolderOption>()
  folders.forEach((node) => map.set(node.id, { value: node.id, label: node.name }))
  const roots: FolderOption[] = []
  folders.forEach((node) => {
    const option = map.get(node.id)
    if (!option) {
      return
    }
    const parent = node.parentId ? map.get(node.parentId) : undefined
    if (parent) {
      parent.children = [...(parent.children ?? []), option]
    } else {
      roots.push(option)
    }
  })
  const sortTree = (list: FolderOption[]): void => {
    list.sort((a, b) => a.label.localeCompare(b.label, 'zh-CN'))
    list.forEach((item) => {
      if (item.children) {
        sortTree(item.children)
      }
    })
  }
  sortTree(roots)
  return roots
})

async function loadWorkspaceTree(): Promise<void> {
  workspaceLoading.value = true
  workspaceError.value = ''
  try {
    workspaceNodes.value = await fetchWorkspaceTree()
  } catch (error) {
    workspaceError.value = apiErrorMessage(error, '工作空间目录加载失败')
  } finally {
    workspaceLoading.value = false
  }
}

/** 点击「+」先选择工作空间，再创建会话 */
async function openCreateDialog(): Promise<void> {
  if (creating.value) {
    return
  }
  createWorkspaceId.value = ''
  createOpen.value = true
  await loadWorkspaceTree()
}

async function confirmCreate(): Promise<void> {
  if (creating.value) {
    return
  }
  creating.value = true
  try {
    const created = await conversationApi.createConversation({
      workspaceNodeId: createWorkspaceId.value || undefined,
    })
    items.value = [created, ...items.value]
    sortItems()
    createOpen.value = false
    emit('select', created.id)
  } catch (error) {
    showApiError(error, '新建会话失败')
  } finally {
    creating.value = false
  }
}

async function handleRename(item: Conversation): Promise<void> {
  try {
    const result = (await ElMessageBox.prompt('请输入新的会话标题', '重命名会话', {
      inputValue: item.title,
      inputPlaceholder: '1-200 个字符',
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputValidator: (value: string) => {
        const title = value?.trim() ?? ''
        if (!title) {
          return '标题不能为空'
        }
        return title.length > 200 ? '标题不能超过 200 个字符' : true
      },
    })) as { value?: string }
    const title = result.value?.trim()
    if (!title || title === item.title) {
      return
    }
    const updated = await conversationApi.updateConversation(item.id, { title })
    item.title = updated.title
  } catch (error) {
    if (error === 'cancel' || error === 'close') {
      return
    }
    showApiError(error, '重命名失败')
  }
}

async function handleTogglePin(item: Conversation): Promise<void> {
  try {
    const updated = await conversationApi.updateConversation(item.id, { pinned: !item.pinned })
    item.pinned = updated.pinned
    sortItems()
    ElMessage.success(updated.pinned ? '已置顶' : '已取消置顶')
  } catch (error) {
    showApiError(error, '操作失败')
  }
}

async function handleDelete(item: Conversation): Promise<void> {
  try {
    await ElMessageBox.confirm(`删除后不可恢复，确认删除「${item.title}」？`, '删除会话', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await conversationApi.deleteConversation(item.id)
    items.value = items.value.filter((current) => current.id !== item.id)
    ElMessage.success('会话已删除')
    emit('removed', item.id)
    // 删除后列表可能只剩空页，补一页保证“加载更多”入口仍在
    if (!items.value.length && hasMore.value) {
      await load(false)
    }
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

function handleCommand(command: string, item: Conversation): void {
  if (command === 'rename') {
    void handleRename(item)
  } else if (command === 'pin') {
    void handleTogglePin(item)
  } else if (command === 'tags') {
    void handleSetTags(item)
  } else if (command === 'archive') {
    void handleToggleArchive(item)
  } else if (command === 'delete') {
    void handleDelete(item)
  }
}

/** 供父组件在消息落库后刷新计数与排序 */
async function refresh(): Promise<void> {
  await load(true)
}

defineExpose({ refresh, create: openCreateDialog })
</script>

<template>
  <div class="conv-shell">
    <!-- 窄屏下会话列表浮层展开，点击遮罩收起 -->
    <div class="conv-shell__backdrop" @click="emit('collapse')"></div>
    <aside class="conv-list">
    <header class="conv-list__header">
      <div class="conv-list__title">
        <span class="conv-list__title-text">会话</span>
        <span class="conv-list__title-actions">
          <el-button
            :icon="Fold"
            size="small"
            circle
            text
            title="收起会话列表"
            @click="emit('collapse')"
          />
          <el-button
            :icon="Plus"
            size="small"
            circle
            :loading="creating"
            title="新建会话"
            @click="openCreateDialog"
          />
        </span>
      </div>
      <el-input
        v-model="keyword"
        :prefix-icon="Search"
        size="small"
        clearable
        maxlength="50"
        placeholder="搜索会话标题"
      />
      <div class="conv-list__tools">
        <button
          type="button"
          class="conv-list__chip"
          :class="{ 'conv-list__chip--on': showArchived }"
          @click="toggleArchivedView"
        >
          {{ showArchived ? '返回会话' : '归档箱' }}
        </button>
        <button
          type="button"
          class="conv-list__chip"
          :class="{ 'conv-list__chip--on': batchMode }"
          @click="toggleBatchMode"
        >
          {{ batchMode ? '退出批量' : '批量管理' }}
        </button>
      </div>
      <el-dropdown trigger="click" @command="handleSortChange">
        <button type="button" class="conv-list__sort" title="切换排序">
          <el-icon><Sort /></el-icon>
          {{ sortLabels[sort] }}
          <span class="conv-list__sort-caret">▾</span>
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item command="recent">
              <span class="conv-list__sort-item" :class="{ 'conv-list__sort-item--on': sort === 'recent' }">
                最近活跃
              </span>
            </el-dropdown-item>
            <el-dropdown-item command="created">
              <span class="conv-list__sort-item" :class="{ 'conv-list__sort-item--on': sort === 'created' }">
                创建时间
              </span>
            </el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </header>

    <div class="conv-list__body">
      <el-alert v-if="errorMessage" type="error" :closable="false" show-icon class="conv-list__error">
        <div class="conv-list__error-body">
          <span>{{ errorMessage }}</span>
          <el-button link type="primary" size="small" :loading="isLoading('reload')" @click="run('reload', () => load(true))">重试</el-button>
        </div>
      </el-alert>

      <p v-if="loading" class="conv-list__hint">加载中…</p>
      <p v-else-if="!items.length && !errorMessage" class="conv-list__hint">
        {{ filteredEmptyText }}
      </p>

      <div v-else ref="scrollerRef" class="conv-list__scroller" @scroll.passive="handleScroll">
        <ul class="conv-list__viewport" :style="{ height: `${totalHeight}px` }">
          <li
            v-for="row in visibleRows"
            :key="row.item.id"
            class="conv-list__item"
            :class="{
              'conv-list__item--active': row.item.id === props.activeId,
              'conv-list__item--selected': batchMode && isSelected(row.item.id),
            }"
            :style="{ transform: `translateY(${row.top}px)` }"
            @click="handleRowClick(row.item)"
          >
            <el-checkbox
              v-if="batchMode"
              class="conv-list__check"
              :model-value="isSelected(row.item.id)"
              @click.stop
              @change="toggleSelect(row.item.id, $event as boolean)"
            />
            <div class="conv-list__item-main">
              <div class="conv-list__item-title">
                <el-icon v-if="row.item.pinned" class="conv-list__pin"><Star /></el-icon>
                <span class="conv-list__item-text">{{ row.item.title }}</span>
              </div>
              <div class="conv-list__item-sub">
                <span class="conv-list__item-time">
                  {{ formatRelative(row.item.lastMessageAt ?? row.item.createdAt) }}
                </span>
                <span v-for="tag in row.item.tags" :key="tag" class="conv-list__tag">
                  {{ tag }}
                </span>
              </div>
            </div>

            <el-dropdown
              v-if="!batchMode"
              trigger="click"
              @command="handleCommand($event, row.item)"
            >
              <span class="conv-list__more" title="更多操作" @click.stop>
                <el-icon><MoreFilled /></el-icon>
              </span>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="rename">重命名</el-dropdown-item>
                  <el-dropdown-item command="pin">
                    {{ row.item.pinned ? '取消置顶' : '置顶' }}
                  </el-dropdown-item>
                  <el-dropdown-item command="tags">设置标签</el-dropdown-item>
                  <el-dropdown-item command="archive">
                    {{ row.item.archived ? '取消归档' : '归档' }}
                  </el-dropdown-item>
                  <el-dropdown-item command="delete" divided>删除</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </li>
        </ul>

        <el-button
          v-if="hasMore"
          class="conv-list__more-btn"
          link
          type="primary"
          size="small"
          :loading="loadingMore"
          @click="load(false)"
        >
          加载更多
        </el-button>
      </div>
    </div>

    <footer class="conv-list__footer" :class="{ 'conv-list__footer--batch': batchMode }">
      <template v-if="batchMode">
        <el-checkbox
          :model-value="allSelected"
          :disabled="!items.length"
          @change="toggleSelectAll($event as boolean)"
        >
          全选
        </el-checkbox>
        <span class="conv-list__footer-spacer" />
        <el-button
          size="small"
          :loading="isLoading('batch-archive')"
          :disabled="!selectedIds.length || batchBusy"
          @click="run('batch-archive', () => runBatch(showArchived ? 'unarchive' : 'archive'))"
        >
          {{ showArchived ? '取消归档' : '归档' }}<template v-if="selectedIds.length"> ({{ selectedIds.length }})</template>
        </el-button>
        <el-button
          size="small"
          :loading="isLoading('batch-tag')"
          :disabled="!selectedIds.length || batchBusy"
          @click="run('batch-tag', batchTag)"
        >
          标签
        </el-button>
        <el-button
          size="small"
          type="danger"
          plain
          :loading="isLoading('batch-delete')"
          :disabled="!selectedIds.length || batchBusy"
          @click="run('batch-delete', () => runBatch('delete'))"
        >
          删除
        </el-button>
      </template>
      <template v-else>
        <el-icon><Top /></el-icon>
        <span>{{ showArchived ? '归档会话默认不展示在主列表' : '置顶会话优先展示' }}</span>
      </template>
    </footer>

    <el-dialog
      v-model="createOpen"
      title="新建对话"
      width="420px"
      append-to-body
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <div class="conv-list__create">
        <p class="conv-list__create-label">选择工作空间目录</p>
        <el-tree-select
          v-model="createWorkspaceId"
          :data="workspaceOptions"
          :loading="workspaceLoading"
          :disabled="creating"
          :empty-text="workspaceError || '暂无目录，可先在工作空间页创建'"
          check-strictly
          clearable
          :render-after-expand="false"
          placeholder="不绑定（仅问答，不读写文件）"
          class="conv-list__create-tree"
        />
        <p class="conv-list__create-hint">
          绑定后，智能体可在该目录内读取文件；新建、修改、删除文件会先弹出审批，由你确认后执行。
        </p>
      </div>
      <template #footer>
        <el-button :disabled="creating" @click="createOpen = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="confirmCreate">创建</el-button>
      </template>
    </el-dialog>
    </aside>
  </div>
</template>

<style scoped>
.conv-shell {
  display: flex;
  flex: 0 0 auto;
  min-height: 0;
}

.conv-shell__backdrop {
  display: none;
}

.conv-list {
  display: flex;
  flex: 0 0 auto;
  flex-direction: column;
  width: clamp(200px, 22vw, 272px);
  min-height: 0;
  background: var(--ah-color-bg-elevated);
  border-right: 1px solid var(--ah-color-border);
}

.conv-list__header {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-3);
  border-bottom: 1px solid var(--ah-color-border);
}

.conv-list__title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
}

.conv-list__title-actions {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}

.conv-list__body {
  flex: 1 1 auto;
  display: flex;
  flex-direction: column;
  min-height: 0;
  padding: var(--ah-space-2) var(--ah-space-2) 0;
}

.conv-list__scroller {
  flex: 1 1 auto;
  min-height: 0;
  padding-bottom: var(--ah-space-3);
  overflow-y: auto;
}

.conv-list__viewport {
  position: relative;
  margin: 0;
  padding: 0;
  list-style: none;
}

.conv-list__tools {
  display: flex;
  gap: var(--ah-space-1);
}

.conv-list__chip {
  padding: 2px 9px;
  border: 1px solid var(--ah-color-border);
  border-radius: 999px;
  background: transparent;
  color: var(--ah-color-text-secondary);
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  cursor: pointer;
}

.conv-list__chip--on,
.conv-list__chip:hover {
  border-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
}

.conv-list__sort {
  display: inline-flex;
  align-items: center;
  align-self: flex-start;
  gap: var(--ah-space-1);
  padding: 0;
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: none;
  cursor: pointer;
}

.conv-list__sort:hover {
  color: var(--ah-color-brand);
}

.conv-list__sort-caret {
  font-size: 10px;
  line-height: 1;
}

.conv-list__sort-item--on {
  color: var(--ah-color-brand);
  font-weight: 600;
}

.conv-list__error {
  margin-bottom: var(--ah-space-2);
}

.conv-list__error-body {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.conv-list__hint {
  padding: var(--ah-space-4) var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.conv-list__item {
  position: absolute;
  top: 0;
  right: 0;
  left: 0;
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  box-sizing: border-box;
  height: 66px;
  margin-bottom: 2px;
  padding: var(--ah-space-2);
  overflow: hidden;
  border-radius: var(--ah-radius-md);
  cursor: pointer;
  transition: background 0.15s ease;
  will-change: transform;
}

.conv-list__item--selected {
  background: var(--ah-color-brand-soft);
}

.conv-list__check {
  flex: 0 0 auto;
  margin-right: -2px;
}

.conv-list__item-sub {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  margin-top: 3px;
  overflow: hidden;
  white-space: nowrap;
}

.conv-list__tag {
  flex: 0 0 auto;
  max-width: 84px;
  overflow: hidden;
  padding: 0 6px;
  border-radius: 999px;
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
  font-size: 10px;
  line-height: 16px;
  text-overflow: ellipsis;
}

.conv-list__item:hover {
  background: var(--ah-color-brand-soft);
}

.conv-list__item--active {
  background: var(--ah-color-brand-soft);
}

.conv-list__item-main {
  flex: 1 1 auto;
  min-width: 0;
}

.conv-list__item-title {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  min-width: 0;
}

.conv-list__pin {
  flex: 0 0 auto;
  color: var(--ah-color-warning);
}

.conv-list__item-text {
  overflow: hidden;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.conv-list__item--active .conv-list__item-text {
  font-weight: 600;
  color: var(--ah-color-brand);
}

.conv-list__item-time {
  flex: 0 0 auto;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.conv-list__more {
  display: inline-flex;
  flex: 0 0 auto;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  color: var(--ah-color-text-secondary);
  border-radius: var(--ah-radius-sm);
  opacity: 0;
  transition: opacity 0.15s ease;
}

.conv-list__item:hover .conv-list__more,
.conv-list__more:focus-visible {
  opacity: 1;
}

.conv-list__more-btn {
  margin-top: var(--ah-space-2);
}

.conv-list__footer {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  padding: var(--ah-space-2) var(--ah-space-3);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  border-top: 1px solid var(--ah-color-border);
}

.conv-list__footer--batch {
  flex-wrap: wrap;
  row-gap: var(--ah-space-1);
}

.conv-list__footer-spacer {
  flex: 1 1 auto;
}

.conv-list__create {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.conv-list__create-label {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text);
}

.conv-list__create-tree {
  width: 100%;
}

.conv-list__create-hint {
  margin: 0;
  font-size: var(--ah-font-size-xs);
  line-height: 1.6;
  color: var(--ah-color-text-secondary);
}

/* 窄屏：会话列表改为浮层抽屉，遮罩点击即收起 */
@media (max-width: 768px) {
  .conv-shell {
    position: absolute;
    inset: 0;
    z-index: 40;
  }

  .conv-shell__backdrop {
    display: block;
    position: absolute;
    inset: 0;
    background: rgba(0, 0, 0, 0.45);
    animation: conv-backdrop-in var(--ah-duration-fast) var(--ah-ease);
  }

  .conv-list {
    position: relative;
    z-index: 1;
    width: min(84vw, 320px);
    box-shadow: var(--ah-shadow-lg, 0 8px 24px rgba(0, 0, 0, 0.28));
  }
}

@keyframes conv-backdrop-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}
</style>
