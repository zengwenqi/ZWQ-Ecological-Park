<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { Expand, Folder, Search, Share, Download, Back } from '@element-plus/icons-vue'
import * as conversationApi from '@/api/modules/conversations'
import { ApiError } from '@/api/errors'
import { listMessageVersions, sendFeedback, stopMessage, switchMessageVersion } from '@/api/modules/messages'
import * as shareApi from '@/api/modules/shares'
import type {
  ConversationShare,
  ShareSourceTrend,
  ShareSourceTrendSeries,
  ShareStats,
  ShareViewPage,
} from '@/api/modules/shares'
import { listModelOptions, type ModelOption } from '@/api/modules/models'
import { getChunkDetail, listKnowledgeBases } from '@/api/modules/knowledge'
import type { KnowledgeBase, KnowledgeChunkDetail } from '@/types/knowledge'
import ConversationList from '@/components/chat/ConversationList.vue'
import ToolTimeline from '@/components/chat/ToolTimeline.vue'
import ThinkingBlock from '@/components/chat/ThinkingBlock.vue'
import WorkspaceSidePanel from '@/components/chat/WorkspaceSidePanel.vue'
import MarkdownRenderer from '@/components/markdown/MarkdownRenderer.vue'
import { useActionLoading } from '@/composables/useActionLoading'
import { useAttachments, type PendingAttachment } from '@/composables/useAttachments'
import { useChatStream } from '@/composables/useChatStream'
import { isMobileViewport } from '@/composables/useIsMobile'
import { listWorkspaceChanges } from '@/api/modules/workspace'
import type {
  ChatMessage,
  ChatMode,
  Citation,
  Conversation,
  LocalImage,
  MessageStatus,
  MessageVersionBrief,
  WorkspaceChange,
} from '@/types/domain'
import type { SseDoneData, SseToolCallData, SseToolResultData, SseWorkflowNodeData, SseWorkspaceChangeData } from '@/types/sse'
import { listPublishedWorkflows } from '@/api/modules/workflow'
import type { Workflow } from '@/types/workflow'
import { dropChatSession, getChatSession, saveChatSession, type ChatSessionState } from '@/stores/chatSession'
import { useAuthStore } from '@/stores/auth'
import { useQuotaStore } from '@/stores/quota'
import { copyText } from '@/utils/clipboard'
import { ulid } from '@/utils/id'
import { formatDateTime, formatRelative } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'

const PAGE_SIZE = 20

/** L-1：单次最多渲染的消息条数，超出部分折叠为「显示更早」 */
const MESSAGE_WINDOW = 200

/** 供 AppLayout 的 keep-alive 缓存该页面，切换模块后返回不丢失草稿与进行中的生成 */
defineOptions({ name: 'ChatView' })

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const { run, isLoading } = useActionLoading('chat')

/** 最近打开的会话，从其它模块切回对话页时恢复，而不是回到空白新会话 */
const LAST_CHAT_BASE_KEY = 'agenthub.chat.lastConversationId'

/** 按账号隔离最近会话，避免切换账号后恢复到上一个账号的会话 */
function lastChatKey(): string {
  const userId = authStore.user?.id
  return userId ? `${LAST_CHAT_BASE_KEY}.${userId}` : LAST_CHAT_BASE_KEY
}

function readLastChatId(): string {
  return sessionStorage.getItem(lastChatKey()) ?? ''
}

function rememberLastChatId(id: string): void {
  sessionStorage.setItem(lastChatKey(), id)
}

function forgetLastChatId(): void {
  sessionStorage.removeItem(lastChatKey())
}

// 旧版本使用全局 key，切换账号会串号，进入对话页时清理一次
sessionStorage.removeItem(LAST_CHAT_BASE_KEY)

const { streaming: streamActive, start: startStream, abort: abortStream } = useChatStream()
const {
  items: attachmentItems,
  dragging: attachmentDragging,
  uploading: attachmentUploading,
  blocked: attachmentBlocked,
  readyIds: attachmentDocIds,
  addFiles: addAttachmentFiles,
  remove: removeAttachment,
  clear: clearAttachments,
  replace: replaceAttachments,
} = useAttachments()

const listRef = ref<InstanceType<typeof ConversationList> | null>(null)
/** 会话列表可完全收起，仅保留左上角展开按钮；状态记忆在本地。窄屏默认收起，避免遮挡对话区 */
const CONV_COLLAPSED_KEY = 'agenthub.chat.convCollapsed'
const convCollapsed = ref(
  isMobileViewport() || localStorage.getItem(CONV_COLLAPSED_KEY) === '1',
)

function toggleConvCollapsed(): void {
  convCollapsed.value = !convCollapsed.value
  localStorage.setItem(CONV_COLLAPSED_KEY, convCollapsed.value ? '1' : '0')
}
const conversation = ref<Conversation | null>(null)
const messages = ref<ChatMessage[]>([])
const loading = ref(false)
const loadingOlder = ref(false)
const stopping = ref(false)
const switchingId = ref('')
const errorMessage = ref('')
/** T-19：页面级错误态同样展示可复制的追踪号 */
const errorTraceId = ref('')
const loadFailed = computed(() => Boolean(errorMessage.value) && !conversation.value)
const draft = ref('')
/** 粘贴截图：只在本地预览展示，不随消息发送给模型 */
const MAX_IMAGES = 5
const MAX_IMAGE_BYTES = 5 * 1024 * 1024
const localImages = ref<LocalImage[]>([])
const imagePreviewOpen = ref(false)
const imagePreview = ref<LocalImage | null>(null)
/** T-03：当前会话路由模式，切换后立即持久化为会话默认值 */
const composeMode = ref<ChatMode>('auto')
const modeSaving = ref(false)
/** 首选模型：为空表示交给 auto 路由按内容挑选；非空表示强制使用该模型 */
const composeModelId = ref('')
const modelSaving = ref(false)

/** 对话内执行工作流：只加载已发布工作流，草稿不可选 */
const workflowDialogOpen = ref(false)
const workflowLoading = ref(false)
const workflowOptions = ref<Workflow[]>([])
const workflowSelectedId = ref('')
const workflowInputsText = ref('')
const workflowFilter = ref('')
const workflowFiltered = computed(() => {
  const keyword = workflowFilter.value.trim().toLowerCase()
  if (!keyword) {
    return workflowOptions.value
  }
  return workflowOptions.value.filter(
    (item) =>
      item.name.toLowerCase().includes(keyword) ||
      (item.description ?? '').toLowerCase().includes(keyword),
  )
})
const workflowSelected = computed(
  () => workflowOptions.value.find((item) => item.id === workflowSelectedId.value) ?? null,
)

/** 知识库范围：随消息下发，后端会写回会话 last_kb_ids；为空表示不启用知识库召回 */
const selectedKbIds = ref<string[]>([])
const kbDialogOpen = ref(false)
const kbLoading = ref(false)
const kbKeyword = ref('')
const kbOptions = ref<KnowledgeBase[]>([])
const kbDraftIds = ref<string[]>([])
const kbFiltered = computed(() => {
  const keyword = kbKeyword.value.trim().toLowerCase()
  if (!keyword) {
    return kbOptions.value
  }
  return kbOptions.value.filter(
    (item) =>
      item.name.toLowerCase().includes(keyword) ||
      (item.description ?? '').toLowerCase().includes(keyword),
  )
})
/** 输入区顶部展示已选知识库名称，列表未加载完成时先显示占位 */
const selectedKbs = computed(() =>
  selectedKbIds.value.map(
    (id) =>
      kbOptions.value.find((item) => item.id === id) ?? {
        id,
        name: '知识库',
        description: '',
        visibility: 'private' as const,
        kind: '',
        ownerId: '',
        ownerName: '',
        indexVersion: 0,
        status: 'active' as const,
        docCount: 0,
        chunkCount: 0,
        createdAt: 0,
        updatedAt: 0,
      },
  ),
)
const modelOptions = ref<ModelOption[]>([])
const modelOptionsLoading = ref(false)
/** 快速模式固定不检索知识库，已选知识库会被忽略，需要明确提示用户 */
const kbIgnoredInFast = computed(() => composeMode.value === 'fast' && selectedKbIds.value.length > 0)

const composerLabel = computed(() => {
  const picked = modelOptions.value.find((item) => item.id === composeModelId.value)
  return picked ? picked.name : '自动模型'
})
const modeOptions: Array<{ value: ChatMode; label: string; hint: string }> = [
  { value: 'auto', label: '自动', hint: '由系统判断快速或深度' },
  { value: 'fast', label: '快速', hint: '固定走快速路径' },
  { value: 'deep', label: '深度', hint: '固定走深度推理路径' },
]
const MODE_LABELS: Record<ChatMode, string> = { auto: '自动', fast: '快速', deep: '深度' }
const nextCursor = ref<string | null>(null)
const hasOlder = ref(false)
const scrollRef = ref<HTMLElement | null>(null)
/** L-1：额外向上展示的已加载消息条数，用于窗口渲染与搜索定位展开 */
const expandedOffset = ref(0)
const fileInputRef = ref<HTMLInputElement | null>(null)
const stallHint = ref(false)
const activeCitation = ref<{ message: ChatMessage; citation: Citation } | null>(null)
/** T-02：引用角标「查看原文」定位到的切片 */
const chunkDetail = ref<KnowledgeChunkDetail | null>(null)
const chunkDetailOpen = ref(false)
const chunkDetailLoading = ref(false)
const chunkDetailError = ref('')
const searchOpen = ref(false)
const searchKeyword = ref('')
const searchHits = ref<conversationApi.MessageSearchHit[]>([])
const searching = ref(false)
const searchError = ref('')
const highlightId = ref('')
let highlightTimer: number | undefined

const activeId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))

/** 进行中的流归属哪个会话；离开会话后继续后台生成，不因切换而被中断 */
const streamConversationId = ref('')
const streaming = computed(
  () => streamActive.value && streamConversationId.value === activeId.value,
)

/** 右侧工作空间看板：展示待确认的文件变更与会话目录文件 */
const workspacePanelOpen = ref(false)
const pendingChanges = ref<WorkspaceChange[]>([])
const changesLoading = ref(false)

/** L-1：渲染窗口起点，超出 MESSAGE_WINDOW 的历史默认折叠 */
const windowStart = computed(() =>
  Math.max(0, messages.value.length - MESSAGE_WINDOW - expandedOffset.value),
)
const hiddenCount = computed(() => windowStart.value)
const visibleMessages = computed(() => messages.value.slice(windowStart.value))

interface ChatTurn {
  id: string
  index: number
  preview: string
}

/** 以用户提问为一轮，生成右侧导航节点 */
const turns = computed<ChatTurn[]>(() => {
  const list: ChatTurn[] = []
  for (const message of messages.value) {
    if (message.role === 'user') {
      const text = message.content.trim().replace(/\s+/g, ' ')
      list.push({
        id: message.id,
        index: list.length + 1,
        preview: text ? text.slice(0, 60) : `第 ${list.length + 1} 轮`,
      })
    }
  }
  return list
})
const activeTurnId = ref('')
let scrollFrame = 0

/** 依据滚动位置高亮当前所在的问答轮次 */
function updateActiveTurn(): void {
  const container = scrollRef.value
  if (!container || !turns.value.length) {
    activeTurnId.value = ''
    return
  }
  const threshold = container.getBoundingClientRect().top + 72
  let current = turns.value[0]?.id ?? ''
  for (const turn of turns.value) {
    const element = document.getElementById(`msg-${turn.id}`)
    if (!element) {
      continue
    }
    if (element.getBoundingClientRect().top <= threshold) {
      current = turn.id
    } else {
      break
    }
  }
  activeTurnId.value = current
}

function handleScroll(): void {
  if (scrollFrame) {
    return
  }
  scrollFrame = window.requestAnimationFrame(() => {
    scrollFrame = 0
    updateActiveTurn()
  })
}

/** 点击导航点跳到对应问答；目标被消息窗口折叠时先展开 */
async function jumpToTurn(turn: ChatTurn): Promise<void> {
  const container = scrollRef.value
  if (!container) {
    return
  }
  let target = document.getElementById(`msg-${turn.id}`)
  if (!target) {
    expandedOffset.value = messages.value.length
    await nextTick()
    target = document.getElementById(`msg-${turn.id}`)
  }
  if (!target) {
    return
  }
  const top =
    target.getBoundingClientRect().top - container.getBoundingClientRect().top + container.scrollTop - 12
  container.scrollTo({ top, behavior: 'smooth' })
  activeTurnId.value = turn.id
}

/** 展开全部已加载的更早消息，避免一次性渲染过多节点时逐页展开 */
function showEarlier(): void {
  expandedOffset.value = messages.value.length
}

const quotaStore = useQuotaStore()
/** 额度快照由顶栏与对话页共享，对话页只负责在发送前后刷新 */
const quota = computed(() => quotaStore.snapshot)
const quotaExhausted = computed(() => Boolean(quota.value?.exhausted))
const canSend = computed(
  () =>
    Boolean(activeId.value) &&
    !streaming.value &&
    !attachmentUploading.value &&
    !attachmentBlocked.value &&
    !quotaExhausted.value &&
    draft.value.trim().length > 0,
)

/** 配额快照失败不阻塞对话，顶栏会保持上一次的展示 */
async function refreshQuota(): Promise<void> {
  await quotaStore.refresh()
}

onMounted(() => {
  void refreshQuota()
  void loadModelOptions()
  window.addEventListener('keydown', onGlobalKeydown)
})

/** T-20：Esc 停止生成；Ctrl/Cmd+N 新建会话 */
function onGlobalKeydown(event: KeyboardEvent): void {
  // keep-alive 缓存期间监听仍然存在，仅在对话页可见时响应
  if (!isChatRoute(route.name)) {
    return
  }
  if (event.key === 'Escape' && streaming.value) {
    event.preventDefault()
    void handleStop()
    return
  }
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'n') {
    event.preventDefault()
    void listRef.value?.create()
  }
}

const exporting = ref(false)

/** C-14：导出当前会话，浏览器保存为 md / json 文件 */
async function handleExport(command: string): Promise<void> {
  if (!activeId.value || exporting.value) {
    return
  }
  const format = command === 'json' ? 'json' : 'md'
  exporting.value = true
  try {
    await conversationApi.downloadConversation(activeId.value, format)
    ElMessage.success('导出已开始')
  } catch (error) {
    showApiError(error, '导出失败，请稍后重试')
  } finally {
    exporting.value = false
  }
}

/** M-1：会话分享弹窗状态 */
const shareOpen = ref(false)
const shares = ref<ConversationShare[]>([])
const sharesLoading = ref(false)
const shareCreating = ref(false)
const shareRevokingId = ref('')
const shareExpiresDays = ref('7')
const shareError = ref('')

const shareExpireOptions = [
  { value: '0', label: '永久有效' },
  { value: '1', label: '1 天' },
  { value: '7', label: '7 天' },
  { value: '30', label: '30 天' },
  { value: '90', label: '90 天' },
]

function shareLink(share: ConversationShare): string {
  return `${window.location.origin}${share.url}`
}

async function openShare(): Promise<void> {
  if (!activeId.value) {
    return
  }
  shareOpen.value = true
  await loadShares()
}

async function loadShares(): Promise<void> {
  if (!activeId.value) {
    return
  }
  sharesLoading.value = true
  shareError.value = ''
  try {
    shares.value = await shareApi.listConversationShares(activeId.value)
  } catch (error) {
    shareError.value = apiErrorMessage(error, '分享列表加载失败')
  } finally {
    sharesLoading.value = false
  }
}

async function createShare(): Promise<void> {
  if (!activeId.value || shareCreating.value) {
    return
  }
  shareCreating.value = true
  shareError.value = ''
  try {
    const days = Number(shareExpiresDays.value)
    const created = await shareApi.createConversationShare(activeId.value, {
      expiresInDays: Number.isFinite(days) ? days : 0,
    })
    shares.value = [created, ...shares.value]
    const copied = await copyText(shareLink(created))
    ElMessage.success(copied ? '分享链接已创建并复制' : '分享链接已创建')
  } catch (error) {
    shareError.value = apiErrorMessage(error, '创建分享失败')
  } finally {
    shareCreating.value = false
  }
}

async function copyShare(share: ConversationShare): Promise<void> {
  const copied = await copyText(shareLink(share))
  if (copied) {
    ElMessage.success('链接已复制')
  } else {
    ElMessage.warning('复制失败，请手动选择链接')
  }
}

