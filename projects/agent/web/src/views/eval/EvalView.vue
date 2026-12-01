<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import {
  cancelRun,
  compareRuns,
  createCases,
  createDataset,
  createRun,
  deleteCase,
  deleteDataset,
  downloadCases,
  estimateRun,
  importCases,
  listCases,
  listDatasets,
  listRuns,
  retryFailed,
  updateCase,
  updateDataset,
} from '@/api/modules/eval'
import { getPrompt, listPrompts } from '@/api/modules/admin'
import { getChunkDetail, listChunks, listDocuments, listKnowledgeBases } from '@/api/modules/knowledge'
import { listModelOptions } from '@/api/modules/models'
import { useAuthStore } from '@/stores/auth'
import type { PromptSummary, PromptVersion } from '@/types/admin'
import type { KnowledgeBase, KnowledgeChunk, KnowledgeDocument } from '@/types/knowledge'
import type { ModelOption } from '@/api/modules/models'
import type {
  CaseDifficulty,
  CaseImportResult,
  DatasetVisibility,
  EvalCase,
  EvalCaseInput,
  EvalCompare,
  EvalCompareCase,
  EvalCompareMetric,
  EvalDataset,
  EvalEstimate,
  EvalMetrics,
  EvalRun,
  EvalRunConfig,
  EvalRunStatus,
} from '@/types/eval'
import { formatDateTime } from '@/utils/time'
import { formatCost, formatDeltaArrow, formatPercent } from '@/utils/format'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

type TabKey = 'overview' | 'datasets' | 'runs'

const runPageSize = ref(20)
const datasetPageSize = ref(9)
const casePageSize = ref(10)

const route = useRoute()
const router = useRouter()
const authStore = useAuthStore()
const { run: runAction, isLoading, isRowPending } = useActionLoading('eval-view')

const tab = computed<TabKey>(() => {
  const value = route.query.tab
  return value === 'runs' || value === 'datasets' ? value : 'overview'
})

function switchTab(next: TabKey): void {
  if (tab.value === next) {
    return
  }
  void router.replace({ path: '/eval', query: { tab: next } })
}

const statusLabels: Record<EvalRunStatus, string> = {
  pending: '排队中',
  running: '运行中',
  completed: '已完成',
  failed: '失败',
  cancelled: '已取消',
}

const difficultyLabels: Record<CaseDifficulty, string> = {
  easy: '简单',
  medium: '中等',
  hard: '困难',
}

function statusType(status: EvalRunStatus): 'success' | 'danger' | 'warning' | 'info' {
  if (status === 'completed') return 'success'
  if (status === 'failed') return 'danger'
  if (status === 'running' || status === 'pending') return 'warning'
  return 'info'
}

function splitIds(text: string): string[] {
  return text
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean)
}

/* ---------- 概览统计 ---------- */

const overviewRuns = ref<EvalRun[]>([])
const overviewTotal = ref(0)
const overviewLoading = ref(false)

function metricValue(run: EvalRun, key: keyof EvalMetrics): number {
  const value = run.metrics?.[key]
  return typeof value === 'number' && Number.isFinite(value) ? value : 0
}

const scoredRuns = computed(() =>
  overviewRuns.value.filter((run) => run.status === 'completed' && run.metrics),
)

function averageMetric(key: keyof EvalMetrics): number | null {
  const rows = scoredRuns.value
  if (!rows.length) {
    return null
  }
  return rows.reduce((sum, run) => sum + metricValue(run, key), 0) / rows.length
}

const completionRate = computed(() => {
  const rows = overviewRuns.value
  if (!rows.length) {
    return null
  }
  return rows.filter((run) => run.status === 'completed').length / rows.length
})

const totalCost = computed(() =>
  overviewRuns.value.reduce((sum, run) => sum + metricValue(run, 'totalCost'), 0),
)

const HEADLINE_META: Array<{ key: keyof EvalMetrics; label: string }> = [
  { key: 'recall', label: '召回率' },
  { key: 'faithfulness', label: '忠实度' },
  { key: 'relevancy', label: '相关度' },
]

const headlineMetrics = computed(() =>
  HEADLINE_META.map((meta) => {
    const value = averageMetric(meta.key)
    return {
      ...meta,
      text: formatPercent(value),
      width: value === null ? 0 : Math.max(2, Math.round(value * 100)),
    }
  }),
)

const QUALITY_META: Array<{ key: keyof EvalMetrics; label: string }> = [
  { key: 'recall', label: '召回率' },
  { key: 'mrr', label: 'MRR' },
  { key: 'faithfulness', label: '忠实度' },
  { key: 'relevancy', label: '相关度' },
  { key: 'contextPrecision', label: '上下文精度' },
]

const qualityMetrics = computed(() =>
  QUALITY_META.map((meta) => {
    const value = averageMetric(meta.key)
    return {
      ...meta,
      text: formatPercent(value),
      width: value === null ? 0 : Math.max(2, Math.round(value * 100)),
    }
  }),
)

const trendItems = computed(() => scoredRuns.value.slice(0, 10).reverse())

const trendChart = computed(() => {
  const width = 480
  const height = 190
  const paddingX = 30
  const paddingTop = 10
  const paddingBottom = 18
  const innerWidth = width - paddingX * 2
  const innerHeight = height - paddingTop - paddingBottom
  const items = trendItems.value
  const values = items.flatMap((run) => [
    metricValue(run, 'recall'),
    metricValue(run, 'faithfulness'),
  ])
  const rawMin = values.length ? Math.min(...values) : 0
  const domainMin = Math.max(0, Math.min(0.8, Math.floor((rawMin - 0.05) * 10) / 10))
  const span = 1 - domainMin || 1
  const xOf = (index: number): number =>
    items.length <= 1 ? width / 2 : paddingX + (index / (items.length - 1)) * innerWidth
  const yOf = (value: number): number =>
    paddingTop +
    (1 - Math.min(1, Math.max(0, (value - domainMin) / span))) * innerHeight
  const series = (key: keyof EvalMetrics) =>
    items.map((run, index) => ({
      x: xOf(index),
      y: yOf(metricValue(run, key)),
      value: metricValue(run, key),
      label: run.name,
    }))
  const recall = series('recall')
  const faithfulness = series('faithfulness')
  const toPolyline = (points: Array<{ x: number; y: number }>): string =>
    points.map((point) => `${point.x.toFixed(1)},${point.y.toFixed(1)}`).join(' ')
  return {
    width,
    height,
    paddingX,
    grid: [0, 0.25, 0.5, 0.75, 1].map((ratio) => {
      const value = domainMin + ratio * span
      return { y: yOf(value), label: `${Math.round(value * 100)}%` }
    }),
    recall,
    faithfulness,
    recallLine: toPolyline(recall),
    faithfulnessLine: toPolyline(faithfulness),
  }
})

async function loadOverview(): Promise<void> {
  overviewLoading.value = true
  try {
    const result = await listRuns({
      datasetId: runDatasetId.value || undefined,
      page: 1,
      size: 100,
    })
    overviewRuns.value = result.items
    overviewTotal.value = result.total
  } catch {
    overviewRuns.value = []
    overviewTotal.value = 0
  } finally {
    overviewLoading.value = false
  }
}

async function refreshOverview(): Promise<void> {
  await Promise.all([loadOverview(), loadRuns()])
}

/* ---------- 数据集 ---------- */

const datasets = ref<EvalDataset[]>([])
const datasetTotal = ref(0)
const datasetPage = ref(1)
const datasetLoading = ref(false)
const errorMessage = ref('')

async function loadDatasets(): Promise<void> {
  datasetLoading.value = true
  errorMessage.value = ''
  try {
    const result = await listDatasets({ page: datasetPage.value, size: datasetPageSize.value })
    datasets.value = result.items
    datasetTotal.value = result.total
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '数据集加载失败')
  } finally {
    datasetLoading.value = false
  }
}

function handleDatasetPageChange(payload: { page: number; size: number }): void {
  datasetPage.value = payload.page
  datasetPageSize.value = payload.size
  void runAction('dataset-page', loadDatasets)
}

const showDatasetForm = ref(false)
const datasetSaving = ref(false)
const editingDatasetId = ref('')
const datasetForm = reactive({
  name: '',
  description: '',
  visibility: 'private' as DatasetVisibility,
})

function openCreateDataset(): void {
  editingDatasetId.value = ''
  datasetForm.name = ''
  datasetForm.description = ''
  datasetForm.visibility = 'private'
  showDatasetForm.value = true
}

function openEditDataset(dataset: EvalDataset): void {
  editingDatasetId.value = dataset.id
  datasetForm.name = dataset.name
  datasetForm.description = dataset.description ?? ''
  datasetForm.visibility = dataset.visibility
  showDatasetForm.value = true
}

