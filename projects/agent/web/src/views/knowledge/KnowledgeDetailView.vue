<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import * as knowledgeApi from '@/api/modules/knowledge'
import * as evalApi from '@/api/modules/eval'
import { useAuthStore } from '@/stores/auth'
import type { EvalDataset } from '@/types/eval'
import {
  DOCUMENT_PROCESSING_STATUSES,
  type KnowledgeBase,
  type KnowledgeChunk,
  type KnowledgeDocument,
  type KnowledgeDocumentStatus,
  type KbVisibility,
  type RetrievalDebugResult,
  type UploadResult,
} from '@/types/knowledge'
import { formatRelative } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

type TabKey = 'documents' | 'debug' | 'settings'

const tabs: Array<{ key: TabKey; label: string }> = [
  { key: 'documents', label: '文档' },
  { key: 'debug', label: '召回调试' },
  { key: 'settings', label: '设置' },
]

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const { run, isLoading, isRowPending } = useActionLoading('knowledge-detail')

const kbId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''))

const kb = ref<KnowledgeBase | null>(null)
const activeTab = ref<TabKey>('documents')

const documents = ref<KnowledgeDocument[]>([])
const docTotal = ref(0)
const docPage = ref(1)
const docSize = ref(20)
const docKeyword = ref('')
const docStatus = ref('all')
const docLoading = ref(false)
const docError = ref('')

const fileInputRef = ref<HTMLInputElement | null>(null)
const uploading = ref(false)
const uploadProgress = ref(0)
const uploadResult = ref<UploadResult | null>(null)
/** 扫描件 OCR：上传时强制走智能面 OCR，适合无文本层的扫描 PDF */
const ocrEnabled = ref(false)

const chunkDoc = ref<KnowledgeDocument | null>(null)
const chunkLoading = ref(false)
const chunks = ref<KnowledgeChunk[]>([])
const chunkTotal = ref(0)
const chunkPage = ref(1)
const chunkSize = ref(20)
const chunkLevel = ref(1)
const chunkEnabled = ref('all')
const chunkError = ref('')

const debugQuery = ref('')
const debugTopK = ref(5)
const debugLoading = ref(false)
const debugResult = ref<RetrievalDebugResult | null>(null)
const debugError = ref('')

/** 智能面降级标记的中文化提示 */
const DEGRADED_HINTS: Record<string, string> = {
  dense_failed: '向量召回不可用，已降级为关键词召回',
  sparse_failed: '关键词召回失败，已降级为向量召回',
  bm25_missing: '关键词索引缺失，当前仅使用向量召回',
  rerank_failed: '重排不可用，已回退为融合排序结果',
}

const degradedHints = computed(() =>
  (debugResult.value?.degraded ?? []).map((code) => DEGRADED_HINTS[code] ?? code),
)

/** T-06：勾选重排命中片段加入评测集，仅管理员可写 */
const selectedChunkIds = ref<string[]>([])
const evalDialogOpen = ref(false)
const evalDatasets = ref<EvalDataset[]>([])
const evalDatasetsLoading = ref(false)
const evalSaving = ref(false)
const evalForm = ref({ datasetId: '', question: '', groundTruth: '' })

const settingsForm = ref({ name: '', description: '', visibility: 'private' as KbVisibility })
const savingSettings = ref(false)
const rebuilding = ref(false)

const statusLabels: Record<KnowledgeDocumentStatus, string> = {
  pending: '排队中',
  parsing: '解析中',
  chunking: '切片中',
  embedding: '向量化',
  indexing: '索引中',
  ready: '就绪',
  failed: '失败',
  deleted: '已删除',
}

const hasProcessing = computed(() =>
  documents.value.some((item) => DOCUMENT_PROCESSING_STATUSES.includes(item.status)),
)
const processingCount = computed(
  () => documents.value.filter((item) => DOCUMENT_PROCESSING_STATUSES.includes(item.status)).length,
)

/** 入库各阶段的进度百分比与提示，用于列表内进度条 */
const statusProgress: Record<string, number> = {
  pending: 8,
  parsing: 30,
  chunking: 50,
  embedding: 72,
  indexing: 90,
}
const statusHints: Record<string, string> = {
  pending: '已进入队列，等待调度处理',
  parsing: '正在解析文档正文',
  chunking: '正在生成父子切片',
  embedding: '正在计算向量并写入检索库',
  indexing: '正在写入索引，即将完成',
}

function isProcessingStatus(status: string): boolean {
  return DOCUMENT_PROCESSING_STATUSES.includes(status as KnowledgeDocumentStatus)
}

function statusProgressOf(status: string): number {
  return statusProgress[status] ?? 0
}

/** 优先使用后端入库任务上报的真实进度，缺失时回落到阶段默认值 */
function documentProgress(item: KnowledgeDocument): number {
  return item.progress > 0 ? item.progress : statusProgressOf(item.status)
}

function documentProgressHint(item: KnowledgeDocument): string {
  if (item.status === 'parsing' && item.ocr) {
    return `正在逐页识别扫描件（${documentProgress(item)}%）`
  }
  return statusHints[item.status] ?? ''
}

/** 轮询期间对比状态变化，入库完成或失败时给出通知 */
const previousStatuses = new Map<string, string>()
let statusSnapshotReady = false