async function revokeShare(share: ConversationShare): Promise<void> {
  if (shareRevokingId.value) {
    return
  }
  try {
    await ElMessageBox.confirm('撤销后该链接将立即失效，已打开的页面刷新后不可访问。', '撤销分享', {
      confirmButtonText: '撤销',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  shareRevokingId.value = share.id
  try {
    const updated = await shareApi.revokeConversationShare(share.id)
    shares.value = shares.value.map((item) => (item.id === updated.id ? updated : item))
    ElMessage.success('分享已撤销')
  } catch (error) {
    showApiError(error, '撤销失败')
  } finally {
    shareRevokingId.value = ''
  }
}

/** N-1：分享访问统计，按分享 ID 缓存并支持展开/收起 */
const shareStatsOpenId = ref('')
const shareStatsLoadingId = ref('')
const shareStats = ref<Record<string, ShareStats>>({})

function statsFor(id: string): ShareStats | null {
  return shareStats.value[id] ?? null
}

async function toggleStats(share: ConversationShare): Promise<void> {
  if (!activeId.value) {
    return
  }
  if (shareStatsOpenId.value === share.id) {
    shareStatsOpenId.value = ''
    clearShareSource(share.id)
    return
  }
  shareStatsOpenId.value = share.id
  if (shareStats.value[share.id]) {
    return
  }
  shareStatsLoadingId.value = share.id
  try {
    const stats = await shareApi.getConversationShareStats(activeId.value, share.id)
    shareStats.value = { ...shareStats.value, [share.id]: stats }
  } catch (error) {
    showApiError(error, '统计加载失败')
    shareStatsOpenId.value = ''
  } finally {
    shareStatsLoadingId.value = ''
  }
}

/** 迷你柱状图高度：按窗口内最大值归一，空值保留 4% 以便看到基线 */
function barHeight(stats: ShareStats, views: number): string {
  const max = Math.max(1, ...stats.days.map((day) => day.views))
  return `${Math.max(4, Math.round((views / max) * 100))}%`
}

/** O-2：访问明细，按分享 ID 缓存首屏 10 条并支持继续加载 */
const shareViews = ref<Record<string, ShareViewPage>>({})
const shareViewsLoadingId = ref('')

/** P-1：来源趋势与当前选中的来源过滤，均按分享 ID 维度保存 */
const shareSourceTrend = ref<Record<string, ShareSourceTrend>>({})
const shareSourceTrendLoadingId = ref('')
const activeShareSource = ref<Record<string, string>>({})

function viewsFor(id: string): ShareViewPage | null {
  return shareViews.value[id] ?? null
}

function clearShareViews(id: string): void {
  if (!shareViews.value[id]) {
    return
  }
  const next = { ...shareViews.value }
  delete next[id]
  shareViews.value = next
}

function clearShareSource(id: string): void {
  const next = { ...activeShareSource.value }
  delete next[id]
  activeShareSource.value = next
  clearShareViews(id)
}

function trendFor(id: string, source: string): ShareSourceTrendSeries | null {
  return shareSourceTrend.value[id]?.sources.find((item) => item.source === source) ?? null
}

function isSourceActive(id: string, source: string): boolean {
  return activeShareSource.value[id] === source
}

/** 来源迷你柱状图：按该来源窗口内最大值归一 */
function sourceBarHeight(series: ShareSourceTrendSeries, views: number): string {
  if (views <= 0) {
    return '0%'
  }
  const max = Math.max(1, ...series.days.map((day) => day.views))
  return `${Math.max(6, Math.round((views / max) * 100))}%`
}

async function loadSourceTrend(share: ConversationShare): Promise<void> {
  if (!activeId.value || shareSourceTrendLoadingId.value) {
    return
  }
  shareSourceTrendLoadingId.value = share.id
  try {
    const trend = await shareApi.getConversationShareSourceTrend(activeId.value, share.id)
    shareSourceTrend.value = { ...shareSourceTrend.value, [share.id]: trend }
  } catch (error) {
    showApiError(error, '来源趋势加载失败')
  } finally {
    shareSourceTrendLoadingId.value = ''
  }
}

/** 点击来源：再次点击取消过滤；首次点击加载趋势并按来源刷新访问明细 */
async function toggleSourceTrend(share: ConversationShare, source: string): Promise<void> {
  if (isSourceActive(share.id, source)) {
    clearShareSource(share.id)
    if (shareStatsOpenId.value === share.id) {
      await loadShareViews(share, 1)
    }
    return
  }
  activeShareSource.value = { ...activeShareSource.value, [share.id]: source }
  if (!shareSourceTrend.value[share.id]) {
    await loadSourceTrend(share)
  }
  clearShareViews(share.id)
  await loadShareViews(share, 1, source)
}

async function loadShareViews(
  share: ConversationShare,
  page: number,
  source?: string,
): Promise<void> {
  if (!activeId.value || shareViewsLoadingId.value) {
    return
  }
  shareViewsLoadingId.value = share.id
  try {
    const result = await shareApi.getConversationShareViews(activeId.value, share.id, page, 10, source)
    const previous = shareViews.value[share.id]
    shareViews.value = {
      ...shareViews.value,
      [share.id]: {
        ...result,
        items: page > 1 && previous ? [...previous.items, ...result.items] : result.items,
      },
    }
  } catch (error) {
    showApiError(error, '访问明细加载失败')
  } finally {
    shareViewsLoadingId.value = ''
  }
}

function toggleShareViews(share: ConversationShare): void {
  if (shareViews.value[share.id]) {
    clearShareViews(share.id)
    return
  }
  void loadShareViews(share, 1, activeShareSource.value[share.id])
}

function ratioText(ratio: number): string {
  return `${Math.round(ratio * 100)}%`
}

const examples = [
  '总结知识库里关于报销制度的要点',
  '帮我对比三个候选方案的优劣',
  '根据流程记录生成一份周报',
]

const statusLabels: Record<MessageStatus, string> = {
  pending: '排队中',
  streaming: '生成中',
  completed: '已完成',
  interrupted: '已中断',
  failed: '生成失败',
}

function scrollToBottom(): void {
  const container = scrollRef.value
  if (container) {
    container.scrollTop = container.scrollHeight
  }
}

/** 只有视图接近底部时才跟随新 token，避免用户上翻阅读时被强行拉回 */
function maybeScroll(): void {
  const container = scrollRef.value
  if (!container) {
    return
  }
  const nearBottom = container.scrollHeight - container.scrollTop - container.clientHeight < 120
  if (nearBottom) {
    container.scrollTop = container.scrollHeight
  }
}

/** token 先入缓冲，按帧合并写入，避免每个分片触发一次渲染 */
let tokenTarget: ChatMessage | null = null
let contentBuffer = ''
let reasoningBuffer = ''
let tokenFrame = 0
let stopFallback: number | undefined

function flushTokens(): void {
  tokenFrame = 0
  if (tokenTarget) {
    if (reasoningBuffer) {
      tokenTarget.reasoning = (tokenTarget.reasoning ?? '') + reasoningBuffer
    }
    if (contentBuffer) {
      tokenTarget.content += contentBuffer
    }
  }
  contentBuffer = ''
  reasoningBuffer = ''
  maybeScroll()
}

function queueToken(target: ChatMessage, delta: string, reasoning: boolean): void {
  tokenTarget = target
  if (reasoning) {
    reasoningBuffer += delta
  } else {
    contentBuffer += delta
  }
  if (!tokenFrame) {
    tokenFrame = window.requestAnimationFrame(flushTokens)
  }
}

function clearStopFallback(): void {
  window.clearTimeout(stopFallback)
  stopFallback = undefined
}

/** 已完成加载的会话 id，从其它模块返回同一会话时沿用内存状态，不再重新拉取 */
let loadedId = ''

/** 从服务端拉取该会话待确认的文件变更；服务端是审阅状态的唯一事实来源 */
async function refreshChanges(conversationId: string): Promise<void> {
  if (!conversationId) {
    pendingChanges.value = []
    return
  }
  const detail = conversation.value?.id === conversationId ? conversation.value : null
  if (!detail?.workspaceNodeId) {
    pendingChanges.value = []
    return
  }
  changesLoading.value = true
  try {
    const list = await listWorkspaceChanges(conversationId)
    if (activeId.value === conversationId) {
      pendingChanges.value = list
    }
  } catch {
    if (activeId.value === conversationId) {
      pendingChanges.value = []
    }
  } finally {
    if (activeId.value === conversationId) {
      changesLoading.value = false
    }
  }
}

/** 离开会话前保存内存快照，返回时恢复草稿、附件与消息 */
function persistSession(id: string): void {
  if (!id) {
    return
  }
  saveChatSession(id, {
    messages: messages.value,
    draft: draft.value,
    mode: composeMode.value,
    modelId: composeModelId.value,
    attachments: [...attachmentItems.value],
    images: [...localImages.value],
    conversation: conversation.value,
    loaded: id === loadedId,
    nextCursor: nextCursor.value,
    hasOlder: hasOlder.value,
    expandedOffset: expandedOffset.value,
    pendingChanges: [...pendingChanges.value],
  })
}

/** 恢复会话快照；已加载的会话不再重新请求，避免打断进行中的流 */
function applySession(id: string, state: ChatSessionState): void {
  messages.value = state.messages
  draft.value = state.draft
  composeMode.value = state.mode
  composeModelId.value = state.modelId
  replaceAttachments(state.attachments)
  localImages.value = state.images ?? []
  conversation.value = state.conversation
  selectedKbIds.value = [...(state.conversation?.kbIds ?? [])]
  loadedId = state.loaded ? id : ''
  nextCursor.value = state.nextCursor
  hasOlder.value = state.hasOlder
  expandedOffset.value = state.expandedOffset
  pendingChanges.value = state.pendingChanges
  loading.value = false
  errorMessage.value = ''
  errorTraceId.value = ''
  void nextTick(() => {
    scrollToBottom()
    updateActiveTurn()
  })
}

async function loadDetail(id: string): Promise<void> {
  if (!id) {
    loadedId = ''
    conversation.value = null
    messages.value = []
    composeMode.value = 'auto'
    composeModelId.value = ''
    selectedKbIds.value = []
    nextCursor.value = null
    hasOlder.value = false
    expandedOffset.value = 0
    errorMessage.value = ''
    errorTraceId.value = ''
    return
  }

  loading.value = true
  errorMessage.value = ''
  errorTraceId.value = ''
  try {
    const [detail, page] = await Promise.all([
      conversationApi.getConversation(id),
      conversationApi.listMessages(id, { limit: PAGE_SIZE }),
    ])
    if (activeId.value !== id) {
      return
    }
    conversation.value = detail
    loadedId = id
    rememberLastChatId(id)
    // 进入会话时恢复该会话最近一次的知识库召回范围
    selectedKbIds.value = [...(detail.kbIds ?? [])]
    // T-03：进入会话时同步该会话已保存的默认模式
    composeMode.value = detail.defaultMode ?? 'auto'
    composeModelId.value = detail.defaultModelId ?? ''
    messages.value = page.items ?? []
    expandedOffset.value = 0
    nextCursor.value = page.nextCursor ?? null
    hasOlder.value = Boolean(page.hasMore && page.nextCursor)
    // loading 会隐藏消息 DOM，必须先结束加载态再滚动，否则 scrollHeight 还是空的
    loading.value = false
    void refreshChanges(id)
    await nextTick()
    scrollToBottom()
    updateActiveTurn()
    // 图片等异步资源撑高后补一次，确保仍停留在最底部
    window.requestAnimationFrame(() => {
      scrollToBottom()
      updateActiveTurn()
    })
  } catch (error) {
    if (activeId.value !== id) {
      return
    }
    conversation.value = null
    messages.value = []
    // 会话不存在或不属于当前账号（例如切换账号后残留的旧地址）时，清理恢复入口并回到新会话
    if (error instanceof ApiError && (error.code === 20004 || error.status === 404)) {
      dropChatSession(id)
      forgetLastChatId()
      ElMessage.warning('该会话不存在或无权访问，已为你新建会话')
      void router.replace({ path: '/chat' })
      return
    }
    setLoadError(error, '会话加载失败')
  } finally {
    if (activeId.value === id) {
      loading.value = false
    }
  }
}

/** 是否为对话路由；keep-alive 缓存期间离开对话页也会触发 activeId 变化 */
function isChatRoute(name: unknown): boolean {
  return name === 'chat' || name === 'chat-detail'
}

watch(
  [activeId, () => route.name],
  ([id, name], [previousId]) => {
    // 切到其它模块时保留会话、草稿与进行中的生成，返回后继续使用内存状态
    if (!isChatRoute(name)) {
      return
    }
    // 回到 /chat（无 id）时恢复到最近打开的会话，避免回到空白页
    if (name === 'chat' && !id) {
      if (route.query.new === '1') {
        void router.replace({ path: '/chat' })
        // 等待 setup 完成后 listRef 才可用
        void nextTick(() => listRef.value?.create())
        return
      }
      const last = readLastChatId()
      if (last) {
        void router.replace(`/chat/${last}`)
        return
      }
    }
    if (!id) {
      return
    }
    // 同一会话往返时沿用内存状态，避免重复拉取打断进行中的流式生成
    if (id === loadedId) {
      return
    }
    if (previousId && previousId !== id) {
      persistSession(previousId)
      // 会话级临时态随切换清理；草稿与附件由快照恢复，不再丢弃
      activeCitation.value = null
      chunkDetailOpen.value = false
      stallHint.value = false
      searchOpen.value = false
      searchHits.value = []
      searchError.value = ''
      highlightId.value = ''
    }
    const cached = getChatSession(id)
    if (cached) {
      applySession(id, cached)
      if (cached.loaded) {
        rememberLastChatId(id)
        void refreshChanges(id)
        return
      }
    } else {
      // 没有快照时先清空上一个会话的残留，再从服务端拉取
      messages.value = []
      draft.value = ''
      clearAttachments()
      clearImages()
      conversation.value = null
      pendingChanges.value = []
      loadedId = ''
      nextCursor.value = null
      hasOlder.value = false
      expandedOffset.value = 0
    }
    loading.value = true
    void loadDetail(id)
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  persistSession(activeId.value)
  window.removeEventListener('keydown', onGlobalKeydown)
  clearStopFallback()
  if (tokenFrame) {
    window.cancelAnimationFrame(tokenFrame)
  }
  window.clearTimeout(highlightTimer)
  abortStream()
})

function toggleSearch(): void {
  searchOpen.value = !searchOpen.value
  if (!searchOpen.value) {
    searchHits.value = []
    searchError.value = ''
  }
}

/** J-4：会话内消息搜索，命中项展示上下文片段 */
async function runSearch(): Promise<void> {
  const keyword = searchKeyword.value.trim()
  if (!activeId.value || !keyword) {
    return
  }
  searching.value = true
  searchError.value = ''
  try {
    searchHits.value = await conversationApi.searchMessages(activeId.value, keyword, 20)
    if (!searchHits.value.length) {
      searchError.value = '没有找到匹配的消息'
    }
  } catch (error) {
    searchHits.value = []
    searchError.value = apiErrorMessage(error, '搜索失败')
  } finally {
    searching.value = false
  }
}

/** 命中消息可能尚未加载，按游标向前翻页直到找到或没有更早消息 */
async function jumpToHit(hit: conversationApi.MessageSearchHit): Promise<void> {
  let guard = 0
  while (
    !messages.value.some((message) => message.id === hit.messageId) &&
    hasOlder.value &&
    guard < 30
  ) {
    await loadOlder()
    guard += 1
  }
  if (!messages.value.some((message) => message.id === hit.messageId)) {
    ElMessage.warning('该消息暂时无法定位，请继续加载更早的消息')
    return
  }
  // L-1：命中消息若在渲染窗口之外，先展开窗口再滚动
  const hitIndex = messages.value.findIndex((message) => message.id === hit.messageId)
  if (hitIndex >= 0 && hitIndex < windowStart.value) {
    expandedOffset.value += windowStart.value - hitIndex
  }
  await nextTick()
  const target = document.getElementById(`msg-${hit.messageId}`)
  if (!target) {
    return
  }
  target.scrollIntoView({ behavior: 'smooth', block: 'center' })
  highlightId.value = hit.messageId
  window.clearTimeout(highlightTimer)
  highlightTimer = window.setTimeout(() => {
    highlightId.value = ''
  }, 2400)
}

function openConversation(id: string): void {
  if (id === activeId.value) {
    return
  }
  void router.push(`/chat/${id}`)
}

function handleRemoved(id: string): void {
  dropChatSession(id)
  if (readLastChatId() === id) {
    forgetLastChatId()
  }
  if (id === activeId.value) {
    loadedId = ''
    void router.push('/chat')
  }
}

async function loadOlder(): Promise<void> {
  const container = scrollRef.value
  if (!activeId.value || !nextCursor.value || loadingOlder.value) {
    return
  }
  const previousHeight = container?.scrollHeight ?? 0
  loadingOlder.value = true
  try {
    const page = await conversationApi.listMessages(activeId.value, {
      limit: PAGE_SIZE,
      cursor: nextCursor.value,
    })
    messages.value = [...(page.items ?? []), ...messages.value]
    // L-1：前插后同步展开窗口，避免新加载的更早消息被窗口再次折叠
    expandedOffset.value += page.items?.length ?? 0
    nextCursor.value = page.nextCursor ?? null
    hasOlder.value = Boolean(page.hasMore && page.nextCursor)
    await nextTick()
    if (container) {
      container.scrollTop = container.scrollHeight - previousHeight
    }
  } catch (error) {
    setLoadError(error, '更早的消息加载失败')
  } finally {
    loadingOlder.value = false
  }
}

function setLoadError(error: unknown, fallback: string): void {
  errorMessage.value = error instanceof ApiError ? error.message : fallback
  errorTraceId.value = error instanceof ApiError ? (error.traceId ?? '') : ''
}

async function copyLoadTraceId(): Promise<void> {
  const copied = await copyText(errorTraceId.value)
  if (copied) {
    ElMessage.success('追踪号已复制')
  } else {
    ElMessage.warning('复制失败，请手动选择追踪号')
  }
}

function createPlaceholder(conversationId: string, role: ChatMessage['role'], content: string): ChatMessage {
  return {
    id: `${role === 'user' ? 'temp-user' : 'temp-assistant'}-${ulid()}`,
    conversationId,
    role,
    content,
    status: role === 'user' ? 'completed' : 'streaming',
    route: null,
    model: null,
    replyTo: null,
    citations: [],
    versions: [],
    usage: null,
    latencyMs: null,
    firstTokenMs: null,
    finishReason: null,
    errorCode: null,
    feedback: null,
    createdAt: Date.now(),
  }
}

/** 流结束后从服务端拉取版本列表，拿到真实版本 id 才能切换 */
async function refreshVersions(target: ChatMessage): Promise<void> {
  if (target.id.startsWith('temp-')) {
    return
  }
  try {
    const result = await listMessageVersions(target.id)
    target.versions = result.items ?? []
    target.feedback = target.versions.find((version) => version.active)?.feedback ?? null
  } catch {
    // 版本列表拉取失败不影响本轮回答的展示
  }
}

function buildHandlers(target: ChatMessage, kind: 'send' | 'regenerate') {
  return {
    onStart(data: { messageId: string | null; route: string; model: string }) {
      if (data.messageId) {
        target.id = data.messageId
      }
      if (data.route) {
        target.route = data.route
      }
      if (data.model) {
        target.model = data.model
      }
    },
    onRoute(data: { route: string }) {
      target.route = data.route
    },
    onToken(delta: string, reasoning: boolean) {
      stallHint.value = false
      queueToken(target, delta, reasoning)
    },
    onCitation(citation: ChatMessage['citations'][number]) {
      target.citations = [...target.citations, citation]
    },
    onMemory(items: NonNullable<ChatMessage['memories']>) {
      target.memories = items
    },
    onToolCall(data: SseToolCallData) {
      target.tools = [
        ...(target.tools ?? []),
        {
          callId: data.callId,
          tool: data.tool,
          server: data.server,
          arguments: data.arguments ?? {},
          startedAt: data.startedAt,
          status: 'running',
        },
      ]
    },
    onToolResult(data: SseToolResultData) {
      const list = target.tools ?? []
      if (!list.some((tool) => tool.callId === data.callId)) {
        return
      }
      target.tools = list.map((tool) =>
        tool.callId === data.callId
          ? {
              ...tool,
              status: data.status,
              durationMs: data.durationMs,
              summary: data.summary,
              truncated: data.truncated,
              errorCode: data.errorCode ?? null,
            }
          : tool,
      )
    },
    onWorkspaceChange(data: SseWorkspaceChangeData) {
      // 只有当前正在查看的会话才自动展开看板；其它会话切回时从服务端拉取
      if (data.conversationId !== activeId.value || !conversation.value?.workspaceNodeId) {
        return
      }
      workspacePanelOpen.value = true
      void refreshChanges(data.conversationId)
    },
    onUsage(usage: { inputTokens: number; outputTokens: number }) {
      target.usage = { ...usage }
    },
    onStall() {
      stallHint.value = true
    },
    onError(message: string, code?: number) {
      flushTokens()
      clearStopFallback()
      stallHint.value = false
      target.status = 'failed'
      target.errorCode = code === undefined ? null : String(code)
      ElMessage.error(message)
      // 80001 表示每日配额已用尽，立即刷新横幅并禁用发送
      if (code === 80001) {
        void refreshQuota()
      }
    },
    onDone(data: SseDoneData) {
      flushTokens()
      clearStopFallback()
      stallHint.value = false
      if (data.finishReason === 'stop') {
        target.status = 'completed'
      } else if (data.finishReason === 'cancelled') {
        target.status = 'interrupted'
      } else if (data.finishReason === 'error') {
        target.status = 'failed'
      } else {
        target.status = 'interrupted'
      }
      target.finishReason = data.finishReason
      target.latencyMs = data.durationMs
      if (data.inputTokens || data.outputTokens) {
        target.usage = { inputTokens: data.inputTokens, outputTokens: data.outputTokens }
      }
      target.feedback = null
      void refreshVersions(target)
      void listRef.value?.refresh()
      if (kind === 'send') {
        void refreshHeader(target.conversationId)
      }
      maybeScroll()
      window.requestAnimationFrame(updateActiveTurn)
      void refreshQuota()
    },
  }
}

/** 工作流执行：节点状态来自 workflow_node，正文来自各节点 token */
function buildWorkflowHandlers(target: ChatMessage) {
  return {
    ...buildHandlers(target, 'send'),
    onStart(data: { route: string; model: string }) {
      target.route = 'workflow'
      if (data.model) {
        target.model = data.model
      }
    },
    onToken(delta: string) {
      stallHint.value = false
      queueToken(target, delta, false)
    },
    onWorkflowNode(data: SseWorkflowNodeData) {
      const list = target.workflowNodes ?? []
      const next = {
        nodeId: data.nodeId,
        name: data.name,
        status: data.status,
        durationMs: data.durationMs,
      }
      const index = list.findIndex((node) => node.nodeId === data.nodeId)
      target.workflowNodes =
        index >= 0 ? list.map((node, i) => (i === index ? next : node)) : [...list, next]
      maybeScroll()
    },
  }
}

const WORKFLOW_NODE_LABELS: Record<string, string> = {
  running: '执行中',
  success: '完成',
  failed: '失败',
  skipped: '跳过',
  cancelled: '已取消',
}

function workflowNodeLabel(status: string): string {
  return WORKFLOW_NODE_LABELS[status] ?? status
}

/** 新一轮消息落库后同步顶部消息数与默认模式；切换会话后不覆盖其它会话的头部 */
async function refreshHeader(id = activeId.value): Promise<void> {
  if (!id) {
    return
  }
  try {
    const detail = await conversationApi.getConversation(id)
    if (activeId.value !== id) {
      return
    }
    conversation.value = detail
    composeMode.value = detail.defaultMode ?? 'auto'
  } catch {
    // 头部信息刷新失败不影响对话本身
  }
}

function modeLabel(mode: ChatMode | undefined): string {
  return MODE_LABELS[mode ?? 'auto']
}

/** T-03：切换路由模式并持久化为会话默认值，失败时回滚 */
async function changeMode(value: ChatMode): Promise<void> {
  const previous = conversation.value?.defaultMode ?? 'auto'
  if (!activeId.value || modeSaving.value || value === previous) {
    composeMode.value = value
    return
  }
  composeMode.value = value
  modeSaving.value = true
  try {
    conversation.value = await conversationApi.updateConversation(activeId.value, {
      defaultMode: value,
    })
    if (value === 'fast' && selectedKbIds.value.length > 0) {
      ElMessage.warning('快速模式不检索知识库，已选知识库本轮不会生效；如需引用请切换到「自动」或「深度」模式')
    } else {
      ElMessage.success(`已切换为${modeLabel(value)}模式`)
    }
  } catch (error) {
    composeMode.value = previous
    showApiError(error, '模式切换失败')
  } finally {
    modeSaving.value = false
  }
}

/** 拉取管理员配置的可用模型，失败时静默降级为仅内置模型 */
async function loadModelOptions(): Promise<void> {
  modelOptionsLoading.value = true
  try {
    modelOptions.value = await listModelOptions()
  } catch {
    modelOptions.value = []
  } finally {
    modelOptionsLoading.value = false
  }
}

/** 切换首选模型并持久化为会话默认；空值代表自动选择 */
async function changeModel(nextId: string): Promise<void> {
  if (!activeId.value || nextId === composeModelId.value) {
    composeModelId.value = nextId
    return
  }
  const previous = composeModelId.value
  composeModelId.value = nextId
  modelSaving.value = true
  try {
    conversation.value = await conversationApi.updateConversation(activeId.value, {
      defaultModelId: nextId,
    })
  } catch (error) {
    composeModelId.value = previous
    showApiError(error, '模型切换失败')
  } finally {
    modelSaving.value = false
  }
}

/** 拉取当前用户可选的知识库（自己的私有库 + 公开库），首次打开弹窗时加载 */
async function loadKbOptions(force = false): Promise<void> {
  if (kbLoading.value || (!force && kbOptions.value.length)) {
    return
  }
  kbLoading.value = true
  try {
    const page = await listKnowledgeBases({ page: 1, size: 100 })
    kbOptions.value = (page.items ?? []).filter(
      (item) => item.status !== 'deleted' && item.kind !== 'temp',
    )
  } catch (error) {
    showApiError(error, '知识库加载失败')
  } finally {
    kbLoading.value = false
  }
}

function openKbDialog(): void {
  kbKeyword.value = ''
  kbDraftIds.value = [...selectedKbIds.value]
  kbDialogOpen.value = true
  void loadKbOptions()
}

const KB_MAX = 3

function toggleDraftKb(id: string): void {
  const index = kbDraftIds.value.indexOf(id)
  if (index >= 0) {
    kbDraftIds.value.splice(index, 1)
    return
  }
  if (kbDraftIds.value.length >= KB_MAX) {
    ElMessage.warning(`最多选择 ${KB_MAX} 个知识库`)
    return
  }
  kbDraftIds.value.push(id)
}

function clearDraftKb(): void {
  kbDraftIds.value = []
}

/** 确认后仅更新本地范围，随下一次发送提交并写回会话 last_kb_ids */
function confirmKbSelection(): void {
  selectedKbIds.value = [...kbDraftIds.value]
  syncKbToConversation()
  kbDialogOpen.value = false
  ElMessage.success(
    selectedKbIds.value.length
      ? `已选择 ${selectedKbIds.value.length} 个知识库`
      : '已关闭知识库召回',
  )
}

function removeKb(id: string): void {
  selectedKbIds.value = selectedKbIds.value.filter((item) => item !== id)
  syncKbToConversation()
}

function syncKbToConversation(): void {
  if (conversation.value) {
    conversation.value = { ...conversation.value, kbIds: [...selectedKbIds.value] }
  }
}

/** 打开工作流选择器：只拉取已发布工作流，草稿不会出现在列表中 */
function openWorkflowDialog(): void {
  workflowSelectedId.value = ''
  workflowInputsText.value = ''
  workflowFilter.value = ''
  workflowDialogOpen.value = true
  void loadWorkflowOptions()
}

async function loadWorkflowOptions(): Promise<void> {
  workflowLoading.value = true
  try {
    const items = await listPublishedWorkflows()
    workflowOptions.value = Array.isArray(items) ? items : []
  } catch (error) {
    workflowOptions.value = []
    showApiError(error, '已发布工作流加载失败')
  } finally {
    workflowLoading.value = false
  }
}

/** 入参可留空；填写时必须是 JSON 对象，避免把数组/标量透传给后端 */
function parseWorkflowInputs(): Record<string, unknown> | null {
  const text = workflowInputsText.value.trim()
  if (!text) {
    return {}
  }
  try {
    const parsed: unknown = JSON.parse(text)
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      ElMessage.warning('输入参数需为 JSON 对象，例如 {"topic":"AI"}')
      return null
    }
    return parsed as Record<string, unknown>
  } catch {
    ElMessage.warning('输入参数不是合法 JSON')
    return null
  }
}

/** 在对话中执行工作流：草稿态由后端硬拦截（70014），这里只负责发起与渲染 */
async function handleWorkflowInvoke(): Promise<void> {
  const conversationId = activeId.value
  const workflow = workflowSelected.value
  if (!workflow) {
    ElMessage.warning('请选择一个已发布的工作流')
    return
  }
  if (!conversationId) {
    ElMessage.warning('请先选择或新建一个会话')
    return
  }
  if (streamActive.value) {
    ElMessage.warning('另一个任务正在执行，请稍候再试')
    return
  }
  if (quotaExhausted.value) {
    ElMessage.warning('今日额度已用尽，请稍后再试')
    return
  }
  const inputs = parseWorkflowInputs()
  if (!inputs) {
    return
  }

  workflowDialogOpen.value = false
  const userMessage = createPlaceholder(conversationId, 'user', `执行工作流：${workflow.name}`)
  const assistant = createPlaceholder(conversationId, 'assistant', '')
  assistant.replyTo = userMessage.id
  assistant.workflowName = workflow.name
  assistant.workflowNodes = []
  messages.value = [...messages.value, userMessage, assistant]
  await nextTick()
  scrollToBottom()

  streamConversationId.value = conversationId
  try {
    await startStream(
      `/workflows/${workflow.id}/invoke/stream`,
      { inputs },
      buildWorkflowHandlers(assistant),
    )
  } finally {
    if (streamConversationId.value === conversationId) {
      streamConversationId.value = ''
    }
  }
}

async function handleSend(): Promise<void> {
  const content = draft.value.trim()
  const conversationId = activeId.value
  if (quotaExhausted.value) {
    ElMessage.warning('今日额度已用尽，请稍后再试')
    return
  }
  if (!content || !conversationId || streaming.value || attachmentUploading.value || attachmentBlocked.value) {
    return
  }
  // 同一时刻只允许一条生成链路，避免多个会话并发写入同一个流控制器
  if (streamActive.value) {
    ElMessage.warning('另一个会话正在生成，请稍候再发送')
    return
  }
  const readyFiles = attachmentItems.value.filter((item) => item.state === 'ready' && item.attachment)
  const docIds = attachmentDocIds.value
  draft.value = ''
  const userMessage = createPlaceholder(conversationId, 'user', content)
  userMessage.localAttachments = readyFiles.map((item) => item.attachment!)
  // 截图只随本地消息展示，不进入 payload
  userMessage.localImages = localImages.value.map((item) => ({ ...item }))
  const assistant = createPlaceholder(conversationId, 'assistant', '')
  assistant.replyTo = userMessage.id
  messages.value = [...messages.value, userMessage, assistant]
  clearAttachments()
  clearImages()
  await nextTick()
  scrollToBottom()

  const payload: Record<string, unknown> = {
    content,
    mode: composeMode.value,
    // 始终显式下发，传空数组表示关闭召回；后端会写回会话最近知识库范围
    kbIds: [...selectedKbIds.value],
  }
  if (composeModelId.value) {
    payload.modelId = composeModelId.value
  }
  if (docIds.length) {
    payload.attachments = docIds
  }
  streamConversationId.value = conversationId
  try {
    await startStream(
      `/conversations/${conversationId}/messages/stream`,
      payload,
      buildHandlers(assistant, 'send'),
    )
  } finally {
    if (streamConversationId.value === conversationId) {
      streamConversationId.value = ''
    }
    void refreshChanges(conversationId)
  }
}

function pickFiles(): void {
  fileInputRef.value?.click()
}

function handleFilePick(event: Event): void {
  const input = event.target as HTMLInputElement
  if (input.files?.length) {
    void addAttachmentFiles(input.files)
  }
  // 重置以便再次选择同一个文件
  input.value = ''
}

function handleDragOver(): void {
  attachmentDragging.value = true
}

/** 拖到子元素上会触发 dragleave，只有真正离开发送区才取消高亮 */
function handleDragLeave(event: DragEvent): void {
  const host = event.currentTarget as HTMLElement | null
  const related = event.relatedTarget as Node | null
  if (host && related && host.contains(related)) {
    return
  }
  attachmentDragging.value = false
}

function handleDrop(event: DragEvent): void {
  attachmentDragging.value = false
  const files = event.dataTransfer?.files
  if (files?.length) {
    void addAttachmentFiles(files)
  }
}

/** 从剪贴板读取图片文件，普通文本粘贴保持浏览器默认行为 */
function handlePaste(event: ClipboardEvent): void {
  const items = event.clipboardData?.items
  if (!items) {
    return
  }
  const files: File[] = []
  for (const item of Array.from(items)) {
    if (item.kind !== 'file' || !item.type.startsWith('image/')) {
      continue
    }
    const file = item.getAsFile()
    if (file) {
      files.push(file)
    }
  }
  if (!files.length) {
    return
  }
  event.preventDefault()
  void addImageFiles(files)
}

async function addImageFiles(files: File[]): Promise<void> {
  for (const file of files) {
    if (localImages.value.length >= MAX_IMAGES) {
      ElMessage.warning(`最多添加 ${MAX_IMAGES} 张截图`)
      break
    }
    if (file.size > MAX_IMAGE_BYTES) {
      ElMessage.error(`单张截图不能超过 ${formatSize(MAX_IMAGE_BYTES)}`)
      continue
    }
    const dataUrl = await readAsDataUrl(file)
    if (!dataUrl) {
      continue
    }
    localImages.value = [
      ...localImages.value,
      {
        uid: ulid(),
        name: file.name || `截图-${new Date().toLocaleTimeString('zh-CN')}`,
        dataUrl,
        size: file.size,
      },
    ]
  }
}

function readAsDataUrl(file: File): Promise<string> {
  return new Promise((resolve) => {
    const reader = new FileReader()
    reader.onload = () => resolve(typeof reader.result === 'string' ? reader.result : '')
    reader.onerror = () => resolve('')
    reader.readAsDataURL(file)
  })
}

function removeImage(uid: string): void {
  localImages.value = localImages.value.filter((item) => item.uid !== uid)
}

function clearImages(): void {
  localImages.value = []
}

function openImagePreview(image: LocalImage): void {
  imagePreview.value = image
  imagePreviewOpen.value = true
}

const attachmentStateLabels: Record<PendingAttachment['state'], string> = {
  uploading: '上传中',
  ready: '已就绪',
  parsing: '解析中',
  error: '上传失败',
}

function attachmentMeta(item: PendingAttachment): string {
  if (item.state === 'error') {
    return item.message ?? '上传失败'
  }
  return attachmentStateLabels[item.state]
}

function formatSize(bytes: number): string {
  if (bytes < 1024) {
    return `${bytes} B`
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(1)} KB`
  }
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

async function handleStop(): Promise<void> {
  const target = [...messages.value].reverse().find((message) => message.status === 'streaming')
  if (!target || stopping.value) {
    return
  }
  // 对话内执行工作流是本地占位消息，没有服务端消息 id，直接断开流即可
  if (target.id.startsWith('temp-')) {
    flushTokens()
    abortStream()
    target.status = 'interrupted'
    return
  }
  stopping.value = true
  try {
    const result = await stopMessage(target.id)
    if (!result.stopped) {
      target.status = 'interrupted'
      return
    }
    // 服务端应在停止后补发 done(cancelled)；3 秒未收到则本地兜底收尾
    clearStopFallback()
    stopFallback = window.setTimeout(() => {
      if (target.status === 'streaming') {
        flushTokens()
        abortStream()
        target.status = 'interrupted'
      }
    }, 3000)
  } catch (error) {
    showApiError(error, '停止失败')
  } finally {
    stopping.value = false
  }
}

async function handleRegenerate(message: ChatMessage): Promise<void> {
  if (streaming.value || message.role !== 'assistant' || message.status === 'streaming') {
    return
  }
  if (streamActive.value) {
    ElMessage.warning('另一个会话正在生成，请稍候再试')
    return
  }
  message.content = ''
  message.reasoning = ''
  message.citations = []
  message.tools = []
  message.errorCode = null
  message.status = 'streaming'
  streamConversationId.value = message.conversationId
  try {
    await startStream(`/messages/${message.id}/regenerate/stream`, {}, buildHandlers(message, 'regenerate'))
  } finally {
    if (streamConversationId.value === message.conversationId) {
      streamConversationId.value = ''
    }
    void refreshChanges(message.conversationId)
  }
}

async function handleFeedback(message: ChatMessage, rating: -1 | 1): Promise<void> {
  if (message.role !== 'assistant' || message.status !== 'completed' || streaming.value) {
    return
  }
  if (message.feedback?.rating === rating) {
    return
  }

  let reason: string | undefined
  if (rating === -1) {
    try {
      const result = (await ElMessageBox.prompt('可以补充不满意的原因（选填）', '提交反馈', {
        inputType: 'textarea',
        inputPlaceholder: '最多 500 个字符',
        confirmButtonText: '提交',
        cancelButtonText: '取消',
        inputValidator: (value: string) => (value && value.length > 500 ? '原因不能超过 500 个字符' : true),
      })) as { value?: string }
      reason = result.value?.trim() || undefined
    } catch {
      return
    }
  }

  try {
    await sendFeedback(message.id, { rating, reason })
    message.feedback = { rating, reason: reason ?? null }
    ElMessage.success(rating === 1 ? '感谢反馈' : '已记录反馈')
  } catch (error) {
    showApiError(error, '反馈提交失败')
  }
}

function activeVersionNo(message: ChatMessage): number {
  return message.versions?.find((version) => version.active)?.versionNo ?? message.versions?.length ?? 1
}

function handleVersionCommand(message: ChatMessage, command: unknown): void {
  void handleSwitchVersion(message, command as MessageVersionBrief)
}

/** 切换版本：服务端返回更新后的完整消息，替换本地对象即可同步正文、标签与反馈 */
async function handleSwitchVersion(message: ChatMessage, version: MessageVersionBrief): Promise<void> {
  if (streaming.value || switchingId.value || version.active || message.status === 'streaming') {
    return
  }
  switchingId.value = message.id
  try {
    const updated = await switchMessageVersion(message.id, version.id)
    messages.value = messages.value.map((item) => (item.id === message.id ? updated : item))
    ElMessage.success(`已切换到 v${version.versionNo}`)
  } catch (error) {
    showApiError(error, '版本切换失败')
  } finally {
    switchingId.value = ''
  }
}

async function handleCopy(message: ChatMessage): Promise<void> {
  const ok = await copyText(message.content)
  if (ok) {
    ElMessage.success('已复制')
  } else {
    ElMessage.error('复制失败，请手动选择文本')
  }
}

function openCitation(message: ChatMessage, citation: Citation): void {
  activeCitation.value = { message, citation }
}

function closeCitation(): void {
  activeCitation.value = null
}

/** T-02：按 chunkId 拉取切片原文，支持在原文里前后翻页定位上下文 */
async function openChunkDetail(chunkId: string): Promise<void> {
  if (!chunkId || chunkDetailLoading.value) {
    return
  }
  chunkDetailOpen.value = true
  chunkDetailLoading.value = true
  chunkDetailError.value = ''
  try {
    chunkDetail.value = await getChunkDetail(chunkId)
  } catch (error) {
    chunkDetail.value = null
    chunkDetailError.value = apiErrorMessage(error, '切片原文加载失败')
  } finally {
    chunkDetailLoading.value = false
  }
}

function chunkPageLabel(detail: KnowledgeChunkDetail): string {
  if (!detail.pageStart && !detail.pageEnd) {
    return '未标注'
  }
  const start = detail.pageStart ?? detail.pageEnd
  const end = detail.pageEnd ?? detail.pageStart
  return start === end ? `第 ${start} 页` : `第 ${start}-${end} 页`
}

function metaTags(message: ChatMessage): string[] {
  const tags: string[] = []
  if (message.route) {
    tags.push(
      message.route === 'workflow' ? '工作流' : message.route === 'deep' ? '深度' : '快速',
    )
  }
  if (message.usage) {
    tags.push(`tokens ${message.usage.inputTokens}/${message.usage.outputTokens}`)
  }
  if (message.memories?.length) {
    tags.push(`记忆 ×${message.memories.length}`)
  }
  if (message.latencyMs) {
    tags.push(`${message.latencyMs} ms`)
  }
  return tags
}
</script>

<template>
  <div class="chat">
    <ConversationList
      v-show="!convCollapsed"
      ref="listRef"
      :active-id="activeId"
      @select="openConversation"
      @removed="handleRemoved"
      @collapse="toggleConvCollapsed"
    />

    <section class="chat__main">
      <button
        v-if="convCollapsed"
        type="button"
        class="chat__conv-handle"
        aria-label="展开会话列表"
        title="展开会话列表"
        @click="toggleConvCollapsed"
      >
        <el-icon :size="14"><Expand /></el-icon>
      </button>
      <div v-if="!activeId" class="chat__empty">
        <h1 class="chat__title">开始新的对话</h1>
        <p class="chat__desc text-secondary">
          从左侧选择会话，或新建一个会话。提出问题时枢栈跃迁会自动选择快速或深度路径，并给出可引用的回答。
        </p>
        <div class="chat__examples">
          <button v-for="question in examples" :key="question" type="button" class="chat__example" disabled>
            {{ question }}
          </button>
        </div>
        <p class="text-muted">在左侧任一会话中即可开始提问</p>
      </div>

      <template v-else>
        <header class="chat__head" :class="{ 'chat__head--collapsed': convCollapsed }">
          <div class="chat__head-main">
            <h2 class="chat__head-title">{{ conversation?.title ?? '会话' }}</h2>
            <span v-if="conversation" class="chat__head-meta text-secondary">
              {{ conversation.messageCount }} 条消息 · {{ modeLabel(composeMode) }}模式 · {{ composerLabel }}
              <span v-if="composeMode !== 'auto'" class="chat__head-route">手动路由</span>
              <span v-if="conversation.workspaceNodeId" class="chat__head-route">
                工作空间：{{ conversation.workspaceNodePath || '已绑定目录' }}
              </span>
            </span>
          </div>
          <div class="chat__head-actions">
            <el-tooltip
              v-if="conversation?.workspaceNodeId"
              :content="workspacePanelOpen ? '收起工作空间文件' : '查看工作空间文件'"
              placement="bottom"
            >
              <button
                type="button"
                class="chat__tool"
                :class="{ 'chat__tool--on': workspacePanelOpen }"
                aria-label="工作空间文件"
                @click="workspacePanelOpen = !workspacePanelOpen"
              >
                <el-icon :size="16"><Folder /></el-icon>
                <span v-if="pendingChanges.length" class="chat__tool-badge">
                  {{ pendingChanges.length > 99 ? '99+' : pendingChanges.length }}
                </span>
              </button>
            </el-tooltip>
            <el-tooltip :content="searchOpen ? '关闭搜索' : '搜索本会话'" placement="bottom">
              <button
                type="button"
                class="chat__tool"
                :class="{ 'chat__tool--on': searchOpen }"
                aria-label="搜索本会话"
                @click="toggleSearch"
              >
                <el-icon :size="16"><Search /></el-icon>
              </button>
            </el-tooltip>
            <el-tooltip content="分享会话" placement="bottom">
              <button type="button" class="chat__tool" aria-label="分享会话" @click="openShare">
                <el-icon :size="16"><Share /></el-icon>
              </button>
            </el-tooltip>
            <el-tooltip content="导出会话" placement="bottom">
              <el-dropdown trigger="click" :disabled="exporting" @command="handleExport">
                <button
                  type="button"
                  class="chat__tool"
                  :class="{ 'chat__tool--busy': exporting }"
                  aria-label="导出会话"
                >
                  <el-icon :size="16"><Download /></el-icon>
                </button>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="md">导出 Markdown</el-dropdown-item>
                    <el-dropdown-item command="json">导出 JSON</el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </el-tooltip>
            <span class="chat__tool-divider" aria-hidden="true"></span>
            <el-tooltip content="返回会话列表" placement="bottom">
              <router-link class="chat__tool" to="/chat" aria-label="返回会话列表">
                <el-icon :size="16"><Back /></el-icon>
              </router-link>
            </el-tooltip>
          </div>
        </header>

        <div v-if="searchOpen" class="chat__search">
          <div class="chat__search-bar">
            <el-input
              v-model="searchKeyword"
              placeholder="在当前会话中搜索消息"
              clearable
              @keyup.enter="runSearch"
            />
            <el-button size="small" type="primary" :loading="searching" @click="runSearch">
              搜索
            </el-button>
          </div>
          <p v-if="searchError" class="chat__search-hint">{{ searchError }}</p>
          <ul v-else-if="searchHits.length" class="chat__search-list">
            <li v-for="hit in searchHits" :key="hit.messageId">
              <button type="button" class="chat__search-hit" @click="jumpToHit(hit)">
                <span class="chat__search-role">{{ hit.role === 'user' ? '我' : '助手' }}</span>
                <span class="chat__search-snippet">{{ hit.snippet }}</span>
                <span class="chat__search-time text-muted">
                  {{ hit.createdAt ? formatRelative(hit.createdAt) : '' }}
                </span>
              </button>
            </li>
          </ul>
        </div>

        <div ref="scrollRef" class="chat__scroll" @scroll.passive="handleScroll">
          <el-alert
            v-if="errorMessage"
            type="error"
            :closable="false"
            show-icon
            class="chat__alert"
          >
            <div class="chat__alert-body">
              <span>{{ errorMessage }}</span>
              <span v-if="errorTraceId" class="chat__alert-trace">
                追踪号：{{ errorTraceId }}
                <el-button link type="primary" size="small" @click="copyLoadTraceId">复制</el-button>
              </span>
              <el-button
                v-if="activeId"
                class="chat__alert-retry"
                link
                type="primary"
                size="small"
                :loading="isLoading('reload')"
                @click="run('reload', () => loadDetail(activeId))"
              >
                重试
              </el-button>
            </div>
          </el-alert>

          <p v-if="loading" class="chat__hint">加载中…</p>

          <template v-else-if="messages.length">
            <div v-if="hiddenCount" class="chat__older">
              <el-button link type="primary" size="small" @click="showEarlier">
                显示更早的 {{ hiddenCount }} 条
              </el-button>
            </div>
            <div v-if="hasOlder" class="chat__older">
              <el-button link type="primary" size="small" :loading="loadingOlder" @click="loadOlder">
                加载更早的消息
              </el-button>
            </div>

            <article
              v-for="message in visibleMessages"
              :id="`msg-${message.id}`"
              :key="message.id"
              class="chat__row"
              :class="[
                `chat__row--${message.role}`,
                { 'chat__row--hit': highlightId === message.id },
              ]"
            >
              <div class="chat__bubble">
                <ThinkingBlock
                  v-if="message.role === 'assistant' && message.reasoning"
                  :content="message.reasoning"
                  :streaming="message.status === 'streaming' && !message.content"
                />
                <ToolTimeline
                  v-if="message.role === 'assistant' && message.tools?.length"
                  :tools="message.tools"
                />
                <div v-if="message.role === 'assistant' && message.workflowName" class="chat__workflow">
                  <header class="chat__workflow-head">
                    <span class="chat__workflow-title">工作流 · {{ message.workflowName }}</span>
                    <span
                      class="chat__workflow-state"
                      :class="`chat__workflow-state--${message.status}`"
                    >
                      {{
                        message.status === 'streaming'
                          ? '执行中…'
                          : message.status === 'completed'
                            ? '已完成'
                            : '已结束'
                      }}
                    </span>
                  </header>
                  <ul v-if="message.workflowNodes?.length" class="chat__workflow-nodes">
                    <li
                      v-for="node in message.workflowNodes"
                      :key="node.nodeId"
                      class="chat__workflow-node"
                      :class="`chat__workflow-node--${node.status}`"
                    >
                      <span class="chat__workflow-dot" aria-hidden="true" />
                      <span class="chat__workflow-node-name">{{ node.name }}</span>
                      <span class="chat__workflow-node-state">
                        {{ workflowNodeLabel(node.status) }}
                      </span>
                    </li>
                  </ul>
                </div>
                <ul v-if="message.localImages?.length" class="chat__msg-shots">
                  <li v-for="image in message.localImages" :key="image.uid">
                    <button
                      type="button"
                      class="chat__msg-shot"
                      :title="`${image.name}（点击预览）`"
                      @click="openImagePreview(image)"
                    >
                      <img :src="image.dataUrl" :alt="image.name" />
                    </button>
                  </li>
                </ul>
                <ul v-if="message.localAttachments?.length" class="chat__files">
                  <li v-for="file in message.localAttachments" :key="file.docId" class="chat__file">
                    <span class="chat__file-name" :title="file.name">{{ file.name }}</span>
                  </li>
                </ul>
                <template v-if="message.content && message.role === 'assistant'">
                  <MarkdownRenderer
                    class="chat__content"
                    :content="message.content"
                    :streaming="message.status === 'streaming' || message.status === 'pending'"
                  />
                  <span
                    v-if="message.status === 'streaming'"
                    class="chat__caret"
                    aria-hidden="true"
                  />
                </template>
                <p v-else-if="message.content" class="chat__content">{{ message.content }}</p>
                <p
                  v-else-if="message.status === 'streaming' && !message.reasoning"
                  class="chat__content chat__pending"
                >
                  正在生成…
                </p>

                <ul v-if="message.citations?.length" class="chat__citations">
                  <li v-for="citation in message.citations" :key="citation.chunkId">
                    <button
                      type="button"
                      class="chat__citation"
                      :title="citation.snippet"
                      @click="openCitation(message, citation)"
                    >
                      <span class="chat__citation-index">[{{ citation.index }}]</span>
                      <span class="chat__citation-title">{{ citation.title }}</span>
                      <span v-if="citation.page" class="text-muted">第 {{ citation.page }} 页</span>
                      <span class="text-muted">{{ citation.score.toFixed(3) }}</span>
                    </button>
                  </li>
                </ul>

                <div class="chat__meta">
                  <span class="chat__time">{{ formatRelative(message.createdAt) }}</span>
                  <span
                    v-if="message.role === 'assistant' && message.status === 'completed' && message.tools?.length"
                    class="chat__done"
                  >
                    <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                      <path stroke-linecap="round" stroke-linejoin="round" d="M3.5 8.5l3 3 6-7" />
                    </svg>
                    已完成
                  </span>
                  <span v-for="tag in metaTags(message)" :key="tag" class="chat__tag">{{ tag }}</span>
                  <el-dropdown
                    v-if="message.role === 'assistant' && message.versions?.length > 1"
                    trigger="click"
                    :disabled="streaming || message.status === 'streaming' || switchingId === message.id"
                    @command="handleVersionCommand(message, $event)"
                  >
                    <button type="button" class="chat__version" :class="{ 'chat__version--on': switchingId === message.id }">
                      v{{ activeVersionNo(message) }}
                      <span class="chat__version-caret">▾</span>
                    </button>
                    <template #dropdown>
                      <el-dropdown-menu>
                        <el-dropdown-item
                          v-for="version in message.versions"
                          :key="version.id"
                          :command="version"
                        >
                          <span class="chat__version-item" :class="{ 'chat__version-item--on': version.active }">
                            <span class="chat__version-no">v{{ version.versionNo }}</span>
                            <span class="text-muted">
                              {{ version.route === 'deep' ? '深度' : '快速' }} ·
                              {{ formatRelative(version.createdAt) }}
                            </span>
                            <span v-if="version.active" class="chat__version-active">当前</span>
                          </span>
                        </el-dropdown-item>
                      </el-dropdown-menu>
                    </template>
                  </el-dropdown>
                  <el-tag
                    v-if="message.status !== 'completed'"
                    size="small"
                    type="warning"
                    class="chat__status"
                  >
                    {{ statusLabels[message.status] }}
                  </el-tag>
                </div>

                <div v-if="message.role === 'assistant'" class="chat__actions">
                  <el-button
                    link
                    size="small"
                    :disabled="!message.content"
                    @click="handleCopy(message)"
                  >
                    复制
                  </el-button>
                  <el-button
                    v-if="!message.workflowName"
                    link
                    size="small"
                    :disabled="streaming || message.status === 'streaming'"
                    @click="handleRegenerate(message)"
                  >
                    {{ message.status === 'failed' ? '重试' : '重新生成' }}
                  </el-button>
                  <template v-if="message.status === 'completed' && !message.workflowName">
                    <el-tooltip content="这个回答对你有帮助" placement="top">
                      <button
                        type="button"
                        class="chat__feedback"
                        :class="{ 'chat__feedback--up': message.feedback?.rating === 1 }"
                        :disabled="streaming || isLoading('feedback', message.id)"
                        :aria-pressed="message.feedback?.rating === 1"
                        @click="run('feedback', () => handleFeedback(message, 1), message.id)"
                      >
                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
                          <path stroke-linecap="round" stroke-linejoin="round" d="M7 10v12" />
                          <path
                            stroke-linecap="round"
                            stroke-linejoin="round"
                            d="M15 5.88 14 10h5.83a2 2 0 0 1 1.92 2.56l-2.33 8A2 2 0 0 1 17.5 22H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h2.76a2 2 0 0 0 1.79-1.11L12 2a3.13 3.13 0 0 1 3 3.88Z"
                          />
                        </svg>
                        <span>有帮助</span>
                      </button>
                    </el-tooltip>
                    <el-tooltip content="这个回答没有帮到我" placement="top">
                      <button
                        type="button"
                        class="chat__feedback"
                        :class="{ 'chat__feedback--down': message.feedback?.rating === -1 }"
                        :disabled="streaming || isLoading('feedback', message.id)"
                        :aria-pressed="message.feedback?.rating === -1"
                        @click="run('feedback', () => handleFeedback(message, -1), message.id)"
                      >
                        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
                          <path stroke-linecap="round" stroke-linejoin="round" d="M17 14V2" />
                          <path
                            stroke-linecap="round"
                            stroke-linejoin="round"
                            d="M9 18.12 10 14H4.17a2 2 0 0 1-1.92-2.56l2.33-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.76a2 2 0 0 0-1.79 1.11L12 22a3.13 3.13 0 0 1-3-3.88Z"
                          />
                        </svg>
                        <span>没帮助</span>
                      </button>
                    </el-tooltip>
                  </template>
                </div>
              </div>
            </article>
          </template>

          <p v-else-if="!loadFailed" class="chat__hint">这个会话还没有消息，在下方输入框开始提问</p>
        </div>

        <nav v-if="!loading && turns.length > 1" class="chat__turns" aria-label="问答轮次导航">
          <div class="chat__turns-track">
            <button
              v-for="turn in turns"
              :key="turn.id"
              type="button"
              class="chat__turn-dot"
              :class="{ 'chat__turn-dot--active': activeTurnId === turn.id }"
              :title="`第 ${turn.index} 轮：${turn.preview}`"
              :aria-label="`跳到第 ${turn.index} 轮`"
              :aria-current="activeTurnId === turn.id ? 'true' : undefined"
              @click="jumpToTurn(turn)"
            >
              <span class="chat__turn-dot-mark"></span>
            </button>
          </div>
        </nav>

        <div v-if="stallHint" class="chat__stall">
          <el-alert type="warning" :closable="false" show-icon>连接不稳定，正在等待响应…</el-alert>
        </div>

        <div
          v-if="!loadFailed"
          class="chat__composer"
          :class="{ 'chat__composer--drag': attachmentDragging }"
          @dragover.prevent="handleDragOver"
          @dragleave.prevent="handleDragLeave"
          @drop.prevent="handleDrop"
        >
          <ul v-if="localImages.length" class="chat__shots">
            <li v-for="image in localImages" :key="image.uid" class="chat__shot">
              <button
                type="button"
                class="chat__shot-preview"
                :title="`${image.name}（点击预览）`"
                @click="openImagePreview(image)"
              >
                <img :src="image.dataUrl" :alt="image.name" />
              </button>
              <button
                type="button"
                class="chat__shot-remove"
                title="移除截图"
                aria-label="移除截图"
                @click="removeImage(image.uid)"
              >
                <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                  <path stroke-linecap="round" d="M4.5 4.5l7 7M11.5 4.5l-7 7" />
                </svg>
              </button>
            </li>
          </ul>
          <ul v-if="attachmentItems.length" class="chat__upload-list">
            <li
              v-for="item in attachmentItems"
              :key="item.uid"
              class="chat__upload"
              :class="`chat__upload--${item.state}`"
            >
              <div class="chat__upload-main">
                <span class="chat__upload-name" :title="item.name">{{ item.name }}</span>
                <span class="text-muted">{{ formatSize(item.size) }} · {{ attachmentMeta(item) }}</span>
              </div>
              <div v-if="item.state === 'uploading'" class="chat__upload-bar">
                <span class="chat__upload-fill" :style="{ width: `${item.progress}%` }" />
              </div>
              <button
                v-else
                type="button"
                class="chat__upload-remove"
                @click="removeAttachment(item.uid)"
              >
                移除
              </button>
            </li>
          </ul>
          <ul v-if="selectedKbIds.length" class="chat__kb-chips">
            <li
              v-for="kb in selectedKbs"
              :key="kb.id"
              class="chat__kb-chip"
              :title="kb.description || kb.name"
            >
              <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
                <ellipse cx="8" cy="4" rx="5" ry="2" />
                <path d="M3 4v4c0 1.1 2.2 2 5 2s5-.9 5-2V4" />
                <path d="M3 8v4c0 1.1 2.2 2 5 2s5-.9 5-2V8" />
              </svg>
              <span class="chat__kb-chip-name">{{ kb.name }}</span>
              <button
                type="button"
                class="chat__kb-chip-remove"
                title="取消引用该知识库"
                aria-label="取消引用该知识库"
                @click="removeKb(kb.id)"
              >
                <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                  <path stroke-linecap="round" d="M4.5 4.5l7 7M11.5 4.5l-7 7" />
                </svg>
              </button>
            </li>
          </ul>
          <p v-if="kbIgnoredInFast" class="chat__kb-warn" role="status">
            <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
              <circle cx="8" cy="8" r="6" />
              <path stroke-linecap="round" d="M8 4.8v4M8 11.2h.01" />
            </svg>
            当前为快速模式，不会检索知识库；切换到「自动」或「深度」模式后才会引用已选知识库。
          </p>
          <el-input
            v-model="draft"
            type="textarea"
            :autosize="{ minRows: 1, maxRows: 8 }"
            class="chat__input"
            maxlength="4000"
            :disabled="loading || quotaExhausted"
            :placeholder="
              quotaExhausted
                ? '今日额度已用尽，暂时无法发送消息'
                : '输入问题，支持 Ctrl / ⌘ + V 粘贴截图；Enter 发送，Shift + Enter 换行'
            "
            @keydown.enter.exact.prevent="handleSend"
            @keydown.ctrl.enter.prevent="handleSend"
            @keydown.meta.enter.prevent="handleSend"
            @paste="handlePaste"
          />
          <div class="chat__composer-actions">
            <div class="chat__composer-left">
              <div class="chat__modes" role="group" aria-label="问答模式">
                <button
                  v-for="item in modeOptions"
                  :key="item.value"
                  type="button"
                  class="chat__mode"
                  :class="{ 'chat__mode--active': composeMode === item.value }"
                  :title="item.hint"
                  :disabled="!activeId || loading || streaming || modeSaving"
                  @click="changeMode(item.value)"
                >
                  {{ item.label }}
                </button>
              </div>
              <input
                ref="fileInputRef"
                type="file"
                accept=".pdf,.docx,.md,.txt"
                multiple
                hidden
                @change="handleFilePick"
              />
              <button
                type="button"
                class="chat__pill"
                :disabled="!activeId || loading"
                title="添加附件（pdf / docx / md / txt，单个 ≤ 50MB）"
                @click="pickFiles"
              >
                <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.5" aria-hidden="true">
                  <path
                    stroke-linecap="round"
                    stroke-linejoin="round"
                    d="M9.4 3.1 4.8 7.7a2.4 2.4 0 0 0 3.4 3.4l4.8-4.8a1.6 1.6 0 0 0-2.3-2.3L5.6 9a.8.8 0 0 0 1.1 1.1l3.9-3.9"
                  />
                </svg>
                附件
              </button>
              <button
                type="button"
                class="chat__pill"
                :class="{ 'chat__pill--on': selectedKbIds.length > 0 }"
                :disabled="!activeId || loading"
                :title="
                  selectedKbIds.length
                    ? `已引用 ${selectedKbIds.length} 个知识库，点击调整`
                    : '选择要引用的知识库，让回答基于你的文档'
                "
                @click="openKbDialog"
              >
                <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
                  <ellipse cx="8" cy="4" rx="5" ry="2" />
                  <path d="M3 4v4c0 1.1 2.2 2 5 2s5-.9 5-2V4" />
                  <path d="M3 8v4c0 1.1 2.2 2 5 2s5-.9 5-2V8" />
                </svg>
                知识库
                <span v-if="selectedKbIds.length" class="chat__pill-count">
                  {{ selectedKbIds.length }}
                </span>
              </button>
              <button
                type="button"
                class="chat__pill"
                :disabled="!activeId || loading || streaming"
                title="选择已发布的工作流，在对话中直接执行"
                @click="openWorkflowDialog"
              >
                <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
                  <rect x="2.2" y="2.8" width="4.2" height="3.4" rx="1" />
                  <rect x="9.6" y="2.8" width="4.2" height="3.4" rx="1" />
                  <rect x="5.9" y="10" width="4.2" height="3.4" rx="1" />
                  <path d="M4.3 6.2v1.4h7.4V6.2M8 7.6v2.4" stroke-linecap="round" />
                </svg>
                工作流
              </button>
            </div>
            <div class="chat__composer-buttons">
              <span class="chat__counter">{{ draft.length }}/4000</span>
              <el-select
                :model-value="composeModelId"
                class="chat__model-select"
                size="small"
                placeholder="自动选择"
                :loading="modelOptionsLoading"
                :disabled="!activeId || loading || streaming || modelSaving"
                @change="changeModel"
              >
                <el-option label="自动选择" value="" />
                <el-option
                  v-for="item in modelOptions"
                  :key="item.id"
                  :label="item.name"
                  :value="item.id"
                >
                  <span>{{ item.name }}</span>
                  <span
                    class="chat__model-tag"
                    :class="{ 'chat__model-tag--official': item.official }"
                  >
                    {{ item.official ? '官方' : '个人' }}
                  </span>
                  <span class="chat__mode-hint">{{ item.modelName }}</span>
                </el-option>
              </el-select>
              <el-button v-if="streaming" :loading="stopping" @click="handleStop">停止生成</el-button>
              <el-button v-else type="primary" :disabled="!canSend" @click="handleSend">发送</el-button>
            </div>
          </div>
          <p v-if="attachmentDragging" class="chat__drop-hint">
            松开即可上传（pdf / docx / md / txt，单个 ≤ 50MB，最多 5 个）
          </p>
        </div>

        <aside v-if="activeCitation" class="chat__citation-panel">
          <header class="chat__citation-panel-head">
            <span class="chat__citation-panel-title">
              [{{ activeCitation.citation.index }}] {{ activeCitation.citation.title }}
            </span>
            <el-button link size="small" @click="closeCitation">关闭</el-button>
          </header>
          <dl class="chat__citation-meta">
            <div v-if="activeCitation.citation.page" class="chat__citation-field">
              <dt>页码</dt>
              <dd>第 {{ activeCitation.citation.page }} 页</dd>
            </div>
            <div class="chat__citation-field">
              <dt>相似度</dt>
              <dd>{{ activeCitation.citation.score.toFixed(3) }}</dd>
            </div>
            <div v-if="activeCitation.citation.headingPath" class="chat__citation-field">
              <dt>标题路径</dt>
              <dd>{{ activeCitation.citation.headingPath }}</dd>
            </div>
            <div class="chat__citation-field">
              <dt>切片</dt>
              <dd class="chat__citation-chunk">{{ activeCitation.citation.chunkId || '未标注' }}</dd>
            </div>
          </dl>
          <p class="chat__citation-snippet">{{ activeCitation.citation.snippet }}</p>
          <div class="chat__citation-actions">
            <el-button
              size="small"
              type="primary"
              plain
              :loading="isLoading('chunk')"
              :disabled="!activeCitation.citation.chunkId || isLoading('chunk')"
              @click="run('chunk', () => openChunkDetail(activeCitation?.citation.chunkId ?? ''))"
            >
              查看原文
            </el-button>
          </div>
        </aside>
      </template>
    </section>

    <WorkspaceSidePanel
      v-if="conversation?.workspaceNodeId"
      v-model:open="workspacePanelOpen"
      :conversation-id="activeId"
      :root-folder-id="conversation.workspaceNodeId"
      :changes="pendingChanges"
      :loading="changesLoading"
      @refresh="refreshChanges(activeId)"
    />

    <el-dialog
      v-model="chunkDetailOpen"
      title="切片原文"
      width="720px"
      append-to-body
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <div v-if="chunkDetailLoading" class="chunk-dialog__state">正在加载切片原文…</div>
      <div v-else-if="chunkDetailError" class="chunk-dialog__state">{{ chunkDetailError }}</div>
      <template v-else-if="chunkDetail">
        <div class="chunk-dialog__meta">
          <span>{{ chunkDetail.docName || '未知文档' }}</span>
          <span>{{ chunkDetail.kbName }}</span>
          <span>{{ chunkPageLabel(chunkDetail) }}</span>
          <span>切片 #{{ chunkDetail.seq }}</span>
          <span>{{ chunkDetail.tokenCount }} token</span>
        </div>
        <p v-if="chunkDetail.headingPath" class="chunk-dialog__heading">
          {{ chunkDetail.headingPath }}
        </p>
        <pre class="chunk-dialog__content">{{ chunkDetail.content }}</pre>
        <div class="chunk-dialog__nav">
          <el-button
            size="small"
            :disabled="!chunkDetail.previous"
            @click="chunkDetail.previous && openChunkDetail(chunkDetail.previous.chunkId)"
          >
            上一片
          </el-button>
          <el-button
            size="small"
            :disabled="!chunkDetail.next"
            @click="chunkDetail.next && openChunkDetail(chunkDetail.next.chunkId)"
          >
            下一片
          </el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-model="shareOpen"
      title="分享会话"
      width="560px"
      append-to-body
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <div class="share-dialog">
        <p class="share-dialog__hint text-secondary">
          生成只读链接后，任何持有链接的人都能查看该会话的当前内容，不会暴露你的账号信息。
        </p>
        <div class="share-dialog__create">
          <el-select v-model="shareExpiresDays" class="share-dialog__select" :disabled="shareCreating">
            <el-option
              v-for="option in shareExpireOptions"
              :key="option.value"
              :label="option.label"
              :value="option.value"
            />
          </el-select>
          <el-button type="primary" size="small" :loading="shareCreating" @click="createShare">
            创建分享链接
          </el-button>
        </div>

        <el-alert v-if="shareError" :title="shareError" type="error" :closable="false" show-icon />

        <p v-if="sharesLoading" class="share-dialog__hint">加载中…</p>
        <p v-else-if="!shares.length" class="share-dialog__hint">还没有分享链接</p>
        <ul v-else class="share-dialog__list">
          <li v-for="item in shares" :key="item.id" class="share-dialog__item">
            <div class="share-dialog__row">
              <el-tag :type="item.active ? 'success' : 'info'" size="small">
                {{ item.revoked ? '已撤销' : item.active ? '有效' : '已过期' }}
              </el-tag>
              <span class="share-dialog__count">浏览 {{ item.viewCount }} 次</span>
              <span class="share-dialog__time text-muted">
                {{ item.expiresAt ? `到期 ${formatRelative(item.expiresAt)}` : '永久有效' }}
              </span>
            </div>
            <div class="share-dialog__row">
              <el-input class="share-dialog__link" :model-value="shareLink(item)" readonly />
              <el-button size="small" :disabled="!item.active" @click="copyShare(item)">复制</el-button>
              <el-button size="small" @click="toggleStats(item)">
                {{ shareStatsOpenId === item.id ? '收起统计' : '统计' }}
              </el-button>
              <el-button
                size="small"
                type="danger"
                plain
                :disabled="!item.active"
                :loading="shareRevokingId === item.id"
                @click="revokeShare(item)"
              >
                撤销
              </el-button>
            </div>
            <div v-if="shareStatsOpenId === item.id" class="share-dialog__stats">
              <p v-if="shareStatsLoadingId === item.id" class="share-dialog__hint">统计加载中…</p>
              <template v-else-if="statsFor(item.id)">
                <div class="share-dialog__stats-row">
                  <span>今日 {{ statsFor(item.id)?.todayViews }} 次</span>
                  <span>独立访客 {{ statsFor(item.id)?.uniqueVisitors }}</span>
                  <span>累计 {{ statsFor(item.id)?.totalViews }} 次</span>
                  <span class="share-dialog__time text-muted">
                    {{
                      statsFor(item.id)?.lastViewedAt
                        ? `最近 ${formatRelative(statsFor(item.id)?.lastViewedAt ?? 0)}`
                        : '暂无访问'
                    }}
                  </span>
                </div>
                <div class="share-dialog__bars">
                  <div
                    v-for="day in statsFor(item.id)?.days ?? []"
                    :key="day.date"
                    class="share-dialog__bar"
                    :title="`${day.date}：${day.views} 次 / ${day.visitors} 位访客`"
                  >
                    <span
                      class="share-dialog__bar-fill"
                      :style="{ height: barHeight(statsFor(item.id)!, day.views) }"
                    ></span>
                  </div>
                </div>
                <div v-if="(statsFor(item.id)?.sources.length ?? 0) > 0" class="share-dialog__sources">
                  <span class="share-dialog__subtitle">访问来源</span>
                  <ul class="share-dialog__source-list">
                    <li
                      v-for="source in statsFor(item.id)?.sources ?? []"
                      :key="source.source"
                      class="share-dialog__source"
                    >
                      <button
                        type="button"
                        class="share-dialog__source-head"
                        @click="toggleSourceTrend(item, source.source)"
                      >
                        <span class="share-dialog__source-name" :title="source.source">{{ source.source }}</span>
                        <span class="share-dialog__source-bar">
                          <span
                            class="share-dialog__source-fill"
                            :style="{ width: ratioText(source.ratio) }"
                          ></span>
                        </span>
                        <span class="share-dialog__source-meta text-muted">
                          {{ source.views }} 次 · {{ ratioText(source.ratio) }}
                        </span>
                        <span class="share-dialog__source-toggle">
                          {{ isSourceActive(item.id, source.source) ? '收起近 7 天' : '查看近 7 天' }}
                        </span>
                      </button>
                      <div
                        v-if="isSourceActive(item.id, source.source)"
                        class="share-dialog__source-trend"
                      >
                        <p v-if="shareSourceTrendLoadingId === item.id" class="share-dialog__hint">
                          趋势加载中…
                        </p>
                        <template v-else-if="trendFor(item.id, source.source)">
                          <div class="share-dialog__bars">
                            <div
                              v-for="day in trendFor(item.id, source.source)?.days ?? []"
                              :key="day.date"
                              class="share-dialog__bar"
                              :title="`${day.date}：${day.views} 次`"
                            >
                              <span
                                class="share-dialog__bar-fill"
                                :style="{
                                  height: sourceBarHeight(trendFor(item.id, source.source)!, day.views),
                                }"
                              ></span>
                            </div>
                          </div>
                          <span class="share-dialog__source-trend-total text-muted">
                            近 7 天合计 {{ trendFor(item.id, source.source)?.total ?? 0 }} 次
                          </span>
                        </template>
                      </div>
                    </li>
                  </ul>
                </div>
                <div class="share-dialog__views">
                  <el-button size="small" @click="toggleShareViews(item)">
                    {{ viewsFor(item.id) ? '收起访问明细' : '查看访问明细' }}
                  </el-button>
                  <template v-if="viewsFor(item.id)">
                    <p v-if="shareViewsLoadingId === item.id" class="share-dialog__hint">明细加载中…</p>
                    <p v-else-if="!(viewsFor(item.id)?.items.length)" class="share-dialog__hint">暂无访问明细</p>
                    <ul v-else class="share-dialog__view-list">
                      <li v-for="view in viewsFor(item.id)?.items ?? []" :key="view.id" class="share-dialog__view">
                        <span class="share-dialog__view-time">
                          {{ view.viewedAt ? formatDateTime(view.viewedAt) : '—' }}
                        </span>
                        <span class="share-dialog__view-ip">{{ view.ip || '未知 IP' }}</span>
                        <span class="share-dialog__view-src text-muted" :title="view.referer || '直接访问'">
                          {{ view.referer || '直接访问' }}
                        </span>
                      </li>
                    </ul>
                    <el-button
                      v-if="(viewsFor(item.id)?.items.length ?? 0) < (viewsFor(item.id)?.total ?? 0)"
                      size="small"
                      :loading="shareViewsLoadingId === item.id"
                      @click="loadShareViews(item, (viewsFor(item.id)?.page ?? 1) + 1, activeShareSource[item.id])"
                    >
                      加载更多（剩余
                      {{ (viewsFor(item.id)?.total ?? 0) - (viewsFor(item.id)?.items.length ?? 0) }} 条）
                    </el-button>
                  </template>
                </div>
              </template>
            </div>
          </li>
        </ul>
      </div>
    </el-dialog>

    <el-dialog
      v-model="kbDialogOpen"
      width="560px"
      class="chat__kb-dialog"
      append-to-body
      align-center
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <template #header>
        <div class="chat__kb-dialog-head">
          <div class="chat__kb-dialog-title">
            <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
              <ellipse cx="8" cy="4" rx="5" ry="2" />
              <path d="M3 4v4c0 1.1 2.2 2 5 2s5-.9 5-2V4" />
              <path d="M3 8v4c0 1.1 2.2 2 5 2s5-.9 5-2V8" />
            </svg>
            <span>选择知识库</span>
          </div>
          <p class="chat__kb-dialog-sub">
            回答将优先基于所选知识库的文档并给出引用；不选择则按通用对话处理
          </p>
        </div>
      </template>
      <div class="chat__kb-dialog-body">
        <div class="chat__kb-search">
          <el-input
            v-model="kbKeyword"
            size="small"
            clearable
            placeholder="搜索知识库名称或描述"
          />
          <span
            class="chat__kb-counter"
            :class="{ 'chat__kb-counter--full': kbDraftIds.length >= KB_MAX }"
          >
            {{ kbDraftIds.length }}/{{ KB_MAX }}
          </span>
        </div>
        <div v-if="kbLoading" class="chat__kb-state">知识库加载中…</div>
        <ul v-else-if="kbFiltered.length" class="chat__kb-list">
          <li v-for="kb in kbFiltered" :key="kb.id">
            <button
              type="button"
              class="chat__kb-item"
              :class="{
                'chat__kb-item--active': kbDraftIds.includes(kb.id),
                'chat__kb-item--locked': !kbDraftIds.includes(kb.id) && kbDraftIds.length >= KB_MAX,
              }"
              @click="toggleDraftKb(kb.id)"
            >
              <span class="chat__kb-check">
                <svg
                  v-if="kbDraftIds.includes(kb.id)"
                  viewBox="0 0 16 16"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2.2"
                  aria-hidden="true"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" d="M3.5 8.4l3 3 6-6.6" />
                </svg>
              </span>
              <span class="chat__kb-item-main">
                <span class="chat__kb-item-title">
                  <span class="chat__kb-item-name">{{ kb.name }}</span>
                  <span class="chat__kb-item-badge">
                    {{ kb.visibility === 'public' ? '公开' : '私有' }}
                  </span>
                  <span v-if="kb.status === 'rebuilding'" class="chat__kb-item-badge chat__kb-item-badge--warn">
                    重建中
                  </span>
                </span>
                <span class="chat__kb-item-desc">{{ kb.description || '暂无描述' }}</span>
                <span class="chat__kb-item-meta">
                  {{ kb.docCount }} 篇文档 · {{ kb.chunkCount }} 个切片
                </span>
              </span>
            </button>
          </li>
        </ul>
        <div v-else class="chat__kb-state">
          {{
            kbKeyword
              ? '没有匹配的知识库'
              : '还没有可用的知识库，先到「知识库」页面创建并上传文档'
          }}
        </div>
      </div>
      <template #footer>
        <div class="chat__kb-dialog-footer">
          <el-button link :disabled="!kbDraftIds.length" @click="clearDraftKb">
            清空选择
          </el-button>
          <span class="chat__kb-dialog-gap" />
          <el-button @click="kbDialogOpen = false">取消</el-button>
          <el-button type="primary" @click="confirmKbSelection">确定</el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-model="workflowDialogOpen"
      width="600px"
      class="chat__workflow-dialog"
      append-to-body
      align-center
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <template #header>
        <div class="chat__kb-dialog-head">
          <div class="chat__kb-dialog-title">
            <svg viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
              <rect x="2.2" y="2.8" width="4.2" height="3.4" rx="1" />
              <rect x="9.6" y="2.8" width="4.2" height="3.4" rx="1" />
              <rect x="5.9" y="10" width="4.2" height="3.4" rx="1" />
              <path d="M4.3 6.2v1.4h7.4V6.2M8 7.6v2.4" stroke-linecap="round" />
            </svg>
            <span>执行工作流</span>
          </div>
          <p class="chat__kb-dialog-sub">
            这里只显示已发布的工作流；草稿请先在工作流页面发布后再执行
          </p>
        </div>
      </template>
      <div class="chat__kb-dialog-body">
        <div class="chat__kb-search">
          <el-input
            v-model="workflowFilter"
            size="small"
            clearable
            placeholder="搜索工作流名称或描述"
          />
        </div>
        <div v-if="workflowLoading" class="chat__kb-state">工作流加载中…</div>
        <ul v-else-if="workflowFiltered.length" class="chat__kb-list">
          <li v-for="item in workflowFiltered" :key="item.id">
            <button
              type="button"
              class="chat__kb-item"
              :class="{ 'chat__kb-item--active': item.id === workflowSelectedId }"
              @click="workflowSelectedId = item.id"
            >
              <span class="chat__kb-check">
                <svg
                  v-if="item.id === workflowSelectedId"
                  viewBox="0 0 16 16"
                  fill="none"
                  stroke="currentColor"
                  stroke-width="2.2"
                  aria-hidden="true"
                >
                  <path stroke-linecap="round" stroke-linejoin="round" d="M3.5 8.4l3 3 6-6.6" />
                </svg>
              </span>
              <span class="chat__kb-item-main">
                <span class="chat__kb-item-title">
                  <span class="chat__kb-item-name">{{ item.name }}</span>
                  <span class="chat__kb-item-badge">v{{ item.version }}</span>
                </span>
                <span class="chat__kb-item-desc">{{ item.description || '暂无描述' }}</span>
                <span class="chat__kb-item-meta">{{ item.nodeCount }} 个节点</span>
              </span>
            </button>
          </li>
        </ul>
        <div v-else class="chat__kb-state">
          {{
            workflowFilter
              ? '没有匹配的工作流'
              : '还没有已发布的工作流，请先到「工作流」页面发布后再试'
          }}
        </div>
        <div v-if="workflowSelected" class="chat__workflow-inputs">
          <span class="chat__workflow-inputs-label">输入参数（可选，JSON 对象）</span>
          <el-input
            v-model="workflowInputsText"
            type="textarea"
            :autosize="{ minRows: 3, maxRows: 6 }"
            placeholder='例如 {"topic":"AI 助手","language":"zh"}'
          />
        </div>
      </div>
      <template #footer>
        <div class="chat__kb-dialog-footer">
          <span class="chat__kb-dialog-gap" />
          <el-button @click="workflowDialogOpen = false">取消</el-button>
          <el-button
            type="primary"
            :disabled="!workflowSelected || workflowLoading"
            @click="handleWorkflowInvoke"
          >
            执行
          </el-button>
        </div>
      </template>
    </el-dialog>

    <el-dialog
      v-model="imagePreviewOpen"
      :title="imagePreview?.name || '截图预览'"
      width="auto"
      class="image-preview-dialog"
      append-to-body
      align-center
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <img
        v-if="imagePreview"
        class="image-preview-dialog__img"
        :src="imagePreview.dataUrl"
        :alt="imagePreview.name"
      />
    </el-dialog>
  </div>
</template>

<style scoped>
.chat {
  position: relative;
  display: flex;
  height: 100%;
  min-height: 0;
}

.chat__main {
  --chat-column: 880px;
  --chat-gutter: clamp(14px, 3vw, 28px);
  position: relative;
  flex: 1 1 auto;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background-color: var(--ah-color-bg);
  background-image: radial-gradient(
    900px 380px at 50% -180px,
    var(--ah-color-brand-soft),
    transparent 72%
  );
}

/* 会话列表完全收起后的贴边展开按钮 */
.chat__conv-handle {
  position: absolute;
  left: 0;
  top: 12px;
  z-index: 6;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 34px;
  padding: 0;
  border: 1px solid var(--ah-color-border);
  border-left: none;
  border-radius: 0 var(--ah-radius-md) var(--ah-radius-md) 0;
  background: var(--ah-color-bg-elevated);
  color: var(--ah-color-text-secondary);
  cursor: pointer;
  box-shadow: var(--ah-shadow-sm);
  transition:
    color var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease);
}

.chat__conv-handle:hover {
  color: var(--ah-color-brand);
  background: var(--ah-color-card);
}

/* 会话列表收起后，标题左侧让出贴边按钮的宽度，避免按钮压住会话名 */
.chat__head.chat__head--collapsed {
  padding-left: calc(var(--ah-space-5) + 34px);
}

.chat__empty {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--ah-space-3);
  padding: var(--ah-space-8) var(--ah-space-6);
  text-align: center;
}

.chat__title {
  font-size: 26px;
  line-height: 36px;
  font-weight: 650;
  letter-spacing: -0.02em;
  background: linear-gradient(120deg, var(--ah-color-brand), var(--ah-color-brand-hover));
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
}

.chat__desc {
  max-width: 560px;
  line-height: 1.7;
}

.chat__examples {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-2);
}

.chat__example {
  padding: 6px 14px;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  box-shadow: var(--ah-shadow-xs);
  cursor: not-allowed;
}

.chat__head {
  position: relative;
  z-index: 3;
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-3);
  padding: 14px var(--chat-gutter);
  background: var(--ah-color-topbar);
  backdrop-filter: blur(14px);
  border-bottom: 1px solid var(--ah-color-border);
  box-shadow: 0 1px 12px -8px rgba(15, 23, 42, 0.18);
  transition: background-color var(--ah-duration) var(--ah-ease);
}

.chat__head-main {
  min-width: 0;
}

.chat__head-title {
  overflow: hidden;
  font-size: var(--ah-font-size-lg);
  line-height: 24px;
  font-weight: 600;
  letter-spacing: -0.01em;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat__head-meta {
  font-size: var(--ah-font-size-xs);
}

.chat__head-route {
  display: inline-block;
  margin-left: var(--ah-space-2);
  padding: 0 8px;
  font-size: var(--ah-font-size-xs);
  line-height: 18px;
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  border-radius: var(--ah-radius-full);
}

.chat__head-actions {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: 2px;
  padding: 3px;
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: calc(var(--ah-radius-md) + 2px);
}

/* 头部工具按钮：统一 30px 方形热区，图标化后更贴合工具型产品 */
.chat__tool {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  padding: 0;
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: none;
  border-radius: var(--ah-radius-sm);
  cursor: pointer;
  transition:
    color var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease),
    transform var(--ah-duration-fast) var(--ah-ease-spring);
}

.chat__tool:hover {
  color: var(--ah-color-brand);
  background: var(--ah-color-card);
}

.chat__tool:active {
  transform: scale(0.94);
}

.chat__tool--on {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
}

.chat__tool--busy {
  pointer-events: none;
  opacity: 0.55;
}

.chat__tool-badge {
  position: absolute;
  top: -3px;
  right: -3px;
  min-width: 14px;
  height: 14px;
  padding: 0 3px;
  font-size: 10px;
  line-height: 14px;
  font-variant-numeric: tabular-nums;
  color: var(--ah-color-brand-contrast, #fff);
  text-align: center;
  background: var(--ah-color-brand);
  border-radius: 999px;
}

.chat__tool-divider {
  width: 1px;
  height: 16px;
  margin: 0 2px;
  background: var(--ah-color-border);
}

.share-dialog {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.share-dialog__hint {
  margin: 0;
  font-size: var(--ah-font-size-sm);
}

.share-dialog__create {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.share-dialog__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.share-dialog__item {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-2);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.share-dialog__row {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.share-dialog__count,
.share-dialog__time {
  font-size: var(--ah-font-size-xs);
}

.share-dialog__count {
  color: var(--ah-color-text-secondary);
}

.share-dialog__time {
  margin-left: auto;
}

.share-dialog__link {
  flex: 1 1 auto;
  min-width: 0;
}

.share-dialog__stats {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-2);
  border-radius: var(--ah-radius-sm);
  background: var(--ah-color-bg);
}

.share-dialog__stats-row {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.share-dialog__bars {
  display: flex;
  align-items: flex-end;
  gap: 4px;
  height: 48px;
}

.share-dialog__bar {
  flex: 1 1 0;
  display: flex;
  align-items: flex-end;
  height: 100%;
  border-radius: 2px;
  background: transparent;
}

.share-dialog__bar-fill {
  width: 100%;
  border-radius: 2px;
  background: var(--ah-color-brand);
  opacity: 0.75;
}

.share-dialog__subtitle {
  font-size: var(--ah-font-size-xs);
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.share-dialog__source-list,
.share-dialog__view-list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  margin: 0;
  padding: 0;
  list-style: none;
}

.share-dialog__source {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  font-size: var(--ah-font-size-xs);
}

.share-dialog__source-head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  width: 100%;
  padding: 2px 0;
  font-size: inherit;
  color: inherit;
  text-align: left;
  background: none;
  border: none;
  cursor: pointer;
}

.share-dialog__source-head:hover .share-dialog__source-name {
  color: var(--ah-color-brand);
}

.share-dialog__source-name {
  flex: 0 0 32%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--ah-color-text-secondary);
}

.share-dialog__source-toggle {
  flex: 0 0 auto;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
}

.share-dialog__source-trend {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  padding: 0 4px 0 8px;
}

.share-dialog__source-trend .share-dialog__bars {
  height: 36px;
}

.share-dialog__source-trend-total {
  font-size: var(--ah-font-size-xs);
}

.share-dialog__source-bar {
  flex: 1 1 auto;
  height: 6px;
  border-radius: 3px;
  background: var(--ah-color-bg-elevated);
  overflow: hidden;
}

.share-dialog__source-fill {
  display: block;
  height: 100%;
  border-radius: 3px;
  background: var(--ah-color-brand);
  opacity: 0.7;
}

.share-dialog__source-meta {
  flex: 0 0 auto;
  font-size: var(--ah-font-size-xs);
}

.share-dialog__views {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--ah-space-1);
}

.share-dialog__view {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.share-dialog__view-time {
  flex: 0 0 auto;
}

.share-dialog__view-ip {
  flex: 0 0 auto;
  font-family: var(--ah-font-family-mono, monospace);
}

.share-dialog__view-src {
  flex: 1 1 auto;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat__search {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-3) var(--ah-space-5);
  border-bottom: 1px solid var(--ah-color-border);
  background: var(--ah-color-bg-elevated);
}

.chat__search-bar {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.chat__search-hint {
  margin: 0;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-xs);
}

.chat__search-list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  max-height: 200px;
  margin: 0;
  padding: 0;
  overflow-y: auto;
  list-style: none;
}

.chat__search-hit {
  display: flex;
  align-items: baseline;
  gap: var(--ah-space-2);
  width: 100%;
  padding: var(--ah-space-2);
  border: 1px solid transparent;
  border-radius: var(--ah-radius-sm);
  background: transparent;
  color: var(--ah-color-text);
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  text-align: left;
  cursor: pointer;
}

.chat__search-hit:hover {
  border-color: var(--ah-color-border);
  background: var(--ah-color-brand-soft);
}

.chat__search-role {
  flex: 0 0 auto;
  padding: 0 6px;
  border-radius: 999px;
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
}

.chat__search-snippet {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat__search-time {
  flex: 0 0 auto;
  font-size: var(--ah-font-size-xs);
}

.chat__scroll {
  flex: 1 1 auto;
  min-height: 0;
  padding: var(--ah-space-5) var(--chat-gutter) var(--ah-space-2);
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
  scrollbar-color: var(--ah-color-border-strong) transparent;
}

.chat__scroll::-webkit-scrollbar {
  width: 8px;
}

.chat__scroll::-webkit-scrollbar-thumb {
  background: var(--ah-color-border-strong);
  border: 2px solid transparent;
  border-radius: 999px;
  background-clip: padding-box;
}

.chat__scroll::-webkit-scrollbar-thumb:hover {
  background: var(--ah-color-text-muted);
  background-clip: padding-box;
}

/* 消息统一落在居中内容列内，宽屏不再贴着左边缘 */
.chat__scroll > * {
  width: 100%;
  max-width: var(--chat-column);
  margin-right: auto;
  margin-left: auto;
}

.chat__alert {
  margin-bottom: var(--ah-space-3);
}

.chat__alert-body {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--ah-space-2);
}

.chat__alert-trace {
  color: var(--ah-color-text-muted);
  font-size: 12px;
}

.chat__alert-retry {
  margin-left: auto;
}

.chat__hint {
  padding: var(--ah-space-8) 0;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.chat__older {
  display: flex;
  justify-content: center;
  margin-bottom: var(--ah-space-3);
}

/* 右侧问答轮次导航：滚动时高亮，点击跳转 */
.chat__turns {
  position: absolute;
  top: 76px;
  right: 6px;
  bottom: 200px;
  z-index: 4;
  display: flex;
  align-items: center;
  padding: 6px 0;
  pointer-events: none;
}

.chat__turns-track {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  max-height: 100%;
  padding: 8px 3px;
  overflow-y: auto;
  background: var(--ah-color-topbar);
  border: 1px solid var(--ah-color-border);
  border-radius: 999px;
  box-shadow: var(--ah-shadow-sm);
  backdrop-filter: blur(10px);
  pointer-events: auto;
  scrollbar-width: none;
}

.chat__turns-track::-webkit-scrollbar {
  display: none;
}

.chat__turn-dot {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 14px;
  padding: 0;
  border: none;
  background: transparent;
  cursor: pointer;
}

.chat__turn-dot-mark {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--ah-color-text-muted);
  opacity: 0.4;
  transition:
    width var(--ah-duration-fast) var(--ah-ease),
    height var(--ah-duration-fast) var(--ah-ease),
    opacity var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease);
}

.chat__turn-dot:hover .chat__turn-dot-mark {
  opacity: 0.9;
  transform: scale(1.2);
}

.chat__turn-dot--active .chat__turn-dot-mark {
  width: 8px;
  height: 8px;
  background: var(--ah-color-brand);
  opacity: 1;
  box-shadow: 0 0 0 3px var(--ah-color-brand-soft);
}

@media (max-width: 900px) {
  .chat__turns {
    display: none;
  }
}

.chat__row {
  display: flex;
  margin-bottom: 18px;
}

/* 只给最新一条做入场动画，切换会话时不会整屏同时位移 */
.chat__row:last-child {
  animation: chat-row-in var(--ah-duration) var(--ah-ease-out) both;
}

.chat__row--user {
  justify-content: flex-end;
}

.chat__row--hit .chat__bubble {
  border-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  box-shadow: 0 0 0 2px var(--ah-color-brand-soft);
}

.chat__bubble {
  max-width: min(720px, 86%);
  padding: 14px 16px;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: 18px 18px 18px 6px;
  box-shadow: var(--ah-shadow-xs);
  transition:
    box-shadow var(--ah-duration) var(--ah-ease),
    border-color var(--ah-duration) var(--ah-ease);
}

/* 助手消息：全宽轻量卡片，边界清晰又不厚重 */
.chat__row--assistant .chat__bubble {
  flex: 1 1 auto;
  max-width: 100%;
  padding: 16px 18px;
  background: var(--ah-color-card);
  border-color: var(--ah-color-border);
  border-radius: 18px;
  box-shadow: var(--ah-shadow-xs);
}

.chat__row--assistant .chat__bubble:hover {
  border-color: var(--ah-color-border-strong);
  box-shadow: var(--ah-shadow-sm);
}

.chat__row--assistant .chat__content {
  line-height: 1.8;
}

.chat__row--user .chat__bubble {
  max-width: min(680px, 82%);
  padding: 12px 16px;
  background: linear-gradient(135deg, var(--ah-color-brand-soft), var(--ah-color-card));
  border-color: var(--ah-color-brand-soft);
  border-radius: 18px 18px 6px 18px;
}

.chat__row--user .chat__meta {
  color: var(--ah-color-text-muted);
}

/* 流式输出时的光标，让「正在写」这件事一眼可见 */
.chat__caret {
  display: inline-block;
  width: 2px;
  height: 1.05em;
  margin-left: 2px;
  vertical-align: text-bottom;
  background: var(--ah-color-brand);
  border-radius: 2px;
  animation: chat-caret-blink 1.1s steps(1, end) infinite;
}

@keyframes chat-row-in {
  from {
    opacity: 0;
    transform: translateY(6px);
  }

  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@keyframes chat-caret-blink {
  0%,
  49% {
    opacity: 1;
  }

  50%,
  100% {
    opacity: 0;
  }
}

.chat__content {
  font-size: var(--ah-font-size-base);
  line-height: var(--ah-line-height-base);
  color: var(--ah-color-text);
  word-break: break-word;
}

.chat__row--user .chat__content {
  white-space: pre-wrap;
}

.chat__pending {
  color: var(--ah-color-text-secondary);
}

.chat__citations {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: var(--ah-space-3) 0 0;
  padding: 10px 12px;
  list-style: none;
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: 12px;
}

.chat__citation {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  width: 100%;
  padding: 2px 0;
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  text-align: left;
  background: transparent;
  border: none;
  border-radius: var(--ah-radius-sm);
  cursor: pointer;
  transition: color var(--ah-duration-fast) var(--ah-ease);
}

.chat__citation:hover .chat__citation-title {
  color: var(--ah-color-brand);
}

.chat__citation-index {
  flex: 0 0 auto;
  color: var(--ah-color-brand);
  font-weight: 600;
}

.chat__citation-title {
  overflow: hidden;
  color: var(--ah-color-text);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.chat__tag {
  padding: 1px 8px;
  line-height: 18px;
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
}

.chat__version {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 0 var(--ah-space-1);
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-sm);
  cursor: pointer;
}

.chat__version:hover {
  color: var(--ah-color-brand);
  border-color: var(--ah-color-brand);
}

.chat__version--on {
  opacity: 0.6;
  cursor: progress;
}

.chat__version-caret {
  font-size: 10px;
  line-height: 1;
}

.chat__version-item {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
}

.chat__version-item--on {
  font-weight: 600;
}

.chat__version-no {
  font-variant-numeric: tabular-nums;
}

.chat__version-active {
  color: var(--ah-color-brand);
}

.chat__time {
  font-variant-numeric: tabular-nums;
}

/* 任务类回答的完成标记，让用户一眼确认执行结束 */
.chat__done {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 8px 1px 6px;
  line-height: 18px;
  color: var(--ah-color-success);
  background: rgba(21, 128, 61, 0.1);
  border: 1px solid rgba(21, 128, 61, 0.22);
  border-radius: var(--ah-radius-full);
}

.chat__done svg {
  width: 11px;
  height: 11px;
}

.chat__actions {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  margin-top: var(--ah-space-2);
  padding-top: var(--ah-space-2);
  border-top: 1px solid var(--ah-color-border);
  opacity: 0.72;
  transition: opacity var(--ah-duration) var(--ah-ease);
}

.chat__row--assistant .chat__bubble:hover .chat__actions,
.chat__row--assistant .chat__bubble:focus-within .chat__actions {
  opacity: 1;
}

.chat__actions :deep(.el-button) {
  font-size: var(--ah-font-size-xs);
}

.chat__feedback {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 8px;
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--ah-radius-full);
  cursor: pointer;
  transition:
    color var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease),
    border-color var(--ah-duration-fast) var(--ah-ease);
}

.chat__feedback svg {
  width: 13px;
  height: 13px;
}

.chat__feedback:hover:not(:disabled) {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
}

.chat__feedback:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}

.chat__feedback--up {
  color: var(--ah-color-brand);
  font-weight: 600;
  background: var(--ah-color-brand-soft);
  border-color: var(--ah-color-brand-soft);
}

.chat__feedback--down {
  color: var(--ah-color-warning, #f59e0b);
  font-weight: 600;
  background: rgba(245, 158, 11, 0.12);
  border-color: rgba(245, 158, 11, 0.25);
}

.chat__composer {
  flex: 0 0 auto;
  width: calc(100% - var(--chat-gutter) * 2);
  max-width: var(--chat-column);
  margin: var(--ah-space-2) auto var(--ah-space-4);
  padding: 12px 14px 10px;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: 20px;
  box-shadow: var(--ah-shadow-md);
  transition:
    border-color var(--ah-duration) var(--ah-ease),
    box-shadow var(--ah-duration) var(--ah-ease);
}

/* 输入时抬起焦点环，让当前编辑区域更明确 */
.chat__composer:focus-within {
  border-color: var(--ah-color-brand);
  box-shadow:
    0 0 0 3px var(--ah-color-brand-soft),
    var(--ah-shadow-md);
}

.chat__input {
  width: 100%;
  resize: none;
}

.chat__input :deep(.el-textarea__inner) {
  padding: 0;
  border: none;
  background: transparent;
  box-shadow: none !important;
  font-size: var(--ah-font-size-base);
  line-height: 1.65;
  color: var(--ah-color-text);
}

.chat__input :deep(.el-textarea__inner)::placeholder {
  color: var(--ah-color-text-muted);
}

.chat__composer-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: var(--ah-space-2) var(--ah-space-3);
  margin-top: var(--ah-space-1);
  font-size: var(--ah-font-size-xs);
  white-space: nowrap;
}

.chat__composer-buttons {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  margin-left: auto;
}

.chat__counter {
  flex: none;
  font-size: var(--ah-font-size-xs);
  line-height: 18px;
  color: var(--ah-color-text-muted);
  white-space: nowrap;
}

.chat__composer--drag {
  border-color: var(--ah-color-brand);
  box-shadow: 0 0 0 2px var(--ah-color-brand-soft);
}

.chat__composer-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
  min-width: 0;
}

/* 输入区工具按钮：附件与知识库共用同一套胶囊样式（与头部 30px 图标按钮区分） */
.chat__pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  width: auto;
  height: auto;
  min-height: 22px;
  padding: 3px 10px;
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  line-height: 16px;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  cursor: pointer;
  transition:
    color var(--ah-duration-fast) var(--ah-ease),
    border-color var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease);
}

.chat__pill svg {
  width: 13px;
  height: 13px;
  flex: none;
}

.chat__pill:hover:not(:disabled) {
  color: var(--ah-color-brand);
  border-color: var(--ah-color-brand);
}

.chat__pill--on {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  border-color: var(--ah-color-brand);
}

.chat__pill:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}

.chat__pill-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  font-size: 10px;
  font-weight: 600;
  line-height: 1;
  color: var(--ah-color-brand-contrast, #fff);
  background: var(--ah-color-brand);
  border-radius: var(--ah-radius-full);
}

/* 输入框上方：已选知识库胶囊 */
.chat__kb-chips {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-1);
  margin: 0 0 var(--ah-space-2);
  padding: 0;
  list-style: none;
}

.chat__kb-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  max-width: 220px;
  padding: 2px 4px 2px 8px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  border: 1px solid transparent;
  border-radius: var(--ah-radius-full);
}

.chat__kb-chip svg {
  width: 12px;
  height: 12px;
  flex: none;
}

.chat__kb-chip-name {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat__kb-chip-remove {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  flex: none;
  padding: 0;
  color: inherit;
  background: transparent;
  border: none;
  border-radius: 50%;
  cursor: pointer;
  opacity: 0.7;
  transition:
    opacity var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease);
}

.chat__kb-chip-remove svg {
  width: 10px;
  height: 10px;
}

.chat__kb-chip-remove:hover {
  opacity: 1;
  background: rgba(14, 116, 144, 0.16);
}

/* 快速模式与已选知识库冲突时的行内提示 */
.chat__kb-warn {
  display: flex;
  align-items: center;
  gap: 5px;
  margin: 0 0 var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  line-height: 1.4;
  color: var(--ah-color-warning);
}

.chat__kb-warn svg {
  width: 13px;
  height: 13px;
  flex: none;
}

/* 问答模式分段按钮与独立的模型选择下拉，二者互不影响 */
.chat__modes {
  display: flex;
  gap: 2px;
  padding: 2px;
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
}

.chat__mode {
  padding: 2px 10px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: none;
  border-radius: var(--ah-radius-full);
  cursor: pointer;
  transition:
    color var(--ah-duration-fast) var(--ah-ease),
    background var(--ah-duration-fast) var(--ah-ease),
    box-shadow var(--ah-duration-fast) var(--ah-ease);
}

.chat__mode:hover:not(:disabled) {
  color: var(--ah-color-brand);
}

.chat__mode--active {
  color: var(--ah-color-brand-contrast, #fff);
  background: var(--ah-color-brand);
  box-shadow: 0 2px 8px -4px rgba(14, 116, 144, 0.7);
}

.chat__mode:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}

.chat__model-select {
  flex: none;
  width: 116px;
}

.chat__model-select :deep(.el-select__selected-item) {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat__model-select :deep(.el-select__wrapper) {
  background: var(--ah-color-card-muted);
  box-shadow: none;
  border-radius: var(--ah-radius-full);
}

.chat__mode-hint {
  float: right;
  margin-left: var(--ah-space-3);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.chat__model-tag {
  margin-left: var(--ah-space-2);
  padding: 0 6px;
  font-size: 11px;
  line-height: 16px;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-bg);
  border-radius: var(--ah-radius-full);
}

.chat__model-tag--official {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
}

/* 发送区顶部：粘贴截图的缩略图队列 */
.chat__shots {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
  margin: 0 0 var(--ah-space-2);
  padding: 0;
  list-style: none;
}

.chat__shot {
  position: relative;
  width: 56px;
  height: 56px;
}

.chat__shot-preview {
  display: block;
  width: 100%;
  height: 100%;
  padding: 0;
  overflow: hidden;
  background: var(--ah-color-bg);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  cursor: zoom-in;
  transition:
    border-color var(--ah-duration-fast) var(--ah-ease),
    transform var(--ah-duration-fast) var(--ah-ease-spring);
}

.chat__shot-preview:hover {
  border-color: var(--ah-color-brand);
  transform: translateY(-1px);
}

.chat__shot-preview img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.chat__shot-remove {
  position: absolute;
  top: -6px;
  right: -6px;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  padding: 0;
  color: #ffffff;
  background: var(--ah-color-text-secondary);
  border: 2px solid var(--ah-color-card);
  border-radius: 50%;
  cursor: pointer;
  transition: background-color var(--ah-duration-fast) var(--ah-ease);
}

.chat__shot-remove svg {
  width: 10px;
  height: 10px;
}

.chat__shot-remove:hover {
  background: var(--ah-color-danger, #d9534f);
}

/* 消息气泡内：已发送截图的缩略图 */
.chat__msg-shots {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
  margin: 0 0 var(--ah-space-2);
  padding: 0;
  list-style: none;
}

.chat__msg-shot {
  display: block;
  width: 112px;
  height: 80px;
  padding: 0;
  overflow: hidden;
  background: var(--ah-color-bg);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  cursor: zoom-in;
  transition: border-color var(--ah-duration-fast) var(--ah-ease);
}

.chat__msg-shot:hover {
  border-color: var(--ah-color-brand);
}

.chat__msg-shot img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.chat__upload-list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  margin: 0 0 var(--ah-space-2);
  padding: 0;
  list-style: none;
}

.chat__upload {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  padding: var(--ah-space-1) var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  background: var(--ah-color-bg);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-sm);
}

.chat__upload--error {
  border-color: var(--ah-color-danger);
}

.chat__upload-main {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  min-width: 0;
}

.chat__upload-name {
  overflow: hidden;
  color: var(--ah-color-text);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat__upload-bar {
  flex: 0 0 96px;
  height: 4px;
  overflow: hidden;
  background: var(--ah-color-border);
  border-radius: 999px;
}

.chat__upload-fill {
  display: block;
  height: 100%;
  background: var(--ah-color-brand);
  transition: width 0.2s ease;
}

.chat__upload-remove {
  flex: 0 0 auto;
  padding: 0;
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: none;
  cursor: pointer;
}

.chat__upload-remove:hover {
  color: var(--ah-color-danger);
}

.chat__drop-hint {
  margin: var(--ah-space-2) 0 0;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
  text-align: center;
}

.chat__files {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-1);
  margin: 0 0 var(--ah-space-2);
  padding: 0;
  list-style: none;
}

.chat__file {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  padding: 0 var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-bg);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-sm);
}

.chat__file-name {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat__stall {
  flex: 0 0 auto;
  padding: 0 var(--chat-gutter) var(--ah-space-2);
}

.chat__stall > * {
  max-width: var(--chat-column);
  margin-right: auto;
  margin-left: auto;
}

.chat__citation-panel {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  z-index: 10;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  width: min(320px, 86%);
  padding: var(--ah-space-3);
  overflow-y: auto;
  background: var(--ah-color-bg-elevated);
  border-left: 1px solid var(--ah-color-border);
  box-shadow: var(--ah-shadow-lg);
}

.chat__citation-panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.chat__citation-panel-title {
  min-width: 0;
  word-break: break-word;
}

.chat__citation-meta {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  margin: 0;
  font-size: var(--ah-font-size-xs);
}

.chat__citation-field {
  display: flex;
  gap: var(--ah-space-2);
}

.chat__citation-field dt {
  flex: 0 0 56px;
  color: var(--ah-color-text-secondary);
}

.chat__citation-field dd {
  margin: 0;
  word-break: break-word;
}

.chat__citation-snippet {
  margin: 0;
  padding: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  line-height: 20px;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-bg);
  border-radius: var(--ah-radius-md);
  white-space: pre-wrap;
}

.chat__citation-chunk {
  font-family: var(--ah-font-mono, monospace);
  font-size: 11px;
  word-break: break-all;
}

.chat__citation-actions {
  display: flex;
  justify-content: flex-end;
}

.chunk-dialog__state {
  padding: var(--ah-space-4);
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  text-align: center;
}

.chunk-dialog__meta {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.chunk-dialog__heading {
  margin: var(--ah-space-2) 0 0;
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.chunk-dialog__content {
  max-height: 46vh;
  margin: var(--ah-space-2) 0 0;
  padding: var(--ah-space-3);
  overflow: auto;
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  line-height: 20px;
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--ah-color-bg);
  border-radius: var(--ah-radius-md);
}

/* 知识库选择弹窗：头部说明 + 可搜索多选列表 */
.chat__kb-dialog-head {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding-right: var(--ah-space-6);
}

.chat__kb-dialog-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--ah-font-size-lg, 16px);
  font-weight: 600;
  color: var(--ah-color-text);
}

.chat__kb-dialog-title svg {
  width: 16px;
  height: 16px;
  color: var(--ah-color-brand);
}

.chat__kb-dialog-sub {
  margin: 0;
  font-size: var(--ah-font-size-xs);
  line-height: 18px;
  color: var(--ah-color-text-muted);
}

.chat__kb-search {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  margin-bottom: var(--ah-space-2);
}

.chat__kb-search :deep(.el-input) {
  flex: 1 1 auto;
}

.chat__kb-counter {
  flex: none;
  padding: 2px 8px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  border-radius: var(--ah-radius-full);
}

.chat__kb-counter--full {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
}

.chat__kb-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 46vh;
  margin: 0;
  padding: 2px;
  overflow: auto;
  list-style: none;
}

.chat__kb-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  width: 100%;
  padding: 10px 12px;
  font-family: inherit;
  text-align: left;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  cursor: pointer;
  transition:
    border-color var(--ah-duration-fast) var(--ah-ease),
    background-color var(--ah-duration-fast) var(--ah-ease),
    box-shadow var(--ah-duration-fast) var(--ah-ease);
}

.chat__kb-item:hover {
  border-color: var(--ah-color-brand);
}

.chat__kb-item--active {
  background: var(--ah-color-brand-soft);
  border-color: var(--ah-color-brand);
  box-shadow: 0 0 0 1px var(--ah-color-brand) inset;
}

.chat__kb-item--locked {
  cursor: not-allowed;
  opacity: 0.55;
}

.chat__kb-check {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  flex: none;
  margin-top: 1px;
  color: var(--ah-color-brand-contrast, #fff);
  background: var(--ah-color-card);
  border: 1.5px solid var(--ah-color-border);
  border-radius: 4px;
  transition:
    background-color var(--ah-duration-fast) var(--ah-ease),
    border-color var(--ah-duration-fast) var(--ah-ease);
}

.chat__kb-item--active .chat__kb-check {
  background: var(--ah-color-brand);
  border-color: var(--ah-color-brand);
}

.chat__kb-check svg {
  width: 11px;
  height: 11px;
}

.chat__kb-item-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.chat__kb-item-title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}

.chat__kb-item-name {
  overflow: hidden;
  font-size: var(--ah-font-size-sm, 13px);
  font-weight: 600;
  color: var(--ah-color-text);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat__kb-item-badge {
  flex: none;
  padding: 0 6px;
  font-size: 10px;
  line-height: 16px;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  border-radius: var(--ah-radius-full);
}

.chat__kb-item-badge--warn {
  color: var(--ah-color-warning, #b45309);
  background: rgba(180, 83, 9, 0.12);
}

.chat__kb-item-desc {
  overflow: hidden;
  font-size: var(--ah-font-size-xs);
  line-height: 18px;
  color: var(--ah-color-text-secondary);
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat__kb-item-meta {
  font-size: 11px;
  color: var(--ah-color-text-muted);
}

.chat__kb-state {
  padding: var(--ah-space-6) var(--ah-space-3);
  font-size: var(--ah-font-size-sm, 13px);
  color: var(--ah-color-text-muted);
  text-align: center;
}

.chat__kb-dialog-footer {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.chat__kb-dialog-gap {
  flex: 1 1 auto;
}

/* 对话内工作流执行卡片：展示运行名称与节点进度 */
.chat__workflow {
  margin-bottom: var(--ah-space-2);
  padding: 10px 12px;
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.chat__workflow-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.chat__workflow-title {
  font-size: var(--ah-font-size-sm, 13px);
  font-weight: 600;
  color: var(--ah-color-text);
}

.chat__workflow-state {
  flex: none;
  font-size: 11px;
  color: var(--ah-color-text-muted);
}

.chat__workflow-state--streaming {
  color: var(--ah-color-brand);
}

.chat__workflow-state--completed {
  color: var(--ah-color-success);
}

.chat__workflow-state--failed {
  color: var(--ah-color-danger);
}

.chat__workflow-nodes {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: var(--ah-space-2) 0 0;
  padding: 0;
  list-style: none;
}

.chat__workflow-node {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.chat__workflow-dot {
  flex: none;
  width: 6px;
  height: 6px;
  background: var(--ah-color-text-muted);
  border-radius: 50%;
}

.chat__workflow-node--running .chat__workflow-dot {
  background: var(--ah-color-brand);
  animation: chat-workflow-pulse 1s ease-in-out infinite;
}

.chat__workflow-node--success .chat__workflow-dot {
  background: var(--ah-color-success);
}

.chat__workflow-node--failed .chat__workflow-dot {
  background: var(--ah-color-danger);
}

.chat__workflow-node-name {
  flex: 1 1 auto;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.chat__workflow-node-state {
  flex: none;
  color: var(--ah-color-text-muted);
}

@keyframes chat-workflow-pulse {
  0%,
  100% {
    opacity: 1;
  }

  50% {
    opacity: 0.35;
  }
}

.chat__workflow-inputs {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-top: var(--ah-space-3);
}

.chat__workflow-inputs-label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

/* 截图预览弹窗：按视口约束尺寸，避免大图撑破页面 */
.image-preview-dialog__img {
  display: block;
  max-width: min(78vw, 960px);
  max-height: 72vh;
  margin: 0 auto;
  object-fit: contain;
  border-radius: var(--ah-radius-md);
}

.chunk-dialog__nav {
  display: flex;
  justify-content: flex-end;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-3);
}

/* 窄屏：内容列铺满，边距与气泡圆角同步收敛 */
@media (max-width: 900px) {
  .chat__main {
    --chat-column: 100%;
  }

  .chat__head {
    padding: 10px var(--chat-gutter);
  }

  .chat__head-meta {
    display: none;
  }

  .chat__scroll {
    padding-top: var(--ah-space-3);
  }

  .chat__composer {
    border-radius: 16px;
  }
}

@media (max-width: 640px) {
  .chat__main {
    --chat-gutter: 12px;
  }

  .chat__head {
    flex-wrap: wrap;
    gap: var(--ah-space-2);
  }

  .chat__head-actions {
    width: auto;
    margin-left: auto;
    justify-content: flex-end;
    gap: 2px;
  }

  .chat__row {
    margin-bottom: 14px;
  }

  .chat__row--assistant .chat__bubble {
    padding: 13px 14px;
    border-radius: 16px;
  }

  .chat__row--user .chat__bubble {
    max-width: 92%;
  }

  .chat__composer {
    width: calc(100% - 20px);
    margin-bottom: var(--ah-space-2);
    padding: 10px 12px 8px;
    border-radius: 16px;
  }

  .chat__composer-buttons {
    width: 100%;
    justify-content: flex-end;
  }

  .chat__model-select {
    width: 104px;
  }
}

/* 尊重系统「减少动态效果」偏好 */
@media (prefers-reduced-motion: reduce) {
  .chat__row:last-child,
  .chat__caret {
    animation: none;
  }

  .chat__bubble,
  .chat__composer,
  .chat__actions,
  .chat__turn-dot-mark {
    transition: none;
  }
}
</style>