async function submitDataset(): Promise<void> {
  if (!datasetForm.name.trim()) {
    ElMessage.warning('请输入数据集名称')
    return
  }
  datasetSaving.value = true
  try {
    const payload = {
      name: datasetForm.name.trim(),
      description: datasetForm.description.trim(),
      visibility: datasetForm.visibility,
    }
    if (editingDatasetId.value) {
      await updateDataset(editingDatasetId.value, payload)
      ElMessage.success('数据集已更新')
    } else {
      await createDataset(payload)
      ElMessage.success('数据集已创建')
    }
    showDatasetForm.value = false
    await loadDatasets()
  } catch (error) {
    showApiError(error, '保存失败')
  } finally {
    datasetSaving.value = false
  }
}

async function removeDataset(dataset: EvalDataset): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认删除数据集「${dataset.name}」？用例将一并删除且不可恢复。`,
      '删除数据集',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await deleteDataset(dataset.id)
    ElMessage.success('数据集已删除')
    if (caseDataset.value?.id === dataset.id) {
      closeCases()
    }
    await loadDatasets()
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

/* ---------- 用例 ---------- */

const caseDataset = ref<EvalDataset | null>(null)
const cases = ref<EvalCase[]>([])
const caseTotal = ref(0)
const casePage = ref(1)
const casesLoading = ref(false)
const caseError = ref('')

function openCases(dataset: EvalDataset): void {
  caseDataset.value = dataset
  casePage.value = 1
  cases.value = []
  caseTotal.value = 0
  importResult.value = null
  void loadCases()
}

function closeCases(): void {
  caseDataset.value = null
  cases.value = []
  caseTotal.value = 0
  casePage.value = 1
  caseError.value = ''
}

async function loadCases(): Promise<void> {
  if (!caseDataset.value) {
    return
  }
  casesLoading.value = true
  caseError.value = ''
  try {
    const result = await listCases(caseDataset.value.id, {
      page: casePage.value,
      size: casePageSize.value,
    })
    cases.value = result.items
    caseTotal.value = result.total
  } catch (error) {
    caseError.value = apiErrorMessage(error, '用例加载失败')
  } finally {
    casesLoading.value = false
  }
}

function handleCasePageChange(payload: { page: number; size: number }): void {
  casePage.value = payload.page
  casePageSize.value = payload.size
  void runAction('case-page', loadCases)
}

const showCaseForm = ref(false)
const caseSaving = ref(false)
const editingCaseId = ref('')
const caseForm = reactive({
  caseKey: '',
  question: '',
  groundTruth: '',
  kbIds: [] as string[],
  chunkIds: [] as string[],
  tagsText: '',
  difficulty: 'easy' as CaseDifficulty,
})

/* ---------- 相关片段级联选择：知识库 → 文档 → 切片 ---------- */

const caseDocOptions = ref<KnowledgeDocument[]>([])
const caseDocLoading = ref(false)
const caseChunkDocId = ref('')
const caseChunkOptions = ref<KnowledgeChunk[]>([])
const caseChunkLoading = ref(false)
/** 已选切片的标签（跨文档累积，切换文档后仍可读） */
const selectedChunkTags = ref<{ id: string; label: string }[]>([])

function chunkOptionLabel(seq: number, content: string, docName: string): string {
  const text = (content ?? '').replace(/\s+/g, ' ').slice(0, 50)
  const where = docName ? `${docName} · ` : ''
  return `${where}#${seq} ${text}`
}

function caseDocName(docId: string): string {
  return caseDocOptions.value.find((doc) => doc.id === docId)?.name ?? ''
}

/** 片段下拉完整选项：当前文档切片 + 已选但不在当前文档里的切片 */
const caseChunkChoices = computed(() => {
  const docName = caseDocName(caseChunkDocId.value)
  const current = caseChunkOptions.value.map((chunk) => ({
    value: chunk.chunkId,
    label: chunkOptionLabel(chunk.seq, chunk.content, docName),
  }))
  const currentIds = new Set(current.map((item) => item.value))
  const persisted = selectedChunkTags.value
    .filter((tag) => !currentIds.has(tag.id))
    .map((tag) => ({ value: tag.id, label: tag.label }))
  return [...current, ...persisted]
})

/** 知识库选择变化后，加载所选知识库的文档列表（重置文档与片段选项，保留已选片段） */
async function loadCaseDocOptions(): Promise<void> {
  caseDocOptions.value = []
  caseChunkDocId.value = ''
  caseChunkOptions.value = []
  const ids = [...caseForm.kbIds]
  if (!ids.length) {
    return
  }
  caseDocLoading.value = true
  try {
    const results = await Promise.all(
      ids.map((kbId) => listDocuments(kbId, { page: 1, size: 100 }).catch(() => null)),
    )
    caseDocOptions.value = results.flatMap((result) => (result ? result.items : []))
  } finally {
    caseDocLoading.value = false
  }
}

/** 选中文档后加载其片段（上限 200） */
async function loadCaseChunkOptions(): Promise<void> {
  caseChunkOptions.value = []
  if (!caseChunkDocId.value) {
    return
  }
  caseChunkLoading.value = true
  try {
    const result = await listChunks(caseChunkDocId.value, { page: 1, size: 200 })
    caseChunkOptions.value = result.items
  } catch {
    caseChunkOptions.value = []
  } finally {
    caseChunkLoading.value = false
  }
}

function onCaseChunksChange(ids: string[]): void {
  caseForm.chunkIds = [...ids]
  const labels = new Map(caseChunkChoices.value.map((item) => [item.value, item.label]))
  selectedChunkTags.value = ids.map((id) => ({ id, label: labels.get(id) ?? id }))
}

/** 编辑回显：解析既有切片的展示标签，失败（切片已删）退化为裸 ID */
async function resolveChunkTags(ids: string[]): Promise<void> {
  const entries = await Promise.all(
    ids.map(async (id) => {
      try {
        const detail = await getChunkDetail(id)
        const where = detail.docName ? `${detail.docName} · ` : ''
        return { id, label: `${where}#${detail.seq} ${detail.content.replace(/\s+/g, ' ').slice(0, 50)}` }
      } catch {
        return { id, label: id }
      }
    }),
  )
  selectedChunkTags.value = entries
}

function resetCaseForm(): void {
  editingCaseId.value = ''
  caseForm.caseKey = ''
  caseForm.question = ''
  caseForm.groundTruth = ''
  caseForm.kbIds = []
  caseForm.chunkIds = []
  caseForm.tagsText = ''
  caseForm.difficulty = 'easy'
  caseDocOptions.value = []
  caseChunkDocId.value = ''
  caseChunkOptions.value = []
  selectedChunkTags.value = []
}

function openCreateCase(): void {
  resetCaseForm()
  void loadKbOptions()
  showCaseForm.value = true
}

function openEditCase(item: EvalCase): void {
  editingCaseId.value = item.id
  caseForm.caseKey = item.caseKey
  caseForm.question = item.question
  caseForm.groundTruth = item.groundTruth
  caseForm.kbIds = [...(item.kbIds ?? [])]
  caseForm.chunkIds = [...(item.relevantChunkIds ?? [])]
  caseForm.tagsText = (item.tags ?? []).join(',')
  caseForm.difficulty = item.difficulty
  caseDocOptions.value = []
  caseChunkDocId.value = ''
  caseChunkOptions.value = []
  selectedChunkTags.value = []
  void loadKbOptions()
  void resolveChunkTags(caseForm.chunkIds)
  showCaseForm.value = true
}

async function submitCase(): Promise<void> {
  if (!caseDataset.value) {
    return
  }
  if (!caseForm.question.trim() || !caseForm.groundTruth.trim()) {
    ElMessage.warning('问题与标准答案不能为空')
    return
  }
  const payload: EvalCaseInput = {
    caseKey: caseForm.caseKey.trim() || undefined,
    question: caseForm.question.trim(),
    groundTruth: caseForm.groundTruth.trim(),
    kbIds: [...caseForm.kbIds],
    relevantChunkIds: [...caseForm.chunkIds],
    tags: splitIds(caseForm.tagsText),
    difficulty: caseForm.difficulty,
  }
  caseSaving.value = true
  try {
    if (editingCaseId.value) {
      await updateCase(editingCaseId.value, payload)
      ElMessage.success('用例已更新')
    } else {
      const result = await createCases(caseDataset.value.id, [payload])
      ElMessage.success(`用例已创建，成功 ${result.created} 条`)
    }
    showCaseForm.value = false
    await Promise.all([loadCases(), loadDatasets()])
  } catch (error) {
    showApiError(error, '保存失败')
  } finally {
    caseSaving.value = false
  }
}