function notifyIngestChanges(items: KnowledgeDocument[]): void {
  if (!statusSnapshotReady) {
    items.forEach((item) => previousStatuses.set(item.id, item.status))
    statusSnapshotReady = true
    return
  }
  items.forEach((item) => {
    const previous = previousStatuses.get(item.id)
    previousStatuses.set(item.id, item.status)
    if (!previous || previous === item.status) return
    if (!isProcessingStatus(previous)) return
    if (item.status === 'ready') {
      ElMessage.success(`《${item.name}》入库完成，已可用于召回`)
    } else if (item.status === 'failed') {
      ElMessage.error(`《${item.name}》入库失败：${item.errorMessage || '请重试或查看文档详情'}`)
    }
  })
}

let pollTimer: number | undefined

function statusType(status: string): 'success' | 'warning' | 'danger' | 'info' {
  if (status === 'ready' || status === 'active') return 'success'
  if (status === 'failed') return 'danger'
  if (status === 'deleted' || status === 'cancelled') return 'info'
  return 'warning'
}

function formatSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

async function loadKb(): Promise<void> {
  if (!kbId.value) return
  try {
    const result = await knowledgeApi.getKnowledgeBase(kbId.value)
    kb.value = result
    settingsForm.value = {
      name: result.name,
      description: result.description,
      visibility: result.visibility,
    }
  } catch (error) {
    showApiError(error, '知识库加载失败')
  }
}

async function loadDocuments(silent = false): Promise<void> {
  if (!kbId.value) return
  if (!silent) {
    docLoading.value = true
    docError.value = ''
  }
  try {
    const result = await knowledgeApi.listDocuments(kbId.value, {
      page: docPage.value,
      size: docSize.value,
      status: docStatus.value === 'all' ? undefined : docStatus.value,
      keyword: docKeyword.value.trim() || undefined,
    })
    documents.value = result.items
    docTotal.value = result.total
    notifyIngestChanges(result.items)
  } catch (error) {
    if (!silent) {
      docError.value = apiErrorMessage(error, '文档列表加载失败')
    }
  } finally {
    if (!silent) {
      docLoading.value = false
    }
  }
  schedulePolling()
}

/** 文档入库状态 3s 轮询，全部终态或页面隐藏时停止 */
function schedulePolling(): void {
  if (!hasProcessing.value) {
    stopPolling()
    return
  }
  if (pollTimer) return
  pollTimer = window.setInterval(() => {
    if (window.document.hidden) return
    void loadDocuments(true)
    if (kb.value) {
      void knowledgeApi
        .getKnowledgeBase(kbId.value)
        .then((result) => {
          kb.value = result
        })
        .catch(() => undefined)
    }
  }, 3000)
}

function stopPolling(): void {
  if (pollTimer) {
    window.clearInterval(pollTimer)
    pollTimer = undefined
  }
}

function searchDocuments(): void {
  docPage.value = 1
  void loadDocuments()
}

function handleDocPageChange(payload: { page: number; size: number }): void {
  docPage.value = payload.page
  docSize.value = payload.size
  void run('page', loadDocuments)
}

function pickFiles(): void {
  fileInputRef.value?.click()
}

async function handleFilePick(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (!files.length) return
  if (files.length > 5) {
    ElMessage.warning('单次最多上传 5 个文件')
    return
  }
  uploading.value = true
  uploadProgress.value = 0
  uploadResult.value = null
  try {
    const result = await knowledgeApi.uploadDocuments(
      kbId.value,
      files,
      (percent) => {
        uploadProgress.value = percent
      },
      ocrEnabled.value,
    )
    uploadResult.value = result
    if (result.accepted > 0) {
      ElMessage.success(`已接收 ${result.accepted} 个文件，正在排队入库，完成后会通知你`)
    }
    if (result.rejected > 0) {
      ElMessage.warning(`${result.rejected} 个文件未接收`)
    }
    docPage.value = 1
    await loadDocuments()
  } catch (error) {
    showApiError(error, '上传失败')
  } finally {
    uploading.value = false
    uploadProgress.value = 0
  }
}

async function retryDocument(item: KnowledgeDocument): Promise<void> {
  try {
    await knowledgeApi.retryDocument(item.id)
    ElMessage.success('已重新提交入库')
    await loadDocuments()
  } catch (error) {
    showApiError(error, '重试失败')
  }
}

/** 扫描件重解析：对文本层缺失的 PDF 强制走 OCR 后重新入库 */
async function reparseWithOcr(item: KnowledgeDocument): Promise<void> {
  try {
    await knowledgeApi.retryDocument(item.id, true)
    ElMessage.success('已提交 OCR 重解析，扫描件页数较多时耗时较长')
    await loadDocuments()
  } catch (error) {
    showApiError(error, 'OCR 重解析失败')
  }
}