async function removeCase(item: EvalCase): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除用例「${item.caseKey}」？`, '删除用例', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await deleteCase(item.id)
    ElMessage.success('用例已删除')
    await Promise.all([loadCases(), loadDatasets()])
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

const importing = ref(false)
const importResult = ref<CaseImportResult | null>(null)

async function handleImportRequest(options: { file: File }): Promise<void> {
  if (!caseDataset.value) {
    return
  }
  importing.value = true
  try {
    const result = await importCases(caseDataset.value.id, options.file)
    importResult.value = result
    if (result.failed.length) {
      ElMessage.warning(`导入完成：成功 ${result.created} 行，失败 ${result.failed.length} 行`)
    } else {
      ElMessage.success(`导入完成：共 ${result.total} 行，成功 ${result.created} 行`)
    }
    casePage.value = 1
    await Promise.all([loadCases(), loadDatasets()])
  } catch (error) {
    showApiError(error, '导入失败')
  } finally {
    importing.value = false
  }
}

/** 生成并下载 JSONL 模板，字段与导入接口保持一致 */
function downloadTemplate(): void {
  const rows = [
    {
      caseKey: 'example-001',
      question: '公司的年假可以结转到下一年吗？',
      groundTruth: '可以，未休完的年假最多可结转 5 天至次年第一季度使用。',
      kbIds: [],
      relevantChunkIds: [],
      tags: ['制度', '示例'],
      difficulty: 'easy',
    },
    {
      caseKey: 'example-002',
      question: '出差住宿标准是多少？',
      groundTruth: '一线城市每晚不超过 600 元，其他城市不超过 400 元。',
      kbIds: [],
      relevantChunkIds: [],
      tags: ['报销', '示例'],
      difficulty: 'medium',
    },
  ]
  const content = `${rows.map((row) => JSON.stringify(row)).join('\n')}\n`
  const blob = new Blob([content], { type: 'application/x-ndjson;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = 'eval-cases-template.jsonl'
  link.click()
  URL.revokeObjectURL(url)
  ElMessage.success('模板已下载')
}

async function exportCases(): Promise<void> {
  if (!caseDataset.value) {
    return
  }
  try {
    await downloadCases(caseDataset.value)
    ElMessage.success('导出已开始')
  } catch (error) {
    showApiError(error, '导出失败')
  }
}

/* ---------- 发起评测 ---------- */

const showRunForm = ref(false)
const runSaving = ref(false)
const runForm = reactive({
  datasetId: '',
  datasetName: '',
  name: '',
  model: '',
  judgeModel: '',
  concurrency: 5,
  seed: 42,
  topK: 5,
  rerankEnabled: true,
  maxTokens: 1024,
  promptKey: '',
  promptVersion: '' as number | '',
  kbIds: [] as string[],
})

const promptOptions = ref<PromptSummary[]>([])
const promptVersions = ref<PromptVersion[]>([])
const promptVersionLoading = ref(false)
const modelOptions = ref<ModelOption[]>([])
const kbOptions = ref<KnowledgeBase[]>([])
const estimate = ref<EvalEstimate | null>(null)
const estimateLoading = ref(false)

/** 下拉数据来源：模型配置（官方 + 个人） */
const modelOptionLabel = (item: ModelOption): string =>
  item.official ? `${item.name} · ${item.modelName}（官方）` : `${item.name} · ${item.modelName}`

const promptVersionLabel = (item: PromptVersion): string => {
  const statusText =
    item.status === 'active' ? '已发布' : item.status === 'draft' ? '草稿' : '已归档'
  return `v${item.version} · ${statusText}`
}

/** 按 PRD §5.6.2 组装配置：TopK 统一作用于三路召回，重排与最大 token 显式传递 */
function buildRunConfig(): EvalRunConfig {
  const topK = Math.min(20, Math.max(1, Number(runForm.topK) || 5))
  const config: EvalRunConfig = {
    model: runForm.model.trim(),
    judgeModel: runForm.judgeModel.trim() || undefined,
    concurrency: Number(runForm.concurrency) || undefined,
    seed: Number.isFinite(Number(runForm.seed)) ? Number(runForm.seed) : undefined,
    maxTokens: Number(runForm.maxTokens) || undefined,
    retrieval: {
      denseTopK: topK,
      sparseTopK: topK,
      rerankTopK: topK,
      rrfK: 60,
      rerankMinScore: 0.2,
      rerankEnabled: runForm.rerankEnabled,
    },
  }
  if (runForm.kbIds.length) {
    config.kbIds = [...runForm.kbIds]
  }
  if (runForm.promptKey && runForm.promptVersion !== '') {
    config.promptVersions = { [runForm.promptKey]: Number(runForm.promptVersion) }
  }
  return config
}

/** T-09：配置变化后刷新预估消耗，失败时静默隐藏 */
async function refreshEstimate(): Promise<void> {
  if (!runForm.datasetId) {
    return
  }
  estimateLoading.value = true
  try {
    estimate.value = await estimateRun({ datasetId: runForm.datasetId, config: buildRunConfig() })
  } catch {
    estimate.value = null
  } finally {
    estimateLoading.value = false
  }
}

async function loadPromptOptions(): Promise<void> {
  try {
    const result = await listPrompts()
    promptOptions.value = result.items
  } catch {
    promptOptions.value = []
  }
}

async function loadModelOptions(): Promise<void> {
  try {
    modelOptions.value = await listModelOptions()
  } catch {
    modelOptions.value = []
  }
}

async function loadKbOptions(): Promise<void> {
  try {
    const result = await listKnowledgeBases({ page: 1, size: 100 })
    kbOptions.value = result.items
  } catch {
    kbOptions.value = []
  }
}

/** 选择 Prompt 模板后加载其全部版本，默认选中已发布版本 */
async function loadPromptVersions(key: string): Promise<void> {
  promptVersions.value = []
  runForm.promptVersion = ''
  if (!key) {
    return
  }
  promptVersionLoading.value = true
  try {
    const detail = await getPrompt(key)
    promptVersions.value = [...detail.versions].sort((a, b) => b.version - a.version)
    const active = promptVersions.value.find((item) => item.status === 'active')
    runForm.promptVersion = active ? active.version : ''
  } catch {
    promptVersions.value = []
  } finally {
    promptVersionLoading.value = false
  }
}

/** 切换 Prompt 模板：重新拉取版本列表，并刷新预估 */
function onPromptKeyChange(key: string): void {
  promptVersions.value = []
  runForm.promptVersion = ''
  if (!key) {
    void refreshEstimate()
    return
  }
  void loadPromptVersions(key).then(() => refreshEstimate())
}

function openRunForm(dataset: EvalDataset): void {
  runForm.datasetId = dataset.id
  runForm.datasetName = dataset.name
  runForm.name = ''
  runForm.model = modelOptions.value[0]?.modelName ?? ''
  runForm.judgeModel = ''
  runForm.concurrency = 5
  runForm.seed = 42
  runForm.topK = 5
  runForm.rerankEnabled = true
  runForm.maxTokens = 1024
  runForm.promptKey = ''
  runForm.promptVersion = ''
  runForm.kbIds = []
  promptVersions.value = []
  estimate.value = null
  showRunForm.value = true
  void loadPromptOptions()
  void loadKbOptions()
  void loadModelOptions().then(() => {
    if (!runForm.model) {
      runForm.model = modelOptions.value[0]?.modelName ?? ''
    }
  })
  void refreshEstimate()
}

async function submitRun(): Promise<void> {
  if (!runForm.model.trim()) {
    ElMessage.warning('请选择模型')
    return
  }
  const config = buildRunConfig()
  runSaving.value = true
  try {
    const created = await createRun({
      datasetId: runForm.datasetId,
      name: runForm.name.trim() || undefined,
      config,
    })
    showRunForm.value = false
    ElMessage.success(`评测已创建：${created.name}`)
    await router.replace({ path: '/eval', query: { tab: 'runs' } })
    void loadOverview()
  } catch (error) {
    showApiError(error, '创建失败')
  } finally {
    runSaving.value = false
  }
}

/* ---------- 运行列表 ---------- */

const runs = ref<EvalRun[]>([])
const runTotal = ref(0)
const runPage = ref(1)
const runLoading = ref(false)
const runError = ref('')
const runStatus = ref('')
const runDatasetId = ref('')

let pollTimer: number | null = null

async function loadRuns(silent = false): Promise<void> {
  if (!silent) {
    runLoading.value = true
    runError.value = ''
  }
  try {
    const result = await listRuns({
      datasetId: runDatasetId.value || undefined,
      status: runStatus.value || undefined,
      page: runPage.value,
      size: runPageSize.value,
    })
    runs.value = result.items
    runTotal.value = result.total
  } catch (error) {
    if (!silent) {
      runError.value = apiErrorMessage(error, '评测运行加载失败')
    }
  } finally {
    runLoading.value = false
    ensurePolling()
  }
}

function ensurePolling(): void {
  const active = runs.value.some((item) => item.status === 'pending' || item.status === 'running')
  if (active && pollTimer === null) {
    pollTimer = window.setInterval(() => {
      if (!runLoading.value) {
        void loadRuns(true)
      }
    }, 3000)
  } else if (!active && pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}

function searchRuns(): void {
  runPage.value = 1
  void loadRuns()
  void loadOverview()
}

function handleRunPageChange(payload: { page: number; size: number }): void {
  runPage.value = payload.page
  runPageSize.value = payload.size
  void runAction('run-page', loadRuns)
}

async function handleCancel(run: EvalRun): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认取消评测「${run.name}」？`, '取消评测', {
      type: 'warning',
      confirmButtonText: '取消运行',
      cancelButtonText: '返回',
    })
  } catch {
    return
  }
  try {
    await cancelRun(run.id)
    ElMessage.success('评测已取消')
    await Promise.all([loadRuns(), loadOverview()])
  } catch (error) {
    showApiError(error, '取消失败')
  }
}