async function removeDocument(item: KnowledgeDocument): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除「${item.name}」？切片与索引会一并清理。`, '删除文档', {
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await knowledgeApi.deleteDocument(item.id)
    ElMessage.success('文档已删除')
    await loadDocuments()
    await loadKb()
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

async function downloadDocument(item: KnowledgeDocument): Promise<void> {
  try {
    await knowledgeApi.downloadDocument(item)
  } catch (error) {
    showApiError(error, '下载失败')
  }
}

async function openChunks(item: KnowledgeDocument): Promise<void> {
  chunkDoc.value = item
  chunkPage.value = 1
  chunkLevel.value = 1
  chunkEnabled.value = 'all'
  await loadChunks()
}

function closeChunks(): void {
  chunkDoc.value = null
  chunks.value = []
}

async function loadChunks(): Promise<void> {
  if (!chunkDoc.value) return
  chunkLoading.value = true
  chunkError.value = ''
  try {
    const enabled = chunkEnabled.value === 'all' ? undefined : chunkEnabled.value === 'true'
    const result = await knowledgeApi.listChunks(chunkDoc.value.id, {
      level: chunkLevel.value,
      enabled,
      page: chunkPage.value,
      size: chunkSize.value,
    })
    chunks.value = result.items
    chunkTotal.value = result.total
  } catch (error) {
    chunkError.value = apiErrorMessage(error, '切片加载失败')
  } finally {
    chunkLoading.value = false
  }
}

function handleChunkPageChange(payload: { page: number; size: number }): void {
  chunkPage.value = payload.page
  chunkSize.value = payload.size
  void run('chunk-page', loadChunks)
}

async function toggleChunk(chunk: KnowledgeChunk): Promise<void> {
  try {
    const updated = await knowledgeApi.updateChunk(chunk.chunkId, !chunk.enabled)
    chunk.enabled = updated.enabled
    ElMessage.success(updated.enabled ? '切片已启用' : '切片已禁用')
  } catch (error) {
    showApiError(error, '操作失败')
  }
}

async function runDebug(): Promise<void> {
  const query = debugQuery.value.trim()
  if (!query) {
    ElMessage.warning('请输入查询内容')
    return
  }
  debugLoading.value = true
  debugError.value = ''
  selectedChunkIds.value = []
  try {
    debugResult.value = await knowledgeApi.retrievalDebug(kbId.value, {
      query,
      topK: debugTopK.value,
    })
  } catch (error) {
    debugResult.value = null
    debugError.value = apiErrorMessage(error, '召回调试失败')
  } finally {
    debugLoading.value = false
  }
}

/** T-06：勾选/取消勾选重排命中片段 */
function toggleEvalChunk(chunkId: string): void {
  selectedChunkIds.value = selectedChunkIds.value.includes(chunkId)
    ? selectedChunkIds.value.filter((id) => id !== chunkId)
    : [...selectedChunkIds.value, chunkId]
}

/** T-06：打开「加入评测集」弹窗，首次加载评测集列表 */
async function openEvalDialog(): Promise<void> {
  if (!selectedChunkIds.value.length) {
    ElMessage.warning('请先勾选要加入评测集的召回片段')
    return
  }
  evalForm.value = {
    datasetId: evalDatasets.value[0]?.id ?? '',
    question: debugQuery.value.trim(),
    groundTruth: '',
  }
  evalDialogOpen.value = true
  if (evalDatasets.value.length) {
    return
  }
  evalDatasetsLoading.value = true
  try {
    const page = await evalApi.listDatasets({ page: 1, size: 100 })
    evalDatasets.value = page.items ?? []
    evalForm.value.datasetId = evalDatasets.value[0]?.id ?? ''
  } catch (error) {
    showApiError(error, '评测集加载失败')
  } finally {
    evalDatasetsLoading.value = false
  }
}

/** T-06：把勾选片段连同问题写入 E-07 评测集用例 */
async function submitEvalCase(): Promise<void> {
  if (!evalForm.value.datasetId) {
    ElMessage.warning('请选择评测集')
    return
  }
  const question = evalForm.value.question.trim()
  const groundTruth = evalForm.value.groundTruth.trim()
  if (!question || !groundTruth) {
    ElMessage.warning('请填写问题与标准答案')
    return
  }
  evalSaving.value = true
  try {
    const result = await evalApi.createCases(evalForm.value.datasetId, [
      {
        question,
        groundTruth,
        kbIds: [kbId.value],
        relevantChunkIds: selectedChunkIds.value,
      },
    ])
    if (result.failed?.length) {
      ElMessage.warning(`写入失败：${result.failed[0]?.error ?? '未知错误'}`)
    } else {
      ElMessage.success(`已加入评测集，新增 ${result.created} 条、更新 ${result.updated} 条`)
      selectedChunkIds.value = []
      evalDialogOpen.value = false
    }
  } catch (error) {
    showApiError(error, '加入评测集失败')
  } finally {
    evalSaving.value = false
  }
}

async function saveSettings(): Promise<void> {
  const name = settingsForm.value.name.trim()
  if (!name) {
    ElMessage.warning('名称不能为空')
    return
  }
  savingSettings.value = true
  try {
    const payload: knowledgeApi.KbPayload = {
      name,
      description: settingsForm.value.description.trim(),
    }
    if (authStore.isAdmin) {
      payload.visibility = settingsForm.value.visibility
    }
    kb.value = await knowledgeApi.updateKnowledgeBase(kbId.value, payload)
    ElMessage.success('已保存')
  } catch (error) {
    showApiError(error, '保存失败')
  } finally {
    savingSettings.value = false
  }
}

async function rebuild(): Promise<void> {
  try {
    await ElMessageBox.confirm('将重新切片并生成新索引版本，重建期间旧版本继续服务。', '重建索引', {
      type: 'info',
    })
  } catch {
    return
  }
  rebuilding.value = true
  try {
    const result = await knowledgeApi.rebuildKnowledgeBase(kbId.value)
    ElMessage.success(`已提交重建，版本 ${result.indexVersion}，共 ${result.taskCount} 个任务`)
    await loadKb()
    await loadDocuments()
  } catch (error) {
    showApiError(error, '重建失败')
  } finally {
    rebuilding.value = false
  }
}

async function removeKb(): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除知识库「${kb.value?.name}」？该操作不可恢复。`, '删除知识库', {
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await knowledgeApi.deleteKnowledgeBase(kbId.value)
    ElMessage.success('知识库已删除')
    await router.push('/knowledge')
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

function switchTab(tab: TabKey): void {
  activeTab.value = tab
  if (tab === 'documents') {
    void loadDocuments()
  } else {
    stopPolling()
  }
  if (tab === 'settings') {
    void loadKb()
  }
}

onMounted(async () => {
  await loadKb()
  await loadDocuments()
})

onBeforeUnmount(stopPolling)
</script>

<template>
  <div class="page detail">
    <header class="detail__header">
      <div class="detail__heading">
        <button class="detail__back" type="button" @click="router.push('/knowledge')">← 返回列表</button>
        <h1 class="detail__title">{{ kb?.name || '知识库详情' }}</h1>
        <div class="detail__tags">
          <el-tag v-if="kb" size="small" :type="kb.visibility === 'public' ? 'success' : 'info'">
            {{ kb.visibility === 'public' ? '公开' : '私有' }}
          </el-tag>
          <el-tag v-if="kb" size="small" :type="statusType(kb.status)">{{ kb.status }}</el-tag>
          <span v-if="kb" class="text-muted">索引版本 v{{ kb.indexVersion }}</span>
        </div>
        <p v-if="kb?.description" class="text-secondary">{{ kb.description }}</p>
      </div>
      <div v-if="kb" class="detail__stats">
        <div class="stat">
          <span class="stat__value">{{ kb.docCount }}</span>
          <span class="stat__label">文档</span>
        </div>
        <div class="stat">
          <span class="stat__value">{{ kb.chunkCount }}</span>
          <span class="stat__label">子切片</span>
        </div>
        <div class="stat">
          <span class="stat__value">{{ kb.ownerName || '-' }}</span>
          <span class="stat__label">创建者</span>
        </div>
      </div>
    </header>

    <nav class="detail__tabs">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        type="button"
        class="detail__tab"
        :class="{ 'detail__tab--active': activeTab === tab.key }"
        @click="switchTab(tab.key)"
      >
        {{ tab.label }}
      </button>
    </nav>

    <section v-if="activeTab === 'documents'" class="panel">
      <div class="panel__toolbar">
        <el-input
          v-model="docKeyword"
          class="panel__search"
          placeholder="按文件名搜索"
          clearable
          :disabled="isLoading('search')"
          @keyup.enter="run('search', searchDocuments)"
          @clear="run('search', searchDocuments)"
        />
        <el-select
          v-model="docStatus"
          class="detail__select"
          :disabled="isLoading('search')"
          @change="run('search', searchDocuments)"
        >
          <el-option label="全部状态" value="all" />
          <el-option label="排队中" value="pending" />
          <el-option label="解析中" value="parsing" />
          <el-option label="切片中" value="chunking" />
          <el-option label="向量化" value="embedding" />
          <el-option label="索引中" value="indexing" />
          <el-option label="就绪" value="ready" />
          <el-option label="失败" value="failed" />
        </el-select>
        <el-button :loading="isLoading('search')" @click="run('search', searchDocuments)">搜索</el-button>
        <span class="panel__spacer" />
        <span class="ocr-toggle">
          <el-switch v-model="ocrEnabled" />
          <span>扫描件 OCR</span>
        </span>
        <el-button type="primary" :loading="uploading" @click="pickFiles">上传文档</el-button>
        <input
          ref="fileInputRef"
          class="hidden-input"
          type="file"
          accept=".pdf,.docx,.md,.txt"
          multiple
          @change="handleFilePick"
        />
      </div>

      <div v-if="ocrEnabled" class="ocr-hint">
        已开启扫描件 OCR：无文本层的 PDF 会逐页识别，页数较多时耗时明显更长
      </div>

      <div v-if="uploading" class="upload-progress">
        <div class="upload-progress__bar">
          <span :style="{ width: `${uploadProgress}%` }" />
        </div>
        <span>{{ uploadProgress }}%</span>
      </div>

      <div v-if="uploadResult" class="upload-result">
        <div class="upload-result__head">
          <strong>本次上传：成功 {{ uploadResult.accepted }}，未接收 {{ uploadResult.rejected }}</strong>
          <button type="button" class="link-btn" @click="uploadResult = null">关闭</button>
        </div>
        <ul class="upload-result__list">
          <li v-for="item in uploadResult.items" :key="item.fileName + item.status">
            <span class="upload-result__name">{{ item.fileName }}</span>
            <el-tag size="small" :type="item.errorCode ? 'danger' : 'success'">
              {{ item.errorCode ? item.errorMessage || '失败' : '已接收' }}
            </el-tag>
          </li>
        </ul>
      </div>

      <div v-if="hasProcessing" class="ingest-tip">
        <span class="ingest-tip__dot" />
        <span>
          {{ processingCount }} 个文档正在入库，状态每 3 秒自动刷新，完成或失败都会弹出提示
        </span>
      </div>

      <el-alert v-if="docError" :title="docError" type="error" show-icon :closable="false" />

      <div v-if="docLoading" class="panel__hint">加载中…</div>
      <div v-else-if="!documents.length" class="panel__hint">暂无文档，上传 pdf/docx/md/txt 开始入库</div>
      <div v-else class="doc-table-wrap">
        <table class="doc-table">
        <thead>
          <tr>
            <th>文件名</th>
            <th>大小</th>
            <th>状态</th>
            <th>切片</th>
            <th>创建时间</th>
            <th class="doc-table__actions">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in documents" :key="item.id">
            <td>
              <div class="doc-name">
                <span class="doc-name__text">{{ item.name }}</span>
                <el-tag v-if="item.ocr" size="small" type="warning">OCR</el-tag>
                <el-tag
                  v-if="item.ocrTruncated"
                  size="small"
                  type="info"
                  :title="`OCR 仅识别了前 ${item.ocrProcessedPages} 页，共 ${item.pageCount} 页`"
                >
                  仅识别 {{ item.ocrProcessedPages }}/{{ item.pageCount }} 页
                </el-tag>
                <span v-if="item.errorMessage" class="doc-name__error">{{ item.errorMessage }}</span>
              </div>
            </td>
            <td>{{ formatSize(item.sizeBytes) }}</td>
            <td>
              <div class="doc-status">
                <el-tag size="small" :type="statusType(item.status)">
                  {{ statusLabels[item.status] }}
                </el-tag>
                <template v-if="isProcessingStatus(item.status)">
                  <div class="doc-status__progress" :title="documentProgressHint(item)">
                    <span :style="{ width: `${documentProgress(item)}%` }" />
                  </div>
                  <span class="doc-status__percent">{{ documentProgress(item) }}%</span>
                </template>
              </div>
            </td>
            <td>{{ item.chunkCount || '—' }}</td>
            <td>{{ formatRelative(item.createdAt) }}</td>
            <td class="doc-table__actions">
              <el-button
                link
                type="primary"
                size="small"
                :loading="isLoading('chunks', item.id)"
                :disabled="isRowPending(item.id)"
                @click="run('chunks', () => openChunks(item), item.id)"
              >
                切片
              </el-button>
              <el-button
                link
                type="primary"
                size="small"
                :loading="isLoading('download', item.id)"
                :disabled="isRowPending(item.id)"
                @click="run('download', () => downloadDocument(item), item.id)"
              >
                下载
              </el-button>
              <el-button
                v-if="item.status === 'failed'"
                link
                type="primary"
                size="small"
                :loading="isLoading('retry', item.id)"
                :disabled="isRowPending(item.id)"
                @click="run('retry', () => retryDocument(item), item.id)"
              >
                重试
              </el-button>
              <el-button
                v-if="item.status === 'failed' && item.ext === 'pdf'"
                link
                type="primary"
                size="small"
                :loading="isLoading('reparse', item.id)"
                :disabled="isRowPending(item.id)"
                @click="run('reparse', () => reparseWithOcr(item), item.id)"
              >
                OCR 重解析
              </el-button>
              <el-button
                link
                type="danger"
                size="small"
                :loading="isLoading('remove', item.id)"
                :disabled="isRowPending(item.id)"
                @click="run('remove', () => removeDocument(item), item.id)"
              >
                删除
              </el-button>
            </td>
          </tr>
        </tbody>
        </table>
      </div>

      <TablePager
        v-if="docTotal > 0"
        :total="docTotal"
        :page="docPage"
        :size="docSize"
        :page-sizes="[10, 20, 50, 100]"
        :disabled="isLoading('page')"
        align="center"
        @change="handleDocPageChange"
      />
    </section>

    <section v-if="activeTab === 'debug'" class="panel">
      <div class="debug__form">
        <el-input
          v-model="debugQuery"
          type="textarea"
          :rows="3"
          maxlength="500"
          placeholder="输入要验证的查询，例如：员工出差住宿标准是多少"
        />
        <div class="debug__actions">
          <label class="debug__topk">
            <span>TopK</span>
            <el-select v-model.number="debugTopK" class="detail__select">
              <el-option label="3" :value="3" />
              <el-option label="5" :value="5" />
              <el-option label="10" :value="10" />
            </el-select>
          </label>
          <el-button type="primary" :loading="debugLoading" @click="runDebug">开始调试</el-button>
        </div>
      </div>

      <el-alert v-if="debugError" :title="debugError" type="error" show-icon :closable="false" />

      <div v-if="debugResult" class="debug__result">
        <el-alert
          v-if="degradedHints.length"
          :title="degradedHints.join('；')"
          type="warning"
          show-icon
          :closable="false"
        />
        <div class="debug__rewrite">
          <span class="text-muted">改写后查询：</span>
          <strong>{{ debugResult.rewritten }}</strong>
        </div>
        <div class="debug__timings">
          <span v-for="(value, key) in debugResult.timings" :key="key" class="timing">
            {{ key }} {{ value }}ms
          </span>
        </div>

        <div v-if="authStore.isAdmin" class="debug__eval-bar">
          <span class="text-muted">已选 {{ selectedChunkIds.length }} 个重排片段</span>
          <el-button
            size="small"
            type="primary"
            plain
            :loading="isLoading('open-eval')"
            :disabled="!selectedChunkIds.length || isLoading('open-eval')"
            @click="run('open-eval', openEvalDialog)"
          >
            加入评测集
          </el-button>
        </div>

        <div class="debug__columns">
          <div class="debug__column">
            <h3>Dense</h3>
            <p v-if="!debugResult.dense.length" class="text-muted">无命中</p>
            <article v-for="hit in debugResult.dense" :key="'d' + hit.chunkId" class="hit">
              <div class="hit__head">
                <code>{{ hit.chunkId.slice(-6) }}</code>
                <span>{{ hit.score.toFixed(3) }}</span>
              </div>
              <p class="hit__snippet">{{ hit.snippet }}</p>
            </article>
          </div>
          <div class="debug__column">
            <h3>Sparse</h3>
            <p v-if="!debugResult.sparse.length" class="text-muted">无命中</p>
            <article v-for="hit in debugResult.sparse" :key="'s' + hit.chunkId" class="hit">
              <div class="hit__head">
                <code>{{ hit.chunkId.slice(-6) }}</code>
                <span>{{ hit.score.toFixed(2) }}</span>
              </div>
              <p class="hit__snippet">{{ hit.snippet }}</p>
            </article>
          </div>
          <div class="debug__column">
            <h3>Fused（RRF）</h3>
            <p v-if="!debugResult.fused.length" class="text-muted">无命中</p>
            <article v-for="hit in debugResult.fused" :key="'f' + hit.chunkId" class="hit">
              <div class="hit__head">
                <code>{{ hit.chunkId.slice(-6) }}</code>
                <span>{{ hit.rrf.toFixed(4) }}</span>
              </div>
              <p class="hit__snippet">dense #{{ hit.denseRank }} · sparse #{{ hit.sparseRank }}</p>
            </article>
          </div>
          <div class="debug__column">
            <h3>Rerank</h3>
            <p v-if="!debugResult.reranked.length" class="text-muted">无命中</p>
            <article v-for="hit in debugResult.reranked" :key="'r' + hit.chunkId" class="hit">
              <div class="hit__head">
                <el-checkbox
                  v-if="authStore.isAdmin"
                  :model-value="selectedChunkIds.includes(hit.chunkId)"
                  @change="toggleEvalChunk(hit.chunkId)"
                />
                <span class="hit__title">{{ hit.title || '未命名文档' }}</span>
                <span>{{ hit.score.toFixed(3) }}</span>
              </div>
              <p class="hit__snippet">{{ hit.snippet }}</p>
            </article>
          </div>
        </div>
      </div>
      <div v-else-if="!debugLoading" class="panel__hint">
        召回调试会展示两路召回、RRF 融合与重排结果；每分钟最多 10 次
      </div>
    </section>

    <section v-if="activeTab === 'settings'" class="panel">
      <div class="settings">
        <label class="field">
          <span class="field__label">名称</span>
          <el-input v-model="settingsForm.name" maxlength="100" :disabled="savingSettings" />
        </label>
        <label class="field">
          <span class="field__label">描述</span>
          <el-input
            v-model="settingsForm.description"
            type="textarea"
            :rows="3"
            maxlength="500"
            :disabled="savingSettings"
          />
        </label>
        <label v-if="authStore.isAdmin" class="field">
          <span class="field__label">可见性</span>
          <el-select v-model="settingsForm.visibility" class="detail__select" :disabled="savingSettings">
            <el-option label="私有" value="private" />
            <el-option label="公开" value="public" />
          </el-select>
        </label>
        <div class="settings__actions">
          <el-button type="primary" :loading="savingSettings" @click="saveSettings">保存修改</el-button>
        </div>

        <hr class="settings__divider" />

        <div class="settings__row">
          <div>
            <h3 class="settings__title">重建索引</h3>
            <p class="text-secondary">为全部就绪文档生成新版本切片，重建期间旧版本继续服务。</p>
          </div>
          <el-button :loading="rebuilding" @click="rebuild">重建</el-button>
        </div>

        <div class="settings__row settings__row--danger">
          <div>
            <h3 class="settings__title">删除知识库</h3>
            <p class="text-secondary">将一并删除全部文档、切片与索引，操作不可恢复。</p>
          </div>
          <el-button
            type="danger"
            plain
            :loading="isLoading('remove-kb')"
            @click="run('remove-kb', removeKb)"
          >
            删除
          </el-button>
        </div>
      </div>
    </section>

    <el-dialog
      v-model="evalDialogOpen"
      title="加入评测集"
      width="560px"
      append-to-body
      :show-close="!evalSaving"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <div class="eval-form">
        <label class="field">
          <span class="field__label">评测集</span>
          <el-select
            v-model="evalForm.datasetId"
            class="detail__select"
            :disabled="evalDatasetsLoading || evalSaving"
          >
            <el-option v-if="evalDatasetsLoading" label="加载中…" value="" />
            <el-option
              v-for="dataset in evalDatasets"
              :key="dataset.id"
              :label="`${dataset.name}（${dataset.caseCount} 条）`"
              :value="dataset.id"
            />
          </el-select>
          <span v-if="!evalDatasetsLoading && !evalDatasets.length" class="text-muted">
            暂无可用评测集，请先在评测中心创建
          </span>
        </label>
        <label class="field">
          <span class="field__label">问题</span>
          <el-input v-model="evalForm.question" maxlength="500" :disabled="evalSaving" />
        </label>
        <label class="field">
          <span class="field__label">标准答案</span>
          <el-input
            v-model="evalForm.groundTruth"
            type="textarea"
            :rows="4"
            maxlength="2000"
            :disabled="evalSaving"
          />
        </label>
        <p class="text-muted">已将 {{ selectedChunkIds.length }} 个召回片段作为相关切片</p>
      </div>
      <template #footer>
        <el-button :disabled="evalSaving" @click="evalDialogOpen = false">取消</el-button>
        <el-button type="primary" :loading="evalSaving" @click="submitEvalCase">
          写入评测集
        </el-button>
      </template>
    </el-dialog>

    <div v-if="chunkDoc" class="drawer-mask">
      <aside class="drawer">
        <header class="drawer__head">
          <div>
            <h2 class="drawer__title">{{ chunkDoc.name }}</h2>
            <p class="text-muted">切片预览 · {{ chunkTotal }} 条</p>
          </div>
          <button type="button" class="link-btn" @click="closeChunks">关闭</button>
        </header>
        <div class="drawer__filters">
          <el-select
            v-model.number="chunkLevel"
            class="detail__select"
            @change="chunkPage = 1; loadChunks()"
          >
            <el-option label="子块" :value="1" />
            <el-option label="父块" :value="0" />
          </el-select>
          <el-select
            v-model="chunkEnabled"
            class="detail__select"
            @change="chunkPage = 1; loadChunks()"
          >
            <el-option label="全部" value="all" />
            <el-option label="已启用" value="true" />
            <el-option label="已禁用" value="false" />
          </el-select>
        </div>
        <el-alert v-if="chunkError" :title="chunkError" type="error" show-icon :closable="false" />
        <div v-if="chunkLoading" class="panel__hint">加载中…</div>
        <div v-else-if="!chunks.length" class="panel__hint">暂无切片</div>
        <div v-else class="drawer__list">
          <article v-for="chunk in chunks" :key="chunk.chunkId" class="chunk">
            <header class="chunk__head">
              <span class="chunk__seq">#{{ chunk.seq }}</span>
              <span class="text-muted">{{ chunk.tokenCount }} tokens</span>
              <span v-if="chunk.headingPath" class="chunk__heading">{{ chunk.headingPath }}</span>
              <el-button
                size="small"
                :type="chunk.enabled ? 'success' : 'info'"
                plain
                :loading="isLoading('toggle-chunk', chunk.chunkId)"
                :disabled="isRowPending(chunk.chunkId)"
                @click="run('toggle-chunk', () => toggleChunk(chunk), chunk.chunkId)"
              >
                {{ chunk.enabled ? '已启用' : '已禁用' }}
              </el-button>
            </header>
            <p class="chunk__content">{{ chunk.content }}</p>
          </article>
        </div>
        <TablePager
          v-if="chunkTotal > 0"
          :total="chunkTotal"
          :page="chunkPage"
          :size="chunkSize"
          :page-sizes="[10, 20, 50, 100]"
          :disabled="isLoading('chunk-page')"
          @change="handleChunkPageChange"
        />
      </aside>
    </div>
  </div>
</template>

<style scoped>
.detail {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.detail__header {
  display: flex;
  justify-content: space-between;
  gap: var(--ah-space-6);
}

.detail__heading {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.detail__back {
  align-self: flex-start;
  padding: 0;
  border: none;
  background: none;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
}

.detail__back:hover {
  color: var(--ah-color-brand);
}

.detail__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
}

.detail__tags {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
}

.detail__stats {
  display: flex;
  gap: var(--ah-space-3);
}

.stat {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  min-width: 88px;
  padding: var(--ah-space-3);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.stat__value {
  font-size: 18px;
  font-weight: 600;
}

.stat__label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.detail__tabs {
  display: flex;
  gap: var(--ah-space-2);
  border-bottom: 1px solid var(--ah-color-border);
}

.detail__tab {
  padding: var(--ah-space-2) var(--ah-space-3);
  margin-bottom: -1px;
  border: none;
  border-bottom: 2px solid transparent;
  background: none;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
}

.detail__tab--active {
  color: var(--ah-color-brand);
  border-bottom-color: var(--ah-color-brand);
  font-weight: 600;
}

.panel {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.panel__toolbar {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.panel__search {
  flex: 1 1 170px;
  min-width: 120px;
  max-width: 260px;
}

/* Element Plus 下拉默认宽度 100%，在工具栏中会独占一行，这里固定为紧凑宽度 */
.panel__toolbar .detail__select {
  flex: 0 0 132px;
  width: 132px;
}

.panel__spacer {
  flex: 1 1 auto;
}

/* 扫描件 OCR 开关：与上传按钮同排，保持工具栏紧凑 */
.ocr-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  white-space: nowrap;
}

.ocr-hint {
  margin: var(--ah-space-2) 0;
  padding: 8px 12px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  border-radius: var(--ah-radius-md);
}

.panel__hint {
  padding: var(--ah-space-6);
  text-align: center;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
}

.hidden-input {
  display: none;
}

.upload-progress {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.upload-progress__bar {
  flex: 1 1 auto;
  height: 6px;
  background: var(--ah-color-card-muted);
  border-radius: var(--ah-radius-sm);
  overflow: hidden;
}

.upload-progress__bar span {
  display: block;
  height: 100%;
  background: var(--ah-color-brand);
  transition: width 0.2s ease;
}

/* 入库进行中的全局提示条 */
.ingest-tip {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: var(--ah-space-2) 0;
  padding: 8px 12px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-brand-soft);
  border-radius: var(--ah-radius-md);
}

.ingest-tip__dot {
  width: 7px;
  height: 7px;
  flex: none;
  background: var(--ah-color-brand);
  border-radius: 50%;
  animation: ingest-pulse 1.2s ease-in-out infinite;
}

@keyframes ingest-pulse {
  0%,
  100% {
    opacity: 0.35;
    transform: scale(0.8);
  }
  50% {
    opacity: 1;
    transform: scale(1);
  }
}

/* 状态列：标签 + 阶段进度 */
.doc-status {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 138px;
}

.doc-status__progress {
  flex: 0 0 52px;
  height: 5px;
  background: var(--ah-color-card-muted);
  border-radius: var(--ah-radius-full);
  overflow: hidden;
}

.doc-status__progress span {
  display: block;
  height: 100%;
  background: var(--ah-color-brand);
  border-radius: inherit;
  transition: width 0.4s ease;
}

.doc-status__percent {
  font-size: 11px;
  color: var(--ah-color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.upload-result {
  padding: var(--ah-space-3);
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  font-size: var(--ah-font-size-sm);
}

.upload-result__head {
  display: flex;
  justify-content: space-between;
  margin-bottom: var(--ah-space-2);
}

.upload-result__list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  margin: 0;
  padding: 0;
  list-style: none;
}

.upload-result__list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.upload-result__name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.doc-table-wrap {
  overflow-x: auto;
}

.doc-table {
  width: 100%;
  min-width: 620px;
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.doc-table th,
.doc-table td {
  padding: var(--ah-space-2);
  border-bottom: 1px solid var(--ah-color-border);
  text-align: left;
  vertical-align: top;
}

.doc-table th {
  color: var(--ah-color-text-secondary);
  font-weight: 500;
  font-size: var(--ah-font-size-xs);
}

.doc-table__actions {
  text-align: right;
  white-space: nowrap;
}

.doc-name {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-width: 320px;
}

.doc-name__text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.doc-name__error {
  color: var(--ah-color-danger);
  font-size: var(--ah-font-size-xs);
}

.link-btn {
  padding: 0 var(--ah-space-1);
  border: none;
  background: none;
  color: var(--ah-color-brand);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
}

.link-btn:hover {
  text-decoration: underline;
}

.link-btn--danger {
  color: var(--ah-color-danger);
}

.debug__form {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.debug__actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: var(--ah-space-3);
}

.debug__topk {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.debug__result {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.debug__rewrite {
  font-size: var(--ah-font-size-sm);
}

.debug__timings {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
}

/* T-06：召回调试结果一键加入评测集 */
.debug__eval-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-3);
  font-size: var(--ah-font-size-sm);
}

.eval-form {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.timing {
  padding: 2px var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-info);
  background: var(--ah-color-card-muted);
  border-radius: var(--ah-radius-sm);
}

.debug__columns {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: var(--ah-space-3);
}

.debug__column h3 {
  margin-bottom: var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.hit {
  padding: var(--ah-space-2);
  margin-bottom: var(--ah-space-2);
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.hit__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.hit__head code {
  font-family: var(--ah-font-mono);
}

.hit__title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.hit__snippet {
  margin-top: var(--ah-space-1);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.settings {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  max-width: 560px;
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

.settings__actions {
  display: flex;
  gap: var(--ah-space-2);
}

.settings__divider {
  width: 100%;
  border: none;
  border-top: 1px solid var(--ah-color-border);
  margin: var(--ah-space-2) 0;
}

.settings__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-4);
}

.settings__row--danger {
  padding-top: var(--ah-space-3);
  border-top: 1px solid var(--ah-color-border);
}

.settings__title {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.drawer-mask {
  position: fixed;
  inset: 0;
  display: flex;
  justify-content: flex-end;
  background: var(--ah-color-overlay);
  z-index: 200;
}

.drawer {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  width: min(560px, 100vw);
  height: 100%;
  padding: var(--ah-space-4);
  background: var(--ah-color-bg-elevated);
  box-shadow: var(--ah-shadow-lg);
  overflow: auto;
}

.drawer__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.drawer__title {
  font-size: 18px;
  font-weight: 600;
}

.drawer__filters {
  display: flex;
  gap: var(--ah-space-2);
}

.drawer__list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.chunk {
  padding: var(--ah-space-3);
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.chunk__head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.chunk__seq {
  font-family: var(--ah-font-mono);
  color: var(--ah-color-brand);
}

.chunk__heading {
  flex: 1 1 auto;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chunk__content {
  margin-top: var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  white-space: pre-wrap;
  word-break: break-word;
}

@media (max-width: 900px) {
  .detail__header {
    flex-direction: column;
  }

  .detail__stats {
    width: 100%;
  }
}
</style>