async function handleRetry(run: EvalRun): Promise<void> {
  try {
    await ElMessageBox.confirm('将以相同配置对失败用例新建一次运行，确认继续？', '重跑失败用例', {
      type: 'warning',
      confirmButtonText: '重跑',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await retryFailed(run.id)
    ElMessage.success('已创建重跑任务')
    await Promise.all([loadRuns(), loadOverview()])
  } catch (error) {
    showApiError(error, '重跑失败')
  }
}

/* ---------- 运行对比 ---------- */

const baseRunId = ref('')
const targetRunId = ref('')
const comparing = ref(false)
const showCompare = ref(false)
const compareResult = ref<EvalCompare | null>(null)

/** 这些指标越低越好，其余指标越高越好（用于判断劣化方向） */
const LOWER_IS_BETTER = new Set(['emptyRate', 'avgFirstTokenMs', 'totalCost'])

const CHANGE_LABELS: Record<string, string> = {
  improved: '改善',
  regressed: '劣化',
  unchanged: '持平',
}

function metricRegressed(metric: EvalCompareMetric): boolean {
  if (!metric.delta) {
    return false
  }
  return LOWER_IS_BETTER.has(metric.name) ? metric.delta > 0 : metric.delta < 0
}

function changeLabel(change: string): string {
  return CHANGE_LABELS[change] ?? change
}

const sortedCompareMetrics = computed(() => {
  const rows = compareResult.value?.metrics ?? []
  const rank = (metric: EvalCompareMetric): number =>
    metricRegressed(metric) ? 0 : metric.delta === 0 ? 2 : 1
  return [...rows].sort((a, b) => rank(a) - rank(b) || Math.abs(b.delta) - Math.abs(a.delta))
})

const sortedCompareCases = computed(() => {
  const rows = compareResult.value?.changedCases ?? []
  const rank = (item: EvalCompareCase): number =>
    item.change === 'regressed' ? 0 : item.change === 'improved' ? 1 : 2
  return [...rows].sort((a, b) => rank(a) - rank(b) || a.faithfulnessDelta - b.faithfulnessDelta)
})

async function runCompare(): Promise<void> {
  if (!baseRunId.value || !targetRunId.value) {
    ElMessage.warning('请选择基线与目标运行')
    return
  }
  if (baseRunId.value === targetRunId.value) {
    ElMessage.warning('基线与目标运行不能相同')
    return
  }
  comparing.value = true
  try {
    compareResult.value = await compareRuns(baseRunId.value, targetRunId.value)
    showCompare.value = true
  } catch (error) {
    showApiError(error, '对比失败')
  } finally {
    comparing.value = false
  }
}

watch(tab, (next) => {
  if (next === 'runs') {
    void loadRuns()
  } else if (next === 'datasets') {
    void loadDatasets()
  } else {
    void loadOverview()
  }
})

onMounted(() => {
  void loadDatasets()
  void loadOverview()
  if (tab.value === 'runs') {
    void loadRuns()
  }
})

onUnmounted(() => {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
})
</script>

<template>
  <div class="page eval">
    <header class="eval__header">
      <div>
        <h1 class="eval__title">评测中心</h1>
        <p class="text-secondary">用标准答案衡量检索问答质量，跟踪每次改动带来的指标变化</p>
      </div>
      <div v-if="tab === 'overview'" class="eval__header-actions">
        <el-button :loading="isLoading('refresh') || overviewLoading" @click="runAction('refresh', refreshOverview)">
          刷新
        </el-button>
      </div>
    </header>

    <nav class="eval__tabs">
      <button
        type="button"
        class="eval__tab"
        :class="{ 'eval__tab--active': tab === 'overview' }"
        @click="switchTab('overview')"
      >
        概览
      </button>
      <button
        type="button"
        class="eval__tab"
        :class="{ 'eval__tab--active': tab === 'datasets' }"
        @click="switchTab('datasets')"
      >
        数据集
      </button>
      <button
        type="button"
        class="eval__tab"
        :class="{ 'eval__tab--active': tab === 'runs' }"
        @click="switchTab('runs')"
      >
        评测运行
      </button>
    </nav>

    <template v-if="tab === 'overview'">
    <section class="eval__overview">
      <article class="overview__summary">
        <header class="overview__summary-head">
          <div>
            <h2 class="overview__title">质量概览</h2>
            <p class="overview__hint">
              基于 {{ scoredRuns.length }} 次已完成运行的平均值
              <template v-if="overviewRuns.length">
                · 共 {{ overviewTotal }} 次运行 · 完成率 {{ formatPercent(completionRate) }}
              </template>
            </p>
          </div>
          <span class="overview__cost">累计成本 {{ formatCost(totalCost) }}</span>
        </header>
        <div class="overview__metrics">
          <div v-for="metric in headlineMetrics" :key="metric.key" class="overview__metric">
            <span class="overview__metric-label">{{ metric.label }}</span>
            <span class="overview__metric-value">{{ metric.text }}</span>
            <span class="overview__metric-track">
              <span class="overview__metric-fill" :style="{ width: `${metric.width}%` }"></span>
            </span>
          </div>
        </div>
      </article>

      <div class="chart-grid">
        <section class="chart-card">
          <header class="chart-card__head">
            <h2 class="chart-card__title">五维评分</h2>
            <span class="chart-card__hint">满分 100%</span>
          </header>
          <div v-if="!scoredRuns.length" class="chart-empty">还没有已完成的评测运行</div>
          <ul v-else class="metric-bars">
            <li v-for="metric in qualityMetrics" :key="metric.key" class="metric-bar">
              <div class="metric-bar__head">
                <span class="metric-bar__label">{{ metric.label }}</span>
                <span class="metric-bar__value">{{ metric.text }}</span>
              </div>
              <div class="metric-bar__track">
                <span
                  class="metric-bar__fill"
                  :style="{ width: `${metric.width}%` }"
                ></span>
              </div>
            </li>
          </ul>
        </section>

      <section class="chart-card chart-card--trend">
        <header class="chart-card__head">
          <div>
            <h2 class="chart-card__title">近期走势</h2>
            <p class="chart-card__hint">
              最近 {{ trendItems.length }} 次已完成运行的召回率与忠实度
            </p>
          </div>
          <div class="chart-legend">
            <span class="chart-legend__item">
              <i class="chart-legend__line chart-legend__line--recall"></i>召回率
            </span>
            <span class="chart-legend__item">
              <i class="chart-legend__line chart-legend__line--faithfulness"></i>忠实度
            </span>
          </div>
        </header>
        <div v-if="!trendItems.length" class="chart-empty">完成一次评测后即可查看走势</div>
        <template v-else>
          <svg
            class="trend"
            :viewBox="`0 0 ${trendChart.width} ${trendChart.height}`"
            role="img"
            aria-label="近期运行指标走势"
          >
            <line
              v-for="line in trendChart.grid"
              :key="`grid-${line.label}`"
              :x1="trendChart.paddingX"
              :x2="trendChart.width - trendChart.paddingX"
              :y1="line.y"
              :y2="line.y"
              class="trend__grid"
            />
            <text
              v-for="line in trendChart.grid"
              :key="`axis-${line.label}`"
              :x="4"
              :y="line.y + 4"
              class="trend__axis"
            >
              {{ line.label }}
            </text>
            <polyline :points="trendChart.recallLine" class="trend__line trend__line--recall" />
            <polyline
              :points="trendChart.faithfulnessLine"
              class="trend__line trend__line--faithfulness"
            />
            <circle
              v-for="(point, index) in trendChart.recall"
              :key="`recall-${index}`"
              :cx="point.x"
              :cy="point.y"
              r="4.5"
              class="trend__dot trend__dot--recall"
            >
              <title>{{ point.label }} · 召回 {{ formatPercent(point.value) }}</title>
            </circle>
            <circle
              v-for="(point, index) in trendChart.faithfulness"
              :key="`faith-${index}`"
              :cx="point.x"
              :cy="point.y"
              r="4.5"
              class="trend__dot trend__dot--faithfulness"
            >
              <title>{{ point.label }} · 忠实度 {{ formatPercent(point.value) }}</title>
            </circle>
          </svg>
          <div
            class="trend__labels"
            :style="{ gridTemplateColumns: `repeat(${trendItems.length}, minmax(0, 1fr))` }"
          >
            <span v-for="run in trendItems" :key="run.id" class="trend__label">{{ run.name }}</span>
          </div>
        </template>
      </section>
      </div>
    </section>
    </template>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <template v-if="tab === 'datasets'">
      <section class="eval__toolbar">
        <span class="text-secondary">共 {{ datasetTotal }} 个数据集</span>
        <el-button v-if="authStore.isAdmin" type="primary" @click="openCreateDataset">
          新建数据集
        </el-button>
      </section>

      <div v-if="datasetLoading" class="eval__hint">加载中…</div>
      <div v-else-if="!datasets.length" class="eval__hint">
        还没有数据集{{ authStore.isAdmin ? '，点击上方「新建数据集」开始' : '' }}
      </div>
      <div v-else class="dataset-grid">
        <article v-for="dataset in datasets" :key="dataset.id" class="dataset-card">
          <header class="dataset-card__head">
            <div class="dataset-card__title">
              <h3 class="dataset-card__name">{{ dataset.name }}</h3>
              <el-tag size="small" :type="dataset.visibility === 'public' ? 'success' : 'info'">
                {{ dataset.visibility === 'public' ? '公共' : '私有' }}
              </el-tag>
            </div>
            <p class="dataset-card__desc">{{ dataset.description || '暂无描述' }}</p>
          </header>
          <div class="dataset-card__meta">
            <span class="dataset-card__meta-item">
              <strong>{{ dataset.caseCount }}</strong>
              条用例
            </span>
            <span class="dataset-card__meta-item">更新于 {{ formatDateTime(dataset.updatedAt) }}</span>
          </div>
          <footer class="dataset-card__actions">
            <el-button size="small" :disabled="isRowPending(dataset.id)" @click="openCases(dataset)">
              查看用例
            </el-button>
            <el-button
              v-if="authStore.isAdmin"
              size="small"
              type="primary"
              plain
              :disabled="isRowPending(dataset.id)"
              @click="openRunForm(dataset)"
            >
              发起评测
            </el-button>
            <el-button
              v-if="authStore.isAdmin"
              size="small"
              :disabled="isRowPending(dataset.id)"
              @click="openEditDataset(dataset)"
            >
              编辑
            </el-button>
            <el-button
              v-if="authStore.isAdmin"
              size="small"
              type="danger"
              plain
              :loading="isLoading('remove-dataset', dataset.id)"
              :disabled="isRowPending(dataset.id)"
              @click="runAction('remove-dataset', () => removeDataset(dataset), dataset.id)"
            >
              删除
            </el-button>
          </footer>
        </article>
      </div>

      <TablePager
        v-if="datasetTotal > 0"
        :total="datasetTotal"
        :page="datasetPage"
        :size="datasetPageSize"
        :page-sizes="[9, 18, 36, 72]"
        :disabled="isLoading('dataset-page')"
        @change="handleDatasetPageChange"
      />
    </template>

    <template v-else-if="tab === 'runs'">
      <section class="eval__filters">
        <el-select
          v-model="runDatasetId"
          class="eval__select"
          :disabled="isLoading('refresh-runs')"
          @change="runAction('refresh-runs', searchRuns)"
        >
          <el-option label="全部数据集" value="" />
          <el-option
            v-for="dataset in datasets"
            :key="dataset.id"
            :label="dataset.name"
            :value="dataset.id"
          />
        </el-select>
        <el-select
          v-model="runStatus"
          class="eval__select"
          :disabled="isLoading('refresh-runs')"
          @change="runAction('refresh-runs', searchRuns)"
        >
          <el-option label="全部状态" value="" />
          <el-option label="排队中" value="pending" />
          <el-option label="运行中" value="running" />
          <el-option label="已完成" value="completed" />
          <el-option label="失败" value="failed" />
          <el-option label="已取消" value="cancelled" />
        </el-select>
        <el-button :loading="isLoading('refresh-runs') || runLoading" @click="runAction('refresh-runs', searchRuns)">
          刷新
        </el-button>
        <span class="eval__filters-count">共 {{ runTotal }} 次运行</span>
      </section>

      <section class="eval__compare">
        <span class="eval__compare-label">运行对比</span>
        <el-select v-model="baseRunId" class="eval__select">
          <el-option label="选择基线运行" value="" />
          <el-option
            v-for="run in overviewRuns"
            :key="run.id"
            :label="`${run.name}（${formatDateTime(run.createdAt)}）`"
            :value="run.id"
          />
        </el-select>
        <span class="text-muted">vs</span>
        <el-select v-model="targetRunId" class="eval__select">
          <el-option label="选择目标运行" value="" />
          <el-option
            v-for="run in overviewRuns"
            :key="run.id"
            :label="`${run.name}（${formatDateTime(run.createdAt)}）`"
            :value="run.id"
          />
        </el-select>
        <el-button :loading="comparing" @click="runCompare">对比</el-button>
      </section>

      <el-alert v-if="runError" :title="runError" type="error" show-icon :closable="false" />

      <div v-if="runLoading" class="eval__hint">加载中…</div>
      <div v-else-if="!runs.length" class="eval__hint">暂无评测运行</div>
      <div v-else class="eval__table-wrap runs__table-wrap">
        <table class="eval__table">
          <thead>
            <tr>
              <th>运行名称</th>
              <th>数据集</th>
              <th>状态</th>
              <th>进度</th>
              <th>用例</th>
              <th>质量</th>
              <th>创建时间</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="run in runs" :key="run.id">
              <td>
                <div class="eval__run-name">{{ run.name }}</div>
                <div class="eval__run-meta">
                  {{ run.createdByName || run.createdBy || '—' }}
                </div>
              </td>
              <td>{{ run.datasetName }}</td>
              <td>
                <el-tag size="small" :type="statusType(run.status)">
                  {{ statusLabels[run.status] }}
                </el-tag>
              </td>
              <td class="eval__progress-cell">
                <div class="eval__progress">
                  <span
                    class="eval__progress-bar"
                    :style="{ width: `${Math.min(100, Math.max(0, run.progress))}%` }"
                  ></span>
                </div>
                <span class="eval__progress-text">{{ run.progress }}%</span>
              </td>
              <td>
                {{ run.succeeded }}/{{ run.total }}
                <span v-if="run.failed" class="eval__failed">失败 {{ run.failed }}</span>
              </td>
              <td>
                <div v-if="run.metrics" class="eval__quality-cell">
                  <span class="eval__quality-item">
                    <span class="eval__quality-label">召回</span>
                    <span class="eval__quality-value">{{ formatPercent(run.metrics.recall) }}</span>
                  </span>
                  <span class="eval__quality-item">
                    <span class="eval__quality-label">忠实</span>
                    <span class="eval__quality-value">
                      {{ formatPercent(run.metrics.faithfulness) }}
                    </span>
                  </span>
                </div>
                <span v-else class="text-muted">—</span>
              </td>
              <td>{{ formatDateTime(run.createdAt) }}</td>
              <td>
                <div class="eval__row-actions">
                  <el-button
                    size="small"
                    :disabled="isRowPending(run.id)"
                    @click="router.push(`/eval/runs/${run.id}`)"
                  >
                    报告
                  </el-button>
                  <el-button
                    v-if="run.status === 'pending' || run.status === 'running'"
                    size="small"
                    type="warning"
                    plain
                    :loading="isLoading('cancel-run', run.id)"
                    :disabled="isRowPending(run.id)"
                    @click="runAction('cancel-run', () => handleCancel(run), run.id)"
                  >
                    取消
                  </el-button>
                  <el-button
                    v-if="run.failed > 0 && run.status !== 'running' && run.status !== 'pending'"
                    size="small"
                    :loading="isLoading('retry-run', run.id)"
                    :disabled="isRowPending(run.id)"
                    @click="runAction('retry-run', () => handleRetry(run), run.id)"
                  >
                    重跑失败
                  </el-button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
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
    </template>

    <!-- 数据集表单 -->
    <div v-if="showDatasetForm" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">{{ editingDatasetId ? '编辑数据集' : '新建数据集' }}</h2>
        <div class="field">
          <span class="field__label">名称</span>
          <el-input
            v-model="datasetForm.name"
            maxlength="64"
            placeholder="例如：制度问答评测集"
            :disabled="datasetSaving"
          />
        </div>
        <div class="field">
          <span class="field__label">描述</span>
          <el-input v-model="datasetForm.description" type="textarea" :rows="3" :disabled="datasetSaving" />
        </div>
        <div class="field">
          <span class="field__label">可见性</span>
          <el-select v-model="datasetForm.visibility" class="eval__select" :disabled="datasetSaving">
            <el-option label="私有" value="private" />
            <el-option label="公共" value="public" />
          </el-select>
        </div>
        <div class="modal__actions">
          <el-button :disabled="datasetSaving" @click="showDatasetForm = false">取消</el-button>
          <el-button type="primary" :loading="datasetSaving" @click="submitDataset">保存</el-button>
        </div>
      </div>
    </div>

    <!-- 用例面板 -->
    <div v-if="caseDataset" class="modal-mask">
      <div class="modal modal--wide">
        <header class="cases__head">
          <div>
            <h2 class="modal__title">{{ caseDataset.name }} · 用例</h2>
            <p class="text-secondary">共 {{ caseTotal }} 条，每页 {{ casePageSize }} 条</p>
          </div>
          <div v-if="authStore.isAdmin" class="cases__actions">
            <el-button size="small" type="primary" plain @click="openCreateCase">新增用例</el-button>
            <el-button size="small" @click="downloadTemplate">下载模板</el-button>
            <el-button
              size="small"
              :loading="isLoading('export-cases')"
              @click="runAction('export-cases', exportCases)"
            >
              导出 JSONL
            </el-button>
          </div>
        </header>

        <div v-if="authStore.isAdmin" class="cases__import">
          <el-upload
            class="cases__drop"
            drag
            :show-file-list="false"
            :http-request="handleImportRequest"
            :disabled="importing"
            accept=".jsonl,.txt,application/json"
          >
            <div class="cases__drop-inner">
              <span class="cases__drop-title">
                {{ importing ? '导入中，请稍候…' : '拖拽 JSONL 文件到此处，或点击选择文件' }}
              </span>
              <span class="cases__drop-hint">
                单次最多 1000 行 · 字段：caseKey / question / groundTruth / kbIds /
                relevantChunkIds / tags / difficulty
              </span>
            </div>
          </el-upload>
          <div
            v-if="importResult"
            class="cases__import-result"
            :class="{ 'cases__import-result--warn': importResult.failed.length }"
          >
            <div class="cases__import-summary">
              <strong>导入完成</strong>
              <span>
                共 {{ importResult.total }} 行 · 成功 {{ importResult.created }} 行 · 失败
                {{ importResult.failed.length }} 行
              </span>
              <el-button
                class="cases__import-clear"
                size="small"
                text
                @click="importResult = null"
              >
                清除
              </el-button>
            </div>
            <ul v-if="importResult.failed.length" class="cases__import-failures">
              <li v-for="failure in importResult.failed.slice(0, 5)" :key="failure.line">
                第 {{ failure.line }} 行：{{ failure.error }}
              </li>
            </ul>
          </div>
        </div>

        <el-alert v-if="caseError" :title="caseError" type="error" show-icon :closable="false" />

        <div v-if="casesLoading" class="eval__hint">加载中…</div>
        <div v-else-if="!cases.length" class="eval__hint">该数据集暂无用例</div>
        <div v-else class="eval__table-wrap cases__table-wrap">
          <table class="eval__table">
            <thead>
              <tr>
                <th>用例键</th>
                <th>问题</th>
                <th>难度</th>
                <th>标签</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in cases" :key="item.id">
                <td class="eval__mono">{{ item.caseKey }}</td>
                <td class="eval__question">{{ item.question }}</td>
                <td>{{ difficultyLabels[item.difficulty] }}</td>
                <td>
                  <div class="cases__tags">
                    <el-tag v-for="tag in item.tags ?? []" :key="tag" size="small" type="info">
                      {{ tag }}
                    </el-tag>
                    <span v-if="!item.tags?.length" class="text-muted">—</span>
                  </div>
                </td>
                <td>
                  <div v-if="authStore.isAdmin" class="eval__row-actions">
                    <el-button
                      size="small"
                      :disabled="isRowPending(item.id)"
                      @click="openEditCase(item)"
                    >
                      编辑
                    </el-button>
                    <el-button
                      size="small"
                      type="danger"
                      plain
                      :loading="isLoading('remove-case', item.id)"
                      :disabled="isRowPending(item.id)"
                      @click="runAction('remove-case', () => removeCase(item), item.id)"
                    >
                      删除
                    </el-button>
                  </div>
                  <span v-else class="text-muted">—</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <TablePager
          v-if="caseTotal > 0"
          :total="caseTotal"
          :page="casePage"
          :size="casePageSize"
          :page-sizes="[10, 20, 50, 100]"
          :disabled="isLoading('case-page')"
          @change="handleCasePageChange"
        />

        <div class="modal__actions">
          <el-button :disabled="importing" @click="closeCases">关闭</el-button>
        </div>
      </div>
    </div>

    <!-- 用例表单 -->
    <div v-if="showCaseForm" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">{{ editingCaseId ? '编辑用例' : '新增用例' }}</h2>
        <div class="field">
          <span class="field__label">用例键（留空由服务端生成）</span>
          <el-input v-model="caseForm.caseKey" maxlength="64" :disabled="caseSaving" />
        </div>
        <div class="field">
          <span class="field__label">问题</span>
          <el-input v-model="caseForm.question" type="textarea" :rows="2" :disabled="caseSaving" />
        </div>
        <div class="field">
          <span class="field__label">标准答案</span>
          <el-input v-model="caseForm.groundTruth" type="textarea" :rows="3" :disabled="caseSaving" />
        </div>
        <div class="field">
          <span class="field__label">知识库（可多选）</span>
          <el-select
            v-model="caseForm.kbIds"
            class="eval__select"
            multiple
            filterable
            clearable
            collapse-tags
            collapse-tags-tooltip
            placeholder="按名称选择要检索的知识库"
            :disabled="caseSaving"
            @change="loadCaseDocOptions"
          >
            <el-option
              v-for="item in kbOptions"
              :key="item.id"
              :label="item.name"
              :value="item.id"
            />
          </el-select>
          <span class="field__hint">评测执行时从这些知识库中检索；相关片段需从所选知识库的文档中挑选。</span>
        </div>
        <div class="field">
          <span class="field__label">文档（用于挑选相关片段）</span>
          <el-select
            v-model="caseChunkDocId"
            class="eval__select"
            filterable
            clearable
            placeholder="先选择知识库，再选文档"
            :loading="caseDocLoading"
            :disabled="caseSaving || !caseForm.kbIds.length"
            @change="loadCaseChunkOptions"
          >
            <el-option-group
              v-for="kbId in caseForm.kbIds"
              :key="kbId"
              :label="kbOptions.find((kb) => kb.id === kbId)?.name ?? kbId"
            >
              <el-option
                v-for="doc in caseDocOptions.filter((item) => item.kbId === kbId)"
                :key="doc.id"
                :label="doc.name"
                :value="doc.id"
              />
            </el-option-group>
          </el-select>
        </div>
        <div class="field">
          <span class="field__label">相关片段（可多选，跨文档累积）</span>
          <el-select
            v-model="caseForm.chunkIds"
            class="eval__select"
            multiple
            filterable
            clearable
            collapse-tags
            collapse-tags-tooltip
            placeholder="评测检索时应命中的切片"
            :loading="caseChunkLoading"
            :disabled="caseSaving"
            @change="onCaseChunksChange"
          >
            <el-option
              v-for="item in caseChunkChoices"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <span class="field__hint">
            召回率与 MRR 基于这些切片计算，不选则该用例不参与检索指标；也可在知识库切片列表勾选后「加入评测」自动带出。
          </span>
        </div>
        <div class="field">
          <span class="field__label">标签（逗号分隔）</span>
          <el-input v-model="caseForm.tagsText" placeholder="制度,单跳" :disabled="caseSaving" />
        </div>
        <div class="field">
          <span class="field__label">难度</span>
          <el-select v-model="caseForm.difficulty" class="eval__select" :disabled="caseSaving">
            <el-option label="简单" value="easy" />
            <el-option label="中等" value="medium" />
            <el-option label="困难" value="hard" />
          </el-select>
        </div>
        <div class="modal__actions">
          <el-button :disabled="caseSaving" @click="showCaseForm = false">取消</el-button>
          <el-button type="primary" :loading="caseSaving" @click="submitCase">保存</el-button>
        </div>
      </div>
    </div>

    <!-- 发起评测 -->
    <div v-if="showRunForm" class="modal-mask">
      <div class="modal modal--run">
        <h2 class="modal__title">发起评测 · {{ runForm.datasetName }}</h2>
        <div class="field">
          <span class="field__label">运行名称（可选）</span>
          <el-input v-model="runForm.name" maxlength="64" placeholder="例如：v1.2 重排对比" :disabled="runSaving" />
        </div>
        <div class="field">
          <span class="field__label">模型</span>
          <el-select
            v-model="runForm.model"
            class="eval__select"
            filterable
            allow-create
            default-first-option
            placeholder="请选择模型"
            :disabled="runSaving"
            @change="refreshEstimate"
          >
            <el-option
              v-for="item in modelOptions"
              :key="item.id"
              :label="modelOptionLabel(item)"
              :value="item.modelName"
            />
          </el-select>
          <span class="field__hint">
            来源于「<router-link class="field__link" to="/models">模型配置</router-link>」，无可选模型时请先到该页面新增官方或个人模型。
          </span>
        </div>
        <div class="field">
          <span class="field__label">评判模型（可选）</span>
          <el-select
            v-model="runForm.judgeModel"
            class="eval__select"
            filterable
            allow-create
            clearable
            default-first-option
            placeholder="留空则与生成模型相同"
            :disabled="runSaving"
            @change="refreshEstimate"
          >
            <el-option
              v-for="item in modelOptions"
              :key="item.id"
              :label="modelOptionLabel(item)"
              :value="item.modelName"
            />
          </el-select>
          <span class="field__hint">用于给生成的答案打分，留空时复用上面的模型。</span>
        </div>
        <div class="eval__form-grid">
          <div class="field">
            <span class="field__label">Prompt 模板</span>
            <el-select
              v-model="runForm.promptKey"
              class="eval__select"
              clearable
              placeholder="不选则使用系统当前生效版本"
              :disabled="runSaving"
              @change="onPromptKeyChange"
            >
              <el-option
                v-for="item in promptOptions"
                :key="item.key"
                :label="`${item.name}（${item.key}）`"
                :value="item.key"
              />
            </el-select>
          </div>
          <div class="field">
            <span class="field__label">Prompt 版本</span>
            <el-select
              v-model="runForm.promptVersion"
              class="eval__select"
              :disabled="!runForm.promptKey || runSaving"
              :loading="promptVersionLoading"
              placeholder="默认使用已发布版本"
              @change="refreshEstimate"
            >
              <el-option
                v-for="item in promptVersions"
                :key="item.id"
                :label="promptVersionLabel(item)"
                :value="item.version"
              />
            </el-select>
          </div>
        </div>
        <span class="field__hint">
          Prompt 模板与版本来自「<router-link class="field__link" to="/admin/prompts">Prompt 管理</router-link>」，需先新建并发布版本；不选则由系统使用当前生效版本。
        </span>
        <div class="eval__form-grid">
          <div class="field">
            <span class="field__label">TopK（1-20）</span>
            <el-input-number
              v-model.number="runForm.topK"
              :min="1"
              :max="20"
              controls-position="right"
              :disabled="runSaving"
              @change="refreshEstimate"
            />
            <span class="field__hint">每路召回取回的候选片段数，越大召回越全但更慢、更耗 token，建议 5-10。</span>
          </div>
          <div class="field">
            <span class="field__label">最大 token（64-8192）</span>
            <el-input-number
              v-model.number="runForm.maxTokens"
              :min="64"
              :max="8192"
              controls-position="right"
              :disabled="runSaving"
              @change="refreshEstimate"
            />
            <span class="field__hint">单条答案允许生成的最大长度，评测场景 1024 通常足够。</span>
          </div>
          <div class="field">
            <span class="field__label">并发（1-10）</span>
            <el-input-number
              v-model.number="runForm.concurrency"
              :min="1"
              :max="10"
              controls-position="right"
              :disabled="runSaving"
            />
            <span class="field__hint">同时发起的模型请求数，越大越快但容易触发模型限流，建议 3-5。</span>
          </div>
          <div class="field">
            <span class="field__label">随机种子</span>
            <el-input-number
              v-model.number="runForm.seed"
              controls-position="right"
              :disabled="runSaving"
            />
            <span class="field__hint">固定种子可让结果可复现，对比两次评测时请保持一致。</span>
          </div>
        </div>
        <div class="field field--inline">
          <span class="field__label">是否重排</span>
          <el-checkbox v-model="runForm.rerankEnabled" :disabled="runSaving" @change="refreshEstimate">
            启用重排
          </el-checkbox>
        </div>
        <span class="field__hint">开启后对召回候选再做一次重排，命中更准但耗时增加。</span>
        <div class="field">
          <span class="field__label">知识库（可多选）</span>
          <el-select
            v-model="runForm.kbIds"
            class="eval__select"
            multiple
            filterable
            clearable
            collapse-tags
            collapse-tags-tooltip
            placeholder="不选则遍历全部知识库"
            :disabled="runSaving"
            @change="refreshEstimate"
          >
            <el-option
              v-for="item in kbOptions"
              :key="item.id"
              :label="item.name"
              :value="item.id"
            />
          </el-select>
          <span class="field__hint">不选择时默认遍历全部知识库；多选可把召回范围限定在指定库。</span>
        </div>
        <div class="eval__estimate">
          <span v-if="estimateLoading">预估中…</span>
          <span v-else-if="estimate">
            预估：{{ estimate.caseCount }} 条用例 · 约 {{ estimate.estimatedCalls }} 次模型调用 ·
            约 {{ estimate.estimatedTokens }} tokens（单条最大 {{ estimate.maxTokens }}）
          </span>
          <span v-else>暂无预估</span>
        </div>
        <div class="modal__actions">
          <el-button :disabled="runSaving" @click="showRunForm = false">取消</el-button>
          <el-button type="primary" :loading="runSaving" @click="submitRun">开始评测</el-button>
        </div>
      </div>
    </div>

    <!-- 运行对比 -->
    <div v-if="showCompare" class="modal-mask">
      <div class="modal modal--wide">
        <h2 class="modal__title">运行对比</h2>
        <template v-if="compareResult">
          <h3 class="compare__subtitle">指标对比</h3>
          <div v-if="!compareResult.metrics.length" class="eval__hint">暂无指标数据</div>
          <div v-else class="eval__table-wrap">
            <table class="eval__table">
              <thead>
                <tr>
                  <th>指标</th>
                  <th>基线</th>
                  <th>目标</th>
                  <th>差值</th>
                  <th>95% CI</th>
                  <th>显著性</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="metric in sortedCompareMetrics"
                  :key="metric.name"
                  :class="{
                    'compare__row--significant': metric.significant,
                    'compare__row--regressed': metricRegressed(metric),
                  }"
                >
                  <td class="eval__mono">{{ metric.name }}</td>
                  <td>{{ formatPercent(metric.base) }}</td>
                  <td>{{ formatPercent(metric.target) }}</td>
                  <td :class="metricRegressed(metric) ? 'compare__delta--regressed' : ''">
                    {{ formatDeltaArrow(metric.delta) }}
                  </td>
                  <td class="eval__mono">
                    [{{ formatPercent(metric.ciLow) }}, {{ formatPercent(metric.ciHigh) }}]
                  </td>
                  <td>
                    <el-tag size="small" :type="metric.significant ? 'success' : 'info'">
                      {{ metric.significant ? '显著' : '不显著' }}
                    </el-tag>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <h3 class="compare__subtitle">变化用例</h3>
          <div v-if="!compareResult.changedCases.length" class="eval__hint">暂无变化用例</div>
          <div v-else class="eval__table-wrap compare__cases">
            <table class="eval__table">
              <thead>
                <tr>
                  <th>用例键</th>
                  <th>召回变化</th>
                  <th>忠实度变化</th>
                  <th>结论</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="item in sortedCompareCases"
                  :key="item.caseId"
                  :class="{ 'compare__row--regressed': item.change === 'regressed' }"
                >
                  <td class="eval__mono">{{ item.caseKey }}</td>
                  <td :class="item.recallDelta < 0 ? 'compare__delta--regressed' : ''">
                    {{ formatDeltaArrow(item.recallDelta) }}
                  </td>
                  <td :class="item.faithfulnessDelta < 0 ? 'compare__delta--regressed' : ''">
                    {{ formatDeltaArrow(item.faithfulnessDelta) }}
                  </td>
                  <td :class="item.change === 'regressed' ? 'compare__delta--regressed' : ''">
                    {{ changeLabel(item.change) }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
        <div class="modal__actions">
          <el-button @click="showCompare = false">关闭</el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.eval {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.eval__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.eval__header-actions {
  display: flex;
  gap: var(--ah-space-2);
  align-items: center;
}

.eval__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.eval__tabs {
  display: flex;
  gap: var(--ah-space-2);
  border-bottom: 1px solid var(--ah-color-border);
}

.eval__tab {
  padding: var(--ah-space-2) var(--ah-space-3);
  border: none;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
}

.eval__tab--active {
  color: var(--ah-color-brand);
  border-bottom-color: var(--ah-color-brand);
  font-weight: 600;
}

.eval__toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.eval__filters,
.eval__compare {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.eval__compare {
  padding: var(--ah-space-3);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.eval__compare-label {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.eval__filters-count {
  margin-left: auto;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-muted);
}

/* ---------- 概览 ---------- */

.eval__overview {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.overview__summary {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-3) var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.overview__summary-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-3);
  flex-wrap: wrap;
}

.overview__title {
  font-size: 15px;
  font-weight: 600;
}

.overview__hint {
  margin-top: 2px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.overview__cost {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.overview__metrics {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--ah-space-5);
}

.overview__metric {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.overview__metric-label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.overview__metric-value {
  font-size: 28px;
  line-height: 1.15;
  font-weight: 600;
  letter-spacing: -0.01em;
}

.overview__metric-track {
  height: 3px;
  border-radius: 999px;
  background: var(--ah-color-border-strong);
  overflow: hidden;
}

.overview__metric-fill {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--ah-color-brand);
  transition: width 0.4s ease;
}

.chart-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.7fr);
  gap: var(--ah-space-3);
  align-items: stretch;
}

.chart-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-3);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.chart-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-3);
  flex-wrap: wrap;
}

.chart-card__title {
  font-size: 15px;
  font-weight: 600;
}

.chart-card__hint {
  margin-top: 2px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.chart-empty {
  padding: var(--ah-space-6);
  text-align: center;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
}

.metric-bars {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: 0;
  list-style: none;
}

.metric-bar {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.metric-bar__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
}

.metric-bar__label {
  font-size: var(--ah-font-size-sm);
}

.metric-bar__value {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.metric-bar__track {
  height: 8px;
  border-radius: 999px;
  background: var(--ah-color-border-strong);
  overflow: hidden;
}

.metric-bar__fill {
  display: block;
  height: 100%;
  border-radius: 999px;
  background: var(--ah-color-brand);
  transition: width 0.4s ease;
}

.trend {
  width: 100%;
  height: auto;
  display: block;
}

.trend__grid {
  stroke: var(--ah-color-border);
  stroke-width: 1;
}

.trend__axis {
  fill: var(--ah-color-text-muted);
  font-size: 14px;
}

.trend__line {
  fill: none;
  stroke-width: 2.4;
  stroke-linejoin: round;
  stroke-linecap: round;
}

.trend__line--recall {
  stroke: var(--ah-color-brand);
}

.trend__line--faithfulness {
  stroke: var(--ah-color-success);
}

.trend__dot--recall {
  fill: var(--ah-color-brand);
}

.trend__dot--faithfulness {
  fill: var(--ah-color-success);
}

.trend__labels {
  display: grid;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-2);
}

.trend__label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
  text-align: center;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chart-legend {
  display: flex;
  gap: var(--ah-space-3);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.chart-legend__item {
  display: flex;
  align-items: center;
  gap: 6px;
}

.chart-legend__line {
  display: inline-block;
  width: 16px;
  height: 3px;
  border-radius: 999px;
}

.chart-legend__line--recall {
  background: var(--ah-color-brand);
}

.chart-legend__line--faithfulness {
  background: var(--ah-color-success);
}

@media (max-width: 1180px) {
  .eval,
  .eval__overview {
    gap: var(--ah-space-2);
  }

  .chart-card {
    padding: var(--ah-space-2);
  }

  .metric-bars {
    gap: var(--ah-space-1);
  }

  .overview__summary {
    padding: var(--ah-space-2) var(--ah-space-3);
  }

  .overview__metric-value {
    font-size: 24px;
  }
}

@media (max-width: 760px) {
  .chart-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .chart-card--trend {
    grid-column: auto;
  }

  .kpi-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .status-chart {
    flex-wrap: wrap;
  }
}

/* ---------- 数据集卡片 ---------- */

.dataset-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: var(--ah-space-3);
}

.dataset-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  transition:
    border-color 0.2s ease,
    box-shadow 0.2s ease;
}

.dataset-card:hover {
  border-color: var(--ah-color-border-strong);
  box-shadow: var(--ah-shadow-sm);
}

.dataset-card__title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.dataset-card__name {
  font-size: 15px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dataset-card__desc {
  margin-top: var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.dataset-card__meta {
  display: flex;
  gap: var(--ah-space-4);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.dataset-card__meta strong {
  color: var(--ah-color-text);
  font-size: var(--ah-font-size-sm);
}

.dataset-card__actions {
  display: flex;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
  margin-top: auto;
}

.eval__select {
  width: 100%;
  max-width: 280px;
}

.eval__hint {
  padding: var(--ah-space-8);
  text-align: center;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.runs__table-wrap {
  /* 矮视口下保留可用高度，避免 max-height 被压到 0 导致表格不可见 */
  max-height: max(220px, calc(100vh - 452px));
  overflow: auto;
}

.runs__table-wrap .eval__table thead th {
  position: sticky;
  top: 0;
  z-index: 1;
  background: var(--ah-color-card);
}

.eval__table-wrap {
  overflow-x: auto;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.eval__table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.eval__table th,
.eval__table td {
  padding: var(--ah-space-2) var(--ah-space-3);
  text-align: left;
  border-bottom: 1px solid var(--ah-color-border);
  vertical-align: top;
}

.eval__table th {
  color: var(--ah-color-text-secondary);
  font-weight: 600;
  white-space: nowrap;
}

.eval__table tbody tr:last-child td {
  border-bottom: none;
}

.eval__question {
  max-width: 360px;
  word-break: break-all;
}

.eval__mono {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  word-break: break-all;
}

.eval__row-actions {
  display: flex;
  gap: var(--ah-space-1);
  flex-wrap: wrap;
}

.eval__run-name {
  font-weight: 600;
}

.eval__run-meta {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.eval__progress-cell {
  min-width: 140px;
}

.eval__progress {
  height: 6px;
  border-radius: 999px;
  background: var(--ah-color-border);
  overflow: hidden;
}

.eval__progress-bar {
  display: block;
  height: 100%;
  background: var(--ah-color-brand);
  transition: width 0.3s ease;
}

.eval__progress-text {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.eval__failed {
  margin-left: var(--ah-space-1);
  color: var(--ah-color-danger);
  font-size: var(--ah-font-size-xs);
}

.eval__quality-cell {
  display: flex;
  gap: var(--ah-space-3);
}

.eval__quality-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.eval__quality-label {
  font-size: 10px;
  color: var(--ah-color-text-muted);
}

.eval__quality-value {
  font-size: var(--ah-font-size-xs);
  font-weight: 600;
}

.eval__form-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--ah-space-3);
}

.field--inline {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.eval__estimate {
  padding: var(--ah-space-2) var(--ah-space-3);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-sm);
  background: var(--ah-color-card);
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
}

.cases__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-3);
  flex-wrap: wrap;
}

.cases__actions {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.cases__import {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.cases__drop {
  width: 100%;
}

.cases__drop :deep(.el-upload) {
  width: 100%;
}

.cases__drop :deep(.el-upload-dragger) {
  width: 100%;
  padding: var(--ah-space-4);
  background: var(--ah-color-card-muted);
  border: 1px dashed var(--ah-color-border-strong);
  border-radius: var(--ah-radius-md);
}

.cases__drop :deep(.el-upload-dragger:hover) {
  border-color: var(--ah-color-brand);
}

.cases__drop-inner {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.cases__drop-title {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text);
}

.cases__drop-hint {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.cases__import-result {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-3);
  border-radius: var(--ah-radius-md);
  background: color-mix(in srgb, var(--ah-color-success) 10%, var(--ah-color-card));
  border: 1px solid color-mix(in srgb, var(--ah-color-success) 35%, transparent);
}

.cases__import-result--warn {
  background: color-mix(in srgb, var(--ah-color-warning) 12%, var(--ah-color-card));
  border-color: color-mix(in srgb, var(--ah-color-warning) 40%, transparent);
}

.cases__import-summary {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
  font-size: var(--ah-font-size-sm);
}

.cases__import-clear {
  margin-left: auto;
}

.cases__import-failures {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding-left: var(--ah-space-4);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  list-style: disc;
}

.cases__tags {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-1);
}

.cases__table-wrap {
  max-height: 48vh;
  overflow: auto;
}

.compare__subtitle {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.compare__cases {
  max-height: 240px;
  overflow: auto;
}

.compare__row--significant {
  background: var(--ah-color-brand-soft);
}

.compare__row--regressed {
  background: rgba(220, 38, 38, 0.08);
}

.compare__delta--regressed {
  color: var(--ah-color-danger);
  font-weight: 600;
}

.modal-mask {
  position: fixed;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--ah-color-overlay);
  z-index: 200;
}

.modal {
  width: min(520px, calc(100vw - 32px));
  max-height: calc(100vh - 64px);
  overflow: auto;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-6);
  background: var(--ah-color-bg-elevated);
  border-radius: var(--ah-radius-lg);
  box-shadow: var(--ah-shadow-lg);
}

.modal--wide {
  width: min(960px, calc(100vw - 32px));
}

/* 发起评测表单字段较多，单独放宽，避免两列控件过窄 */
.modal--run {
  width: min(960px, calc(100vw - 32px));
}

.modal__title {
  font-size: 18px;
  font-weight: 600;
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

.field__hint {
  font-size: var(--ah-font-size-xs);
  line-height: 1.5;
  color: var(--ah-color-text-tertiary, var(--ah-color-text-secondary));
  opacity: 0.85;
}

.field__link {
  color: var(--ah-color-primary);
  text-decoration: none;
}

.field__link:hover {
  text-decoration: underline;
}

.modal__actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-2);
}
</style>
