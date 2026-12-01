<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import {
  ArrowLeft,
  FullScreen,
  MagicStick,
  QuestionFilled,
  Search,
  SetUp,
  Share,
  VideoPlay,
  ZoomIn,
  ZoomOut,
} from '@element-plus/icons-vue'
import {
  getWorkflow,
  listAvailablePrompts,
  listNodeRuns,
  publishWorkflow,
  rerunWorkflowStream,
  runWorkflowStream,
  saveWorkflow,
  unpublishWorkflow,
  validateWorkflow,
} from '@/api/modules/workflow'
import type { PromptOption } from '@/api/modules/workflow'
import { listKnowledgeBases } from '@/api/modules/knowledge'
import type { KnowledgeBase } from '@/types/knowledge'
import type {
  DagDefinition,
  DagEdge,
  DagNode,
  ValidationIssue,
  ValidationResult,
  WorkflowNodeRun,
  WorkflowNodeType,
  WorkflowStatus,
} from '@/types/workflow'
import { ulid } from '@/utils/id'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { formatDateTime } from '@/utils/time'
import { useActionLoading } from '@/composables/useActionLoading'

const NODE_W = 180
const NODE_H = 76
const GRID = 20
const PALETTE_MIME = 'application/x-workflow-node'
const NODE_TYPES: WorkflowNodeType[] = ['llm', 'tool', 'retriever', 'condition']
const SCALE_MIN = 0.4
const SCALE_MAX = 1.5
const SCALE_STEP = 0.1

const route = useRoute()
const router = useRouter()
const { run, isLoading } = useActionLoading('workflow-editor')

const workflowId = computed(() => String(route.params.id ?? ''))
const workflowName = ref('')
const version = ref(0)
const publishStatus = ref<WorkflowStatus>('draft')
const publishedAt = ref<number | null>(null)
const publishing = ref(false)

const publishHint = computed(() =>
  publishStatus.value === 'published' && publishedAt.value
    ? `发布于 ${formatDateTime(publishedAt.value)}`
    : '当前为草稿，发布后保存的修改会重新回到草稿',
)
const dag = ref<DagDefinition>({ version: 0, variables: {}, nodes: [], edges: [] })
const loading = ref(false)
const saving = ref(false)
const dirty = ref(false)
const errorMessage = ref('')
const validation = ref<ValidationResult | null>(null)
const selectedId = ref('')
const selectedEdgeId = ref('')
const linkSource = ref('')
const linkPos = ref<{ x: number; y: number } | null>(null)
const variablesText = ref('{}')
const variablesError = ref('')
const canvasInnerRef = ref<HTMLElement | null>(null)
const canvasWrapRef = ref<HTMLElement | null>(null)
const runStreamRef = ref<HTMLElement | null>(null)
const scale = ref(1)

const typeLabels: Record<WorkflowNodeType, string> = {
  llm: 'LLM',
  tool: '工具',
  retriever: '检索',
  condition: '条件',
}

const typeIcons: Record<WorkflowNodeType, unknown> = {
  llm: MagicStick,
  tool: SetUp,
  retriever: Search,
  condition: Share,
}

const typeHints: Record<WorkflowNodeType, string> = {
  llm: '调用大模型生成文本',
  tool: '调用 MCP 服务工具',
  retriever: '从知识库召回片段',
  condition: '按条件走 true / false 分支',
}

const canvasWidth = computed(() =>
  Math.max(1600, ...dag.value.nodes.map((node) => node.position.x + NODE_W + 240)),
)
const canvasHeight = computed(() =>
  Math.max(900, ...dag.value.nodes.map((node) => node.position.y + NODE_H + 200)),
)

const selected = computed(() => dag.value.nodes.find((node) => node.id === selectedId.value) ?? null)
const nodeMap = computed(() => {
  const map: Record<string, DagNode> = {}
  dag.value.nodes.forEach((node) => {
    map[node.id] = node
  })
  return map
})

interface EdgePath {
  id: string
  d: string
  label: string
  whenClass: string
  x: number
  y: number
}

const edgePaths = computed(() => {
  const paths: EdgePath[] = []
  for (const edge of dag.value.edges) {
    const source = nodeMap.value[edge.source]
    const target = nodeMap.value[edge.target]
    if (!source || !target) {
      continue
    }
    const x1 = source.position.x + NODE_W
    const y1 = source.position.y + NODE_H / 2
    const x2 = target.position.x
    const y2 = target.position.y + NODE_H / 2
    const dx = Math.max(40, Math.abs(x2 - x1) / 2)
    paths.push({
      id: edge.id,
      d: `M ${x1} ${y1} C ${x1 + dx} ${y1}, ${x2 - dx} ${y2}, ${x2} ${y2}`,
      label: edge.when ?? '',
      whenClass: edge.when === 'true' ? 'true' : edge.when === 'false' ? 'false' : 'default',
      x: (x1 + x2) / 2,
      y: (y1 + y2) / 2 - 6,
    })
  }
  return paths
})

const linkPreview = computed(() => {
  const sourceId = linkSource.value
  const pos = linkPos.value
  const source = sourceId ? nodeMap.value[sourceId] : null
  if (!source || !pos) {
    return null
  }
  const x1 = source.position.x + NODE_W
  const y1 = source.position.y + NODE_H / 2
  const dx = Math.max(40, Math.abs(pos.x - x1) / 2)
  return `M ${x1} ${y1} C ${x1 + dx} ${y1}, ${pos.x - dx} ${pos.y}, ${pos.x} ${pos.y}`
})

function isLinkableTarget(node: DagNode): boolean {
  if (!linkSource.value || node.id === linkSource.value) {
    return false
  }
  return !canReach(node.id, linkSource.value)
}

/* ---------- 加载与保存 ---------- */

async function load(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const workflow = await getWorkflow(workflowId.value)
    workflowName.value = workflow.name
    version.value = workflow.version
    publishStatus.value = workflow.status
    publishedAt.value = workflow.publishedAt ?? null
    const source = workflow.dag
    dag.value = {
      version: source?.version ?? workflow.version,
      variables: source?.variables ?? {},
      nodes: source?.nodes ?? [],
      edges: source?.edges ?? [],
    }
    variablesText.value = JSON.stringify(dag.value.variables ?? {}, null, 2)
    dirty.value = false
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '工作流加载失败')
  } finally {
    loading.value = false
  }
}

async function save(): Promise<boolean> {
  if (saving.value) {
    return false
  }
  if (variablesError.value) {
    ElMessage.warning('流程变量 JSON 未通过校验，请先修正')
    return false
  }
  saving.value = true
  try {
    const updated = await saveWorkflow(workflowId.value, version.value, dag.value)
    version.value = updated.version
    dag.value.version = updated.version
    dirty.value = false
    const fellBackToDraft = publishStatus.value === 'published' && updated.status === 'draft'
    publishStatus.value = updated.status
    publishedAt.value = updated.publishedAt ?? null
    if (fellBackToDraft) {
      ElMessage.warning(`已保存 v${updated.version}，已发布版本已失效，请重新发布`)
    } else {
      ElMessage.success(`已保存，当前版本 v${updated.version}`)
    }
    return true
  } catch (error) {
    showApiError(error, '保存失败')
    return false
  } finally {
    saving.value = false
  }
}

async function check(): Promise<void> {
  try {
    validation.value = await validateWorkflow(workflowId.value, dag.value)
    if (validation.value.valid) {
      ElMessage.success('DAG 校验通过')
    } else {
      ElMessage.warning(`校验发现 ${validation.value.errors.length} 个问题`)
    }
  } catch (error) {
    showApiError(error, '校验失败')
  }
}

/** 发布：先保存未提交修改，再由后端对已保存 DAG 做一次权威校验 */
async function publish(): Promise<void> {
  if (publishing.value) {
    return
  }
  if (dirty.value && !(await save())) {
    return
  }
  publishing.value = true
  try {
    const updated = await publishWorkflow(workflowId.value)
    publishStatus.value = updated.status
    publishedAt.value = updated.publishedAt ?? null
    version.value = updated.version
    ElMessage.success(`工作流已发布，当前版本 v${updated.version}`)
  } catch (error) {
    showApiError(error, '发布失败')
    void check()
  } finally {
    publishing.value = false
  }
}

async function unpublish(): Promise<void> {
  if (publishing.value) {
    return
  }
  try {
    await ElMessageBox.confirm('确认下线？下线后回归草稿态，版本号与运行记录保留。', '下线工作流', {
      type: 'warning',
      confirmButtonText: '下线',
      cancelButtonText: '取消',
      closeOnClickModal: false,
      closeOnPressEscape: false,
    })
  } catch {
    return
  }
  publishing.value = true
  try {
    const updated = await unpublishWorkflow(workflowId.value)
    publishStatus.value = updated.status
    publishedAt.value = updated.publishedAt ?? null
    ElMessage.success('工作流已下线')
  } catch (error) {
    showApiError(error, '下线失败')
  } finally {
    publishing.value = false
  }
}

async function confirmLeave(): Promise<boolean> {
  if (!dirty.value) {
    return true
  }
  try {
    await ElMessageBox.confirm('当前有未保存修改，确认离开？离开后修改将丢失。', '离开编辑器', {
      type: 'warning',
      confirmButtonText: '离开',
      cancelButtonText: '留下',
      closeOnClickModal: false,
      closeOnPressEscape: false,
    })
    return true
  } catch {
    return false
  }
}

function backToList(): void {
  void router.push('/workflow')
}

onBeforeRouteLeave(async () => confirmLeave())

/* ---------- 节点操作 ---------- */

function defaultConfig(type: WorkflowNodeType): Record<string, unknown> {
  switch (type) {
    case 'llm':
      return { prompt: '' }
    case 'tool':
      return { server: '', tool: '', args: {} }
    case 'retriever':
      return { kbIds: [], query: '', topK: 5 }
    default:
      return { left: '', op: 'eq', right: '' }
  }
}

function addNode(type: WorkflowNodeType): void {
  const index = dag.value.nodes.length
  const wrap = canvasWrapRef.value
  const baseX = wrap ? wrap.scrollLeft / scale.value : 0
  const baseY = wrap ? wrap.scrollTop / scale.value : 0
  createNode(type, {
    x: snap(baseX + 120 + (index % 4) * 40),
    y: snap(baseY + 100 + (index % 4) * 40),
  })
}

function snap(value: number): number {
  return Math.max(0, Math.round(value / GRID) * GRID)
}

function createNode(type: WorkflowNodeType, position: { x: number; y: number }): void {
  const index = dag.value.nodes.length
  const node: DagNode = {
    id: `node${index + 1}_${ulid().slice(-4).toLowerCase()}`,
    type,
    name: `${typeLabels[type]}节点`,
    config: defaultConfig(type),
    position,
  }
  dag.value.nodes.push(node)
  selectedId.value = node.id
  selectedEdgeId.value = ''
  dirty.value = true
}

function isNodeType(value: string): value is WorkflowNodeType {
  return (NODE_TYPES as string[]).includes(value)
}

function startPaletteDrag(event: DragEvent, type: WorkflowNodeType): void {
  if (!event.dataTransfer) {
    return
  }
  event.dataTransfer.setData(PALETTE_MIME, type)
  event.dataTransfer.setData('text/plain', type)
  event.dataTransfer.effectAllowed = 'copy'
}

function onCanvasDragOver(event: DragEvent): void {
  if (event.dataTransfer) {
    event.dataTransfer.dropEffect = 'copy'
  }
  event.preventDefault()
}

function onCanvasDrop(event: DragEvent): void {
  event.preventDefault()
  const raw = event.dataTransfer?.getData(PALETTE_MIME) || event.dataTransfer?.getData('text/plain')
  if (!raw || !isNodeType(raw)) {
    return
  }
  const inner = canvasInnerRef.value
  if (!inner) {
    return
  }
  const rect = inner.getBoundingClientRect()
  createNode(raw, {
    x: snap((event.clientX - rect.left) / scale.value - NODE_W / 2),
    y: snap((event.clientY - rect.top) / scale.value - NODE_H / 2),
  })
}

async function removeNode(node: DagNode): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除节点「${node.name}」？相关连线一并删除。`, '删除节点', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      closeOnClickModal: false,
      closeOnPressEscape: false,
    })
  } catch {
    return
  }
  dag.value.nodes = dag.value.nodes.filter((item) => item.id !== node.id)
  dag.value.edges = dag.value.edges.filter(
    (edge) => edge.source !== node.id && edge.target !== node.id,
  )
  if (selectedId.value === node.id) {
    selectedId.value = ''
  }
  dirty.value = true
}

function startDrag(event: PointerEvent, node: DagNode): void {
  if (linkSource.value) {
    finishLink(node)
    return
  }
  selectedId.value = node.id
  selectedEdgeId.value = ''
  const startX = event.clientX
  const startY = event.clientY
  const originX = node.position.x
  const originY = node.position.y
  let moved = false
  const move = (ev: PointerEvent): void => {
    const dx = (ev.clientX - startX) / scale.value
    const dy = (ev.clientY - startY) / scale.value
    if (!moved && Math.abs(dx) + Math.abs(dy) < 3) {
      return
    }
    moved = true
    node.position.x = snap(originX + dx)
    node.position.y = snap(originY + dy)
    dirty.value = true
  }
  const up = (): void => {
    window.removeEventListener('pointermove', move)
    window.removeEventListener('pointerup', up)
  }
  window.addEventListener('pointermove', move)
  window.addEventListener('pointerup', up)
}

function startLink(node: DagNode): void {
  linkSource.value = node.id
  linkPos.value = { x: node.position.x + NODE_W + 60, y: node.position.y + NODE_H / 2 }
  selectedId.value = node.id
  selectedEdgeId.value = ''
}

function cancelLink(): void {
  linkSource.value = ''
  linkPos.value = null
}

function onCanvasMove(event: MouseEvent): void {
  if (!linkSource.value) {
    return
  }
  const inner = canvasInnerRef.value
  if (!inner) {
    return
  }
  const rect = inner.getBoundingClientRect()
  linkPos.value = {
    x: (event.clientX - rect.left) / scale.value,
    y: (event.clientY - rect.top) / scale.value,
  }
}

/** 目标节点能否沿现有连线到达起点，用于拖拽时即时阻止成环 */
function canReach(from: string, to: string): boolean {
  const visited = new Set<string>()
  const stack = [from]
  while (stack.length) {
    const current = stack.pop() as string
    if (current === to) {
      return true
    }
    if (visited.has(current)) {
      continue
    }
    visited.add(current)
    for (const edge of dag.value.edges) {
      if (edge.source === current) {
        stack.push(edge.target)
      }
    }
  }
  return false
}

function finishLink(node: DagNode): void {
  const source = linkSource.value
  if (!source) {
    selectedId.value = node.id
    return
  }
  linkSource.value = ''
  linkPos.value = null
  if (source === node.id) {
    ElMessage.warning('不能连接节点自身')
    return
  }
  if (canReach(node.id, source)) {
    ElMessage.warning('该连线会形成环，已阻止')
    return
  }
  const exists = dag.value.edges.some((edge) => edge.source === source && edge.target === node.id)
  if (exists) {
    ElMessage.warning('这两个节点已存在连线')
    return
  }
  let when: string | null = null
  if (nodeMap.value[source]?.type === 'condition') {
    const used = new Set(
      dag.value.edges.filter((edge) => edge.source === source).map((edge) => edge.when),
    )
    if (used.has('true') && used.has('false')) {
      ElMessage.warning('条件节点仅允许 true / false 两条出边，请先删除已有分支')
      return
    }
    when = used.has('true') ? 'false' : 'true'
  }
  const edge: DagEdge = { id: `edge_${ulid().slice(-6).toLowerCase()}`, source, target: node.id, when }
  dag.value.edges.push(edge)
  dirty.value = true
}

function selectEdge(edgeId: string): void {
  selectedEdgeId.value = selectedEdgeId.value === edgeId ? '' : edgeId
  selectedId.value = ''
}

function removeEdge(edge: DagEdge): void {
  dag.value.edges = dag.value.edges.filter((item) => item.id !== edge.id)
  if (selectedEdgeId.value === edge.id) {
    selectedEdgeId.value = ''
  }
  dirty.value = true
}

function updateEdgeWhen(edge: DagEdge, value: string): void {
  if (nodeMap.value[edge.source]?.type !== 'condition') {
    if (value) {
      ElMessage.warning('仅条件节点的出边可设置 when 分支')
    }
    return
  }
  if (value) {
    const duplicate = dag.value.edges.some(
      (item) => item.id !== edge.id && item.source === edge.source && item.when === value,
    )
    if (duplicate) {
      ElMessage.warning(`分支 when=${value} 已被另一条出边占用`)
      return
    }
  }
  edge.when = value ? value : null
  dirty.value = true
}

/* ---------- 画布缩放与布局 ---------- */

function clampScale(value: number): number {
  return Math.min(SCALE_MAX, Math.max(SCALE_MIN, Math.round(value * 100) / 100))
}

function zoomBy(delta: number): void {
  scale.value = clampScale(scale.value + delta)
}

function resetZoom(): void {
  scale.value = 1
  const wrap = canvasWrapRef.value
  if (wrap) {
    wrap.scrollTo({ top: 0, left: 0, behavior: 'smooth' })
  }
}

function fitView(): void {
  const wrap = canvasWrapRef.value
  if (!wrap) {
    return
  }
  if (!dag.value.nodes.length) {
    resetZoom()
    return
  }
  const minX = Math.min(...dag.value.nodes.map((node) => node.position.x))
  const minY = Math.min(...dag.value.nodes.map((node) => node.position.y))
  const maxX = Math.max(...dag.value.nodes.map((node) => node.position.x + NODE_W))
  const maxY = Math.max(...dag.value.nodes.map((node) => node.position.y + NODE_H))
  const width = maxX - minX + 160
  const height = maxY - minY + 160
  const next = clampScale(
    Math.min((wrap.clientWidth - 48) / width, (wrap.clientHeight - 48) / height),
  )
  scale.value = Math.max(SCALE_MIN, next)
  void nextTick(() => {
    const targetX = (minX - 80) * scale.value
    const targetY = (minY - 80) * scale.value
    const spareX = wrap.clientWidth - width * scale.value
    const spareY = wrap.clientHeight - height * scale.value
    wrap.scrollLeft = Math.max(0, targetX - Math.max(0, spareX / 2))
    wrap.scrollTop = Math.max(0, targetY - Math.max(0, spareY / 2))
  })
}

function onWheel(event: WheelEvent): void {
  if (!event.ctrlKey && !event.metaKey) {
    return
  }
  event.preventDefault()
  const wrap = canvasWrapRef.value
  if (!wrap) {
    return
  }
  const before = scale.value
  const next = clampScale(before + (event.deltaY < 0 ? SCALE_STEP : -SCALE_STEP))
  if (next === before) {
    return
  }
  const wrapRect = wrap.getBoundingClientRect()
  const offsetX = event.clientX - wrapRect.left
  const offsetY = event.clientY - wrapRect.top
  const ratio = next / before
  scale.value = next
  void nextTick(() => {
    wrap.scrollLeft = wrap.scrollLeft * ratio + offsetX * (ratio - 1)
    wrap.scrollTop = wrap.scrollTop * ratio + offsetY * (ratio - 1)
  })
}

function autoLayout(): void {
  const nodes = dag.value.nodes
  if (!nodes.length) {
    return
  }
  const inCount: Record<string, number> = {}
  const layer: Record<string, number> = {}
  nodes.forEach((node) => {
    inCount[node.id] = 0
  })
  dag.value.edges.forEach((edge) => {
    if (edge.target in inCount) {
      inCount[edge.target] += 1
    }
  })
  const queue = nodes.filter((node) => inCount[node.id] === 0).map((node) => node.id)
  queue.forEach((id) => {
    layer[id] = 0
  })
  while (queue.length) {
    const current = queue.shift() as string
    const currentLayer = layer[current] ?? 0
    for (const edge of dag.value.edges) {
      if (edge.source !== current || !(edge.target in inCount)) {
        continue
      }
      inCount[edge.target] -= 1
      if (inCount[edge.target] === 0) {
        layer[edge.target] = currentLayer + 1
        queue.push(edge.target)
      }
    }
  }
  const perLayer: Record<number, number> = {}
  nodes.forEach((node) => {
    const nodeLayer = layer[node.id] ?? 0
    const index = perLayer[nodeLayer] ?? 0
    perLayer[nodeLayer] = index + 1
    node.position.x = 80 + nodeLayer * (NODE_W + 140)
    node.position.y = 80 + index * (NODE_H + 100)
  })
  dirty.value = true
  fitView()
}

function ensureNodeVisible(nodeId: string): void {
  const node = nodeMap.value[nodeId]
  const wrap = canvasWrapRef.value
  if (!node || !wrap) {
    return
  }
  void nextTick(() => {
    const left = node.position.x * scale.value
    const top = node.position.y * scale.value
    const margin = 80
    if (left < wrap.scrollLeft + margin || left > wrap.scrollLeft + wrap.clientWidth - NODE_W * scale.value - margin) {
      wrap.scrollTo({ left: Math.max(0, left - margin), behavior: 'smooth' })
    }
    if (top < wrap.scrollTop + margin || top > wrap.scrollTop + wrap.clientHeight - NODE_H * scale.value - margin) {
      wrap.scrollTo({ top: Math.max(0, top - margin), behavior: 'smooth' })
    }
  })
}

function locateIssue(issue: ValidationIssue): void {
  if (!issue.nodeId) {
    return
  }
  selectedId.value = issue.nodeId
  selectedEdgeId.value = ''
  ensureNodeVisible(issue.nodeId)
}

/* ---------- 键盘快捷键 ---------- */

function onKeydown(event: KeyboardEvent): void {
  const target = event.target as HTMLElement | null
  const typing =
    !!target &&
    (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.isContentEditable)
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
    event.preventDefault()
    void save()
    return
  }
  if (typing || showRunForm.value) {
    return
  }
  if (event.key === 'Escape') {
    if (linkSource.value) {
      cancelLink()
    } else if (selectedEdgeId.value) {
      selectedEdgeId.value = ''
    } else {
      selectedId.value = ''
    }
    return
  }
  if (event.key === 'Delete' || event.key === 'Backspace') {
    if (selectedEdgeId.value) {
      const edge = dag.value.edges.find((item) => item.id === selectedEdgeId.value)
      if (edge) {
        removeEdge(edge)
      }
      return
    }
    const node = selectedId.value ? nodeMap.value[selectedId.value] : null
    if (node) {
      event.preventDefault()
      void removeNode(node)
    }
  }
}

/* ---------- 模板与知识库选项 ---------- */

const promptOptions = ref<PromptOption[]>([])
const kbOptions = ref<KnowledgeBase[]>([])
const optionsLoading = ref(false)
const optionsError = ref('')

async function loadReferenceOptions(): Promise<void> {
  optionsLoading.value = true
  optionsError.value = ''
  try {
    const [prompts, kbs] = await Promise.all([
      listAvailablePrompts(),
      listKnowledgeBases({ page: 1, size: 100 }),
    ])
    promptOptions.value = prompts.items
    kbOptions.value = kbs.items
  } catch (error) {
    optionsError.value = apiErrorMessage(error, '模板与知识库列表加载失败，可手动填写 ID')
  } finally {
    optionsLoading.value = false
  }
}

function promptOptionLabel(option: PromptOption): string {
  return `${option.name}（v${option.activeVersion}）`
}

function promptOptionHint(option: PromptOption): string {
  return option.description ? `${option.key} · ${option.description}` : option.key
}

/** 已选知识库中可能包含已删除或不可见的库，补充占位选项保证名称可读 */
const kbSelectOptions = computed<Array<{ id: string; name: string }>>(() => {
  const known = new Map(kbOptions.value.map((kb) => [kb.id, kb.name]))
  const extra: Array<{ id: string; name: string }> = []
  for (const node of dag.value.nodes) {
    const ids = node.type === 'retriever' ? selectedKbIds(node) : []
    for (const id of ids) {
      if (!known.has(id)) {
        known.set(id, `已失效知识库 ${id}`)
        extra.push({ id, name: `已失效知识库 ${id}` })
      }
    }
  }
  return [...kbOptions.value.map((kb) => ({ id: kb.id, name: kb.name })), ...extra]
})

function selectedKbIds(node: DagNode): string[] {
  const value = node.config.kbIds
  return Array.isArray(value) ? value.map((item) => String(item)) : []
}

function onKbIdsChange(node: DagNode, value: unknown): void {
  const ids = Array.isArray(value) ? value.map((item) => String(item)) : []
  setCfg(node, 'kbIds', ids)
}

/* ---------- 配置编辑 ---------- */

function cfgText(node: DagNode, key: string): string {
  const value = node.config[key]
  return value === undefined || value === null ? '' : String(value)
}

function setCfg(node: DagNode, key: string, value: unknown): void {
  node.config[key] = value
  dirty.value = true
}

function textSetter(node: DagNode, key: string) {
  return (value: string): void => {
    setCfg(node, key, value)
  }
}

function onSelect(node: DagNode, key: string, value: string): void {
  setCfg(node, key, value)
}

function onTopKInput(node: DagNode, value: number | null | undefined): void {
  setCfg(node, 'topK', value ?? 5)
}

const argsDrafts = reactive<Record<string, string>>({})

function argsDraft(node: DagNode): string {
  if (!(node.id in argsDrafts)) {
    argsDrafts[node.id] = JSON.stringify(node.config.args ?? {}, null, 0)
  }
  return argsDrafts[node.id]
}

function onArgsInput(node: DagNode, value: string): void {
  argsDrafts[node.id] = value
  try {
    const parsed: unknown = JSON.parse(value || '{}')
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      node.config.args = parsed
      dirty.value = true
    }
  } catch {
    // 输入中间态允许不是合法 JSON，保存前以最后一次合法值生效
  }
}

function setNodeName(node: DagNode, value: string): void {
  node.name = value
  dirty.value = true
}

function saveVariables(): void {
  try {
    const parsed: unknown = JSON.parse(variablesText.value || '{}')
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      variablesError.value = '流程变量必须是 JSON 对象'
      return
    }
    dag.value.variables = parsed as Record<string, unknown>
    variablesError.value = ''
    dirty.value = true
  } catch {
    variablesError.value = 'JSON 格式不正确'
  }
}

/* ---------- 变量引用辅助 ---------- */

const upstreamNodes = computed<DagNode[]>(() => {
  const target = selected.value
  if (!target) {
    return []
  }
  const reversed: Record<string, string[]> = {}
  dag.value.edges.forEach((edge) => {
    ;(reversed[edge.target] ??= []).push(edge.source)
  })
  const visited = new Set<string>()
  const stack = [...(reversed[target.id] ?? [])]
  const result: DagNode[] = []
  while (stack.length) {
    const current = stack.pop() as string
    if (visited.has(current)) {
      continue
    }
    visited.add(current)
    const node = nodeMap.value[current]
    if (node) {
      result.push(node)
    ;(reversed[current] ?? []).forEach((parent) => stack.push(parent))
    }
  }
  return result
})

const variableChips = computed<Array<{ label: string; expr: string }>>(() => {
  const chips: Array<{ label: string; expr: string }> = [
    { label: '运行输入', expr: '{{inputs.参数名}}' },
    { label: '上游全量上下文', expr: '{{context}}' },
    { label: '流程输入 input', expr: '{{input}}' },
  ]
  Object.keys(dag.value.variables ?? {}).forEach((key) => {
    chips.push({ label: `变量 ${key}`, expr: `{{vars.${key}}}` })
  })
  upstreamNodes.value.forEach((node) => {
    const suffix = node.type === 'llm' ? '.text' : node.type === 'condition' ? '.output' : ''
    chips.push({ label: `节点 ${node.name}`, expr: `{{${node.id}${suffix}}}` })
  })
  return chips
})

async function copyExpr(expr: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(expr)
    ElMessage.success(`已复制 ${expr}`)
  } catch {
    ElMessage.warning('复制失败，请手动输入变量表达式')
  }
}

/* ---------- 运行 ---------- */

type RunState = 'idle' | 'running' | 'success' | 'failed'

interface NodeState {
  name: string
  status: string
  durationMs: number
}

const showRunForm = ref(false)
const runInputsText = ref('{}')
const runOpen = ref(false)
const runState = ref<RunState>('idle')
const runError = ref('')
const streamText = ref('')
const currentRunId = ref('')
const runDurationMs = ref(0)
const usage = ref<{ inputTokens: number; outputTokens: number } | null>(null)
const nodeStates = reactive<Record<string, NodeState>>({})
const nodeOrder = ref<string[]>([])
const runDetailNodeId = ref('')
const runDetailLoading = ref(false)
const runDetailRecords = ref<WorkflowNodeRun[]>([])
let abortController: AbortController | null = null

function openRunForm(): void {
  runInputsText.value = '{}'
  showRunForm.value = true
}

function resetRun(): void {
  runState.value = 'running'
  runError.value = ''
  streamText.value = ''
  usage.value = null
  runDurationMs.value = 0
  nodeOrder.value = []
  runDetailNodeId.value = ''
  runDetailRecords.value = []
  Object.keys(nodeStates).forEach((key) => delete nodeStates[key])
}

async function startRun(): Promise<void> {
  let inputs: Record<string, unknown> = {}
  try {
    const parsed: unknown = JSON.parse(runInputsText.value || '{}')
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      ElMessage.warning('输入参数必须是 JSON 对象')
      return
    }
    inputs = parsed as Record<string, unknown>
  } catch {
    ElMessage.warning('输入参数 JSON 格式不正确')
    return
  }
  if (variablesError.value) {
    ElMessage.warning('流程变量 JSON 未通过校验，请先修正')
    return
  }
  if (dirty.value && !(await save())) {
    return
  }
  showRunForm.value = false
  runOpen.value = true
  resetRun()
  abortController = new AbortController()
  const controller = abortController
  try {
    await runWorkflowStream(
      workflowId.value,
      { inputs, version: version.value },
      handleEvent,
      controller.signal,
    )
    if (runState.value === 'running') {
      runState.value = 'success'
    }
  } catch (error) {
    if (controller.signal.aborted) {
      runState.value = 'idle'
      return
    }
    runState.value = 'failed'
    runError.value = apiErrorMessage(error, '运行失败')
  } finally {
    if (abortController === controller) {
      abortController = null
    }
  }
}

function handleEvent(message: { event: string; data: string }): void {
  if (message.event === 'start') {
    const payload = JSON.parse(message.data) as { runId?: string | null }
    currentRunId.value = payload.runId ?? ''
    return
  }
  if (message.event === 'workflow_node') {
    const payload = JSON.parse(message.data) as {
      nodeId: string
      name: string
      status: string
      durationMs: number
    }
    if (!nodeOrder.value.includes(payload.nodeId)) {
      nodeOrder.value.push(payload.nodeId)
    }
    nodeStates[payload.nodeId] = {
      name: payload.name,
      status: payload.status,
      durationMs: payload.durationMs,
    }
    if (runDetailNodeId.value === payload.nodeId) {
      void openRunDetail(payload.nodeId)
    }
    return
  }
  if (message.event === 'token') {
    const payload = JSON.parse(message.data) as { delta?: string }
    streamText.value += payload.delta ?? ''
    return
  }
  if (message.event === 'usage') {
    const payload = JSON.parse(message.data) as { inputTokens: number; outputTokens: number }
    usage.value = { inputTokens: payload.inputTokens, outputTokens: payload.outputTokens }
    return
  }
  if (message.event === 'error') {
    const payload = JSON.parse(message.data) as { message?: string }
    runState.value = 'failed'
    runError.value = payload.message ?? '运行失败'
    return
  }
  if (message.event === 'done') {
    const payload = JSON.parse(message.data) as {
      finishReason?: string
      durationMs?: number
      inputTokens?: number
      outputTokens?: number
    }
    runDurationMs.value = payload.durationMs ?? runDurationMs.value
    if (!usage.value && (payload.inputTokens || payload.outputTokens)) {
      usage.value = {
        inputTokens: payload.inputTokens ?? 0,
        outputTokens: payload.outputTokens ?? 0,
      }
    }
    if (runState.value !== 'failed') {
      runState.value = payload.finishReason === 'error' ? 'failed' : 'success'
    }
    if (runState.value === 'failed' && !runError.value) {
      runError.value = '存在失败节点，请在节点列表查看错误详情'
    }
  }
}

function stopRun(): void {
  abortController?.abort()
  abortController = null
  runState.value = 'idle'
}

async function openRunDetail(nodeId: string): Promise<void> {
  const runId = currentRunId.value
  if (!runId) {
    return
  }
  if (runDetailNodeId.value === nodeId && runDetailRecords.value.length) {
    runDetailNodeId.value = ''
    runDetailRecords.value = []
    return
  }
  runDetailNodeId.value = nodeId
  runDetailLoading.value = true
  runDetailRecords.value = []
  try {
    const records = await listNodeRuns(runId)
    runDetailRecords.value = records
  } catch (error) {
    showApiError(error, '节点记录加载失败')
  } finally {
    runDetailLoading.value = false
  }
}

function runDetailFor(nodeId: string): WorkflowNodeRun | null {
  const records = runDetailRecords.value.filter((record) => record.nodeKey === nodeId)
  if (!records.length) {
    return null
  }
  const maxAttempt = records.reduce((max, record) => Math.max(max, record.attempt), 0)
  return records.find((record) => record.attempt === maxAttempt) ?? null
}

function prettyRunJson(value: unknown): string {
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

function failedRerunTarget(): string {
  if (runState.value !== 'failed' || !currentRunId.value || abortController) {
    return ''
  }
  const failedNode = nodeOrder.value.find((id) => nodeStates[id]?.status === 'failed')
  if (!failedNode) {
    ElMessage.warning('没有可定位的失败节点')
    return ''
  }
  return failedNode
}

async function rerunFailedNode(): Promise<void> {
  const failedNode = failedRerunTarget()
  const runId = currentRunId.value
  if (!failedNode || !runId) {
    return
  }
  const keepText = streamText.value
  resetRun()
  streamText.value = keepText
  abortController = new AbortController()
  const controller = abortController
  try {
    await rerunWorkflowStream(runId, failedNode, handleEvent, controller.signal)
    if (runState.value === 'running') {
      runState.value = 'success'
    }
    ElMessage.success('重跑已结束')
  } catch (error) {
    if (controller.signal.aborted) {
      runState.value = 'idle'
      return
    }
    runState.value = 'failed'
    runError.value = apiErrorMessage(error, '重跑失败')
  } finally {
    if (abortController === controller) {
      abortController = null
    }
  }
}

function gotoRuns(): void {
  void router.push({
    path: '/workflow',
    query: { wf: workflowId.value, name: workflowName.value },
  })
}

function nodeStatusText(status: string): string {
  const labels: Record<string, string> = {
    running: '运行中',
    success: '成功',
    failed: '失败',
    skipped: '跳过',
    cancelled: '已取消',
  }
  return labels[status] ?? status
}

function nodeRunClass(nodeId: string): string {
  const status = nodeStates[nodeId]?.status
  return status ? `node--run-${status}` : ''
}

const stateLabels: Record<RunState, string> = {
  idle: '已停止',
  running: '运行中',
  success: '成功',
  failed: '失败',
}

watch(streamText, () => {
  void nextTick(() => {
    const el = runStreamRef.value
    if (el) {
      el.scrollTop = el.scrollHeight
    }
  })
})

onMounted(() => {
  void load()
  void loadReferenceOptions()
  window.addEventListener('keydown', onKeydown)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  abortController?.abort()
})
</script>

<template>
  <div class="editor">
    <header class="editor__bar">
      <div class="editor__left">
        <el-button size="small" :icon="ArrowLeft" @click="backToList">返回</el-button>
        <span class="editor__name" :title="workflowName">{{ workflowName || '工作流' }}</span>
        <el-tag size="small" type="info">v{{ version }}</el-tag>
        <el-tag
          size="small"
          :type="publishStatus === 'published' ? 'success' : 'info'"
          effect="light"
          :title="publishHint"
        >
          {{ publishStatus === 'published' ? '已发布' : '草稿' }}
        </el-tag>
        <el-tag v-if="dirty" size="small" type="warning">未保存</el-tag>
      </div>
      <div class="editor__right">
        <el-popover placement="bottom-end" width="380" trigger="click">
          <template #reference>
            <el-button size="small" text :icon="QuestionFilled">语法</el-button>
          </template>
          <div class="editor__help">
            <h4>节点连线</h4>
            <p>点击节点右侧圆点开始连线，再点击目标节点完成；拖拽节点移动位置，点击连线路径可选中后删除。</p>
            <h4>变量引用</h4>
            <ul>
              <li><code v-pre>{{inputs.x}}</code> — 运行时输入参数</li>
              <li><code v-pre>{{vars.x}}</code> — 流程变量默认值</li>
              <li><code v-pre>{{nodeId.text}}</code> — 上游 LLM 节点输出</li>
              <li><code v-pre>{{nodeId.output}}</code> — 上游条件节点结果</li>
              <li><code v-pre>{{context}}</code> — 全部上游输出 JSON</li>
              <li><code v-pre>{{input}}</code> — 流程输入（检索节点默认取值）</li>
            </ul>
            <h4>快捷键</h4>
            <p>Ctrl + S 保存 · Delete 删除选中节点 / 连线 · ESC 取消连线或选中</p>
          </div>
        </el-popover>
        <el-button size="small" @click="gotoRuns">运行记录</el-button>
        <el-button
          size="small"
          :loading="isLoading('check')"
          :disabled="isLoading('check')"
          @click="run('check', check)"
        >
          校验
        </el-button>
        <el-button size="small" :loading="saving" @click="save()">保存</el-button>
        <el-button
          v-if="publishStatus === 'draft'"
          size="small"
          type="primary"
          plain
          :loading="publishing"
          @click="publish"
        >
          发布
        </el-button>
        <el-button v-else size="small" plain :loading="publishing" @click="unpublish">
          下线
        </el-button>
        <el-button size="small" type="primary" :icon="VideoPlay" @click="openRunForm">
          运行
        </el-button>
      </div>
    </header>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <div v-if="validation" class="editor__validation">
      <div class="editor__validation-head">
        <span :class="validation.valid ? 'editor__ok' : 'editor__invalid'">
          {{ validation.valid ? '校验通过' : `校验失败（${validation.errors.length} 项）` }}
        </span>
        <el-button size="small" text @click="validation = null">关闭</el-button>
      </div>
      <ul v-if="!validation.valid" class="editor__issues">
        <li
          v-for="(issue, index) in validation.errors"
          :key="index"
          :class="{ 'editor__issue--click': !!issue.nodeId }"
          @click="locateIssue(issue)"
        >
          <span class="editor__rule">{{ issue.rule }}</span>
          <span v-if="issue.nodeId" class="editor__issue-node">{{ issue.nodeId }}</span>
          <span>{{ issue.message }}</span>
          <span v-if="issue.nodeId" class="editor__issue-locate">点击定位</span>
        </li>
      </ul>
    </div>

    <div v-if="loading" class="editor__hint">加载中…</div>

    <div v-else class="editor__body">
      <aside class="palette">
        <span class="palette__title">节点面板</span>
        <button
          v-for="type in NODE_TYPES"
          :key="type"
          class="palette__item"
          type="button"
          draggable="true"
          @dragstart="startPaletteDrag($event, type)"
          @click="addNode(type)"
        >
          <span class="palette__icon" :class="`palette__icon--${type}`">
            <el-icon><component :is="typeIcons[type]" /></el-icon>
          </span>
          <span class="palette__text">
            <strong>{{ typeLabels[type] }}</strong>
            <span>{{ typeHints[type] }}</span>
          </span>
        </button>
        <p class="palette__tip">
          拖拽或点击添加节点；点击节点右侧圆点、再点击目标节点连线；连线可点击选中后删除。
        </p>
      </aside>

      <section
        ref="canvasWrapRef"
        class="canvas"
        :class="{ 'canvas--linking': !!linkSource }"
        @click.self="cancelLink(); selectedId = ''; selectedEdgeId = ''"
        @mousemove="onCanvasMove"
        @dragover="onCanvasDragOver"
        @drop="onCanvasDrop"
        @wheel="onWheel"
      >
        <div
          class="canvas__viewport"
          :style="{ width: `${canvasWidth * scale}px`, height: `${canvasHeight * scale}px` }"
        >
          <div
            ref="canvasInnerRef"
            class="canvas__inner"
            :style="{
              width: `${canvasWidth}px`,
              height: `${canvasHeight}px`,
              transform: `scale(${scale})`,
            }"
          >
            <svg class="canvas__edges" :width="canvasWidth" :height="canvasHeight">
              <g
                v-for="path in edgePaths"
                :key="path.id"
                :class="{ 'canvas__edge-group--selected': selectedEdgeId === path.id }"
                @click.stop="selectEdge(path.id)"
              >
                <path :d="path.d" class="canvas__edge-hit" />
                <path :d="path.d" class="canvas__edge" :class="`canvas__edge--${path.whenClass}`" />
                <text
                  v-if="path.label"
                  :x="path.x"
                  :y="path.y"
                  class="canvas__edge-label"
                  :class="`canvas__edge-label--${path.whenClass}`"
                >
                  {{ path.label }}
                </text>
              </g>
              <path v-if="linkPreview" :d="linkPreview" class="canvas__link-preview" />
            </svg>
            <div
              v-for="node in dag.nodes"
              :key="node.id"
              class="node"
              :class="[
                {
                  'node--active': selectedId === node.id,
                  'node--link': linkSource === node.id,
                  'node--linkable': isLinkableTarget(node),
                },
                nodeRunClass(node.id),
              ]"
              :style="{ left: `${node.position.x}px`, top: `${node.position.y}px` }"
              @pointerdown="startDrag($event, node)"
            >
              <div class="node__head">
                <span class="node__type" :class="`node__type--${node.type}`">
                  <el-icon><component :is="typeIcons[node.type]" /></el-icon>
                </span>
                <span class="node__name" :title="node.name">{{ node.name }}</span>
              </div>
              <div class="node__id">{{ node.id }}</div>
              <button
                class="node__del"
                type="button"
                title="删除节点"
                @pointerdown.stop
                @click.stop="removeNode(node)"
              >
                ×
              </button>
              <button
                class="node__port node__port--in"
                type="button"
                title="输入"
                @pointerdown.stop
                @click.stop="finishLink(node)"
              ></button>
              <button
                class="node__port node__port--out"
                type="button"
                title="从此连线"
                @pointerdown.stop
                @click.stop="startLink(node)"
              ></button>
            </div>
            <div v-if="!dag.nodes.length" class="canvas__empty">
              <div class="canvas__empty-inner">
                <p class="canvas__empty-title">从空白画布开始</p>
                <p class="canvas__empty-desc">
                  从左侧拖入节点，或点击节点类型快速添加；20 个节点内自由编排
                </p>
                <div class="canvas__empty-steps">
                  <span>1. 添加节点</span>
                  <span>2. 连线成图</span>
                  <span>3. 点击运行试跑</span>
                </div>
              </div>
            </div>
          </div>
        </div>

        <div v-if="linkSource" class="canvas__link-tip">
          连线中：点击目标节点完成，点击空白处或按 ESC 取消
        </div>

        <div class="canvas__tools">
          <el-button
            size="small"
            text
            :icon="ZoomOut"
            :disabled="scale <= SCALE_MIN"
            @click="zoomBy(-SCALE_STEP)"
          />
          <span class="canvas__scale">{{ Math.round(scale * 100) }}%</span>
          <el-button
            size="small"
            text
            :icon="ZoomIn"
            :disabled="scale >= SCALE_MAX"
            @click="zoomBy(SCALE_STEP)"
          />
          <span class="canvas__tools-sep" />
          <el-button size="small" text :icon="FullScreen" title="适应画布" @click="fitView" />
          <el-button size="small" text :icon="MagicStick" title="自动布局" @click="autoLayout" />
        </div>
      </section>

      <aside class="inspector">
        <template v-if="selected">
          <div class="inspector__head">
            <span class="inspector__title">节点配置</span>
            <span class="inspector__type" :class="`inspector__type--${selected.type}`">
              {{ typeLabels[selected.type] }}
            </span>
          </div>
          <label class="field">
            <span class="field__label">名称</span>
            <el-input
              :model-value="selected.name"
              maxlength="64"
              @update:model-value="setNodeName(selected, $event)"
            />
          </label>
          <label class="field">
            <span class="field__label">节点 ID</span>
            <span class="inspector__mono">{{ selected.id }}</span>
          </label>

          <template v-if="selected.type === 'llm'">
            <label class="field">
              <span class="field__label">Prompt 内容</span>
              <el-input
                :model-value="cfgText(selected, 'prompt')"
                type="textarea"
                :rows="5"
                placeholder="直接输入提示词；留空时使用下方选择的模板或系统内置模板"
                @update:model-value="textSetter(selected, 'prompt')($event)"
              />
            </label>
            <label class="field">
              <span class="field__label">引用模板中心（可选）</span>
              <el-select
                class="editor-select"
                filterable
                clearable
                :loading="optionsLoading"
                :model-value="cfgText(selected, 'promptId')"
                placeholder="留空则使用系统内置模板"
                @update:model-value="setCfg(selected, 'promptId', $event ?? '')"
              >
                <el-option
                  v-for="option in promptOptions"
                  :key="option.key"
                  :label="promptOptionLabel(option)"
                  :value="option.key"
                >
                  <span class="option-main">{{ promptOptionLabel(option) }}</span>
                  <span class="option-sub">{{ promptOptionHint(option) }}</span>
                </el-option>
              </el-select>
              <span class="field__hint">
                仅在「Prompt 内容」为空时生效，模板改动由 Prompt 中心统一管理版本
              </span>
            </label>
            <span v-if="optionsError" class="inspector__error">{{ optionsError }}</span>
          </template>

          <template v-else-if="selected.type === 'tool'">
            <label class="field">
              <span class="field__label">服务标识</span>
              <el-input
                :model-value="cfgText(selected, 'server')"
                placeholder="例如 filesystem"
                @update:model-value="textSetter(selected, 'server')($event)"
              />
            </label>
            <label class="field">
              <span class="field__label">工具名</span>
              <el-input
                :model-value="cfgText(selected, 'tool')"
                placeholder="例如 read_file"
                @update:model-value="textSetter(selected, 'tool')($event)"
              />
            </label>
            <label class="field">
              <span class="field__label">参数 JSON（值可用变量占位）</span>
              <el-input
                :model-value="argsDraft(selected)"
                type="textarea"
                :rows="4"
                @update:model-value="onArgsInput(selected, $event)"
              />
            </label>
          </template>

          <template v-else-if="selected.type === 'retriever'">
            <label class="field">
              <span class="field__label">检索知识库</span>
              <el-select
                class="editor-select"
                multiple
                filterable
                collapse-tags
                collapse-tags-tooltip
                :loading="optionsLoading"
                :model-value="selectedKbIds(selected)"
                placeholder="选择一个或多个知识库"
                @update:model-value="onKbIdsChange(selected, $event)"
              >
                <el-option
                  v-for="kb in kbSelectOptions"
                  :key="kb.id"
                  :label="kb.name"
                  :value="kb.id"
                >
                  <span class="option-main">{{ kb.name }}</span>
                  <span class="option-sub">{{ kb.id }}</span>
                </el-option>
              </el-select>
              <span class="field__hint">未选择时该节点返回空结果，不阻断后续节点</span>
            </label>
            <label class="field">
              <span class="field__label">检索问题</span>
              <el-input
                :model-value="cfgText(selected, 'query')"
                placeholder="留空时取流程输入 input"
                @update:model-value="textSetter(selected, 'query')($event)"
              />
            </label>
            <label class="field">
              <span class="field__label">TopK（1-20）</span>
              <el-input-number
                class="editor-input"
                :model-value="Number(cfgText(selected, 'topK') || 5)"
                :min="1"
                :max="20"
                controls-position="right"
                @update:model-value="onTopKInput(selected, $event)"
              />
            </label>
          </template>

          <template v-else>
            <label class="field">
              <span class="field__label">左值</span>
              <el-input
                :model-value="cfgText(selected, 'left')"
                placeholder="例如 {{vars.score}}"
                @update:model-value="textSetter(selected, 'left')($event)"
              />
            </label>
            <label class="field">
              <span class="field__label">比较符</span>
              <el-select
                class="editor-select"
                :model-value="cfgText(selected, 'op')"
                @change="onSelect(selected, 'op', $event)"
              >
                <el-option label="等于 eq" value="eq" />
                <el-option label="不等于 ne" value="ne" />
                <el-option label="大于 gt" value="gt" />
                <el-option label="大于等于 gte" value="gte" />
                <el-option label="小于 lt" value="lt" />
                <el-option label="小于等于 lte" value="lte" />
                <el-option label="包含 contains" value="contains" />
                <el-option label="正则 regex" value="regex" />
                <el-option label="为空 empty" value="empty" />
              </el-select>
            </label>
            <label class="field">
              <span class="field__label">右值</span>
              <el-input
                :model-value="cfgText(selected, 'right')"
                @update:model-value="textSetter(selected, 'right')($event)"
              />
            </label>
            <p class="inspector__tip">出边可设置 when=true / false 指定分支走向</p>
          </template>

          <div v-if="variableChips.length" class="inspector__vars">
            <span class="field__label">变量引用（点击复制）</span>
            <div class="inspector__chips">
              <button
                v-for="(chip, index) in variableChips"
                :key="index"
                type="button"
                class="inspector__chip"
                :title="chip.expr"
                @click="copyExpr(chip.expr)"
              >
                {{ chip.label }}
              </button>
            </div>
          </div>

          <el-button type="danger" plain size="small" @click="removeNode(selected)">
            删除节点
          </el-button>
        </template>
        <div v-else class="inspector__empty">
          {{ selectedEdgeId ? '已选中连线，按 Delete 删除或在下方连线列表操作' : '选择画布中的节点查看配置' }}
        </div>

        <section class="inspector__section">
          <span class="inspector__title">连线（{{ dag.edges.length }}）</span>
          <div v-if="!dag.edges.length" class="inspector__empty">暂无连线</div>
          <div
            v-for="edge in dag.edges"
            :key="edge.id"
            class="edge-row"
            :class="{ 'edge-row--selected': selectedEdgeId === edge.id }"
            @click="selectEdge(edge.id)"
          >
            <span class="edge-row__text" :title="`${edge.source} → ${edge.target}`">
              {{ nodeMap[edge.source]?.name ?? edge.source }} →
              {{ nodeMap[edge.target]?.name ?? edge.target }}
            </span>
            <span
              v-if="edge.when"
              class="edge-row__when"
              :class="`edge-row__when--${edge.when}`"
            >
              {{ edge.when }}
            </span>
            <el-select
              class="editor-select--mini"
              :model-value="edge.when ?? ''"
              :disabled="nodeMap[edge.source]?.type !== 'condition'"
              :title="nodeMap[edge.source]?.type !== 'condition' ? '仅条件节点的出边支持分支' : ''"
              @change="updateEdgeWhen(edge, $event)"
              @click.stop
            >
              <el-option label="总是" value="" />
              <el-option label="true" value="true" />
              <el-option label="false" value="false" />
            </el-select>
            <button class="edge-row__remove" type="button" @click.stop="removeEdge(edge)">
              删除
            </button>
          </div>
        </section>

        <section class="inspector__section">
          <div class="inspector__section-head">
            <span class="inspector__title">流程变量</span>
            <span class="inspector__section-hint">运行时可被 inputs 覆盖</span>
          </div>
          <el-input v-model="variablesText" type="textarea" :rows="4" @blur="saveVariables" />
          <span v-if="variablesError" class="inspector__error">{{ variablesError }}</span>
        </section>
      </aside>
    </div>

    <!-- 运行输入弹窗 -->
    <el-dialog
      v-model="showRunForm"
      title="运行工作流"
      width="560px"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
    >
      <div class="run-form">
        <p class="run-form__tip">
          输入参数将以 <code v-pre>{{inputs.x}}</code> 形式在节点中引用；流程变量默认值：
          <code>{{ variablesText || '{}' }}</code>
        </p>
        <label class="field">
          <span class="field__label">输入参数 JSON</span>
          <el-input
            v-model="runInputsText"
            type="textarea"
            :rows="6"
            placeholder='例如 {"question": "这个工单的优先级是什么"}'
            :disabled="isLoading('run')"
          />
        </label>
        <p class="run-form__tip text-secondary">
          运行前会自动保存未保存修改；运行过程可在底部面板实时查看节点状态与输出
        </p>
      </div>
      <template #footer>
        <el-button :disabled="isLoading('run')" @click="showRunForm = false">取消</el-button>
        <el-button type="primary" :loading="isLoading('run')" @click="run('run', startRun)">
          开始运行
        </el-button>
      </template>
    </el-dialog>

    <!-- 运行面板 -->
    <section v-if="runOpen" class="run-panel">
      <header class="run-panel__head">
        <span class="run-panel__title">
          <span :class="`run-panel__state run-panel__state--${runState}`">
            {{ stateLabels[runState] }}
          </span>
        </span>
        <span v-if="currentRunId" class="run-panel__meta" title="运行 ID">
          {{ currentRunId }}
        </span>
        <span v-if="runDurationMs" class="run-panel__meta">{{ runDurationMs }}ms</span>
        <span v-if="usage" class="run-panel__meta">
          Token {{ usage.inputTokens }} / {{ usage.outputTokens }}
        </span>
        <div class="run-panel__actions">
          <el-button
            v-if="runState === 'running'"
            size="small"
            @click="stopRun"
          >
            停止
          </el-button>
          <el-button
            v-if="runState === 'failed' && currentRunId"
            size="small"
            type="warning"
            plain
            @click="rerunFailedNode"
          >
            从失败节点重跑
          </el-button>
          <el-button v-if="currentRunId" size="small" @click="gotoRuns">查看记录</el-button>
          <el-button size="small" @click="runOpen = false">收起</el-button>
        </div>
      </header>
      <el-alert v-if="runError" :title="runError" type="error" show-icon :closable="false" />
      <div class="run-panel__body">
        <div class="run-panel__nodes">
          <div v-if="!nodeOrder.length" class="run-panel__empty">等待节点执行…</div>
          <template v-for="nodeId in nodeOrder" :key="nodeId">
            <button
              type="button"
              class="run-node"
              :class="{ 'run-node--open': runDetailNodeId === nodeId }"
              @click="openRunDetail(nodeId)"
            >
              <span
                class="run-node__dot"
                :class="`run-node__dot--${nodeStates[nodeId].status}`"
              ></span>
              <span class="run-node__name">{{ nodeStates[nodeId].name }}</span>
              <span class="run-node__status">{{ nodeStatusText(nodeStates[nodeId].status) }}</span>
              <span class="run-node__meta">{{ nodeStates[nodeId].durationMs }}ms</span>
            </button>
            <div v-if="runDetailNodeId === nodeId" class="run-detail">
              <div v-if="runDetailLoading" class="run-detail__hint">节点记录加载中…</div>
              <template v-else-if="runDetailFor(nodeId)">
                <div class="run-detail__block">
                  <span class="run-detail__label">入参</span>
                  <pre class="run-detail__json">{{ prettyRunJson(runDetailFor(nodeId)?.inputJson) }}</pre>
                </div>
                <div class="run-detail__block">
                  <span class="run-detail__label">出参</span>
                  <pre class="run-detail__json">{{ prettyRunJson(runDetailFor(nodeId)?.outputJson) }}</pre>
                </div>
                <div v-if="runDetailFor(nodeId)?.errorMessage" class="run-detail__error">
                  {{ runDetailFor(nodeId)?.errorMessage }}
                </div>
              </template>
              <div v-else class="run-detail__hint">暂无该节点的执行记录</div>
            </div>
          </template>
        </div>
        <div class="run-panel__stream-wrap">
          <span class="run-panel__stream-label">流式输出</span>
          <pre ref="runStreamRef" class="run-panel__stream">{{
            streamText || '（LLM 节点输出将实时显示在这里）'
          }}</pre>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.editor {
  position: relative;
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: var(--ah-color-bg);
}

.editor__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-3);
  padding: var(--ah-space-2) var(--ah-space-4);
  border-bottom: 1px solid var(--ah-color-border);
  background: var(--ah-color-bg-elevated);
  flex-wrap: wrap;
}

.editor__left,
.editor__right {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.editor__name {
  font-weight: 600;
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.editor__validation {
  margin: var(--ah-space-2) var(--ah-space-4) 0;
  padding: var(--ah-space-2) var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card);
  font-size: var(--ah-font-size-sm);
}

.editor__validation-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.editor__ok {
  color: var(--ah-color-success);
  font-weight: 600;
}

.editor__invalid {
  color: var(--ah-color-danger);
  font-weight: 600;
}

.editor__issues {
  margin: var(--ah-space-2) 0 0;
  padding-left: var(--ah-space-4);
  color: var(--ah-color-text-secondary);
}

.editor__issues li {
  margin-bottom: var(--ah-space-1);
  cursor: default;
}

.editor__issue--click {
  cursor: pointer;
}

.editor__issue--click:hover {
  color: var(--ah-color-text);
}

.editor__rule {
  margin-right: var(--ah-space-1);
  color: var(--ah-color-danger);
  font-family: var(--ah-font-mono, monospace);
}

.editor__issue-node {
  margin-right: var(--ah-space-1);
  font-family: var(--ah-font-mono, monospace);
  color: var(--ah-color-text-muted);
}

.editor__issue-locate {
  margin-left: var(--ah-space-1);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
}

.editor__help h4 {
  margin: var(--ah-space-2) 0 var(--ah-space-1);
  font-size: var(--ah-font-size-sm);
}

.editor__help p {
  margin: 0 0 var(--ah-space-1);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  line-height: 1.6;
}

.editor__help ul {
  margin: 0;
  padding-left: var(--ah-space-4);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  line-height: 1.8;
}

.editor__help code {
  padding: 0 4px;
  border-radius: var(--ah-radius-xs);
  background: var(--ah-color-card-muted);
  font-family: var(--ah-font-mono, monospace);
  color: var(--ah-color-route-deep);
}

.editor__hint {
  margin: var(--ah-space-4);
  padding: var(--ah-space-6);
  text-align: center;
  color: var(--ah-color-text-secondary);
}

.editor__body {
  flex: 1 1 auto;
  display: flex;
  min-height: 0;
}

/* ---------- 节点面板 ---------- */

.palette {
  flex: 0 0 176px;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-3);
  border-right: 1px solid var(--ah-color-border);
  background: var(--ah-color-bg-elevated);
  overflow-y: auto;
}

.palette__title,
.inspector__title {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.palette__item {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  padding: var(--ah-space-2);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card);
  color: var(--ah-color-text);
  cursor: grab;
  text-align: left;
  transition:
    border-color var(--ah-duration-fast) var(--ah-ease),
    box-shadow var(--ah-duration-fast) var(--ah-ease);
}

.palette__item:hover {
  border-color: var(--ah-color-brand);
  box-shadow: var(--ah-shadow-sm);
}

.palette__item:active {
  cursor: grabbing;
}

.palette__icon {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: var(--ah-radius-sm);
  font-size: 15px;
}

.palette__icon--llm {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
}

.palette__icon--tool {
  color: var(--ah-color-route-deep);
  background: rgba(124, 58, 237, 0.1);
}

.palette__icon--retriever {
  color: var(--ah-color-success);
  background: rgba(21, 128, 61, 0.1);
}

.palette__icon--condition {
  color: var(--ah-color-warning);
  background: rgba(180, 83, 9, 0.1);
}

.palette__text {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
}

.palette__text strong {
  font-size: var(--ah-font-size-sm);
}

.palette__text span {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.palette__tip {
  margin-top: var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
  line-height: 1.6;
}

/* ---------- 画布 ---------- */

.canvas {
  position: relative;
  flex: 1 1 auto;
  min-width: 0;
  overflow: auto;
  background-image: radial-gradient(var(--ah-color-border) 1px, transparent 1px);
  background-size: 20px 20px;
}

.canvas--linking {
  cursor: crosshair;
  outline: 2px dashed var(--ah-color-brand);
  outline-offset: -2px;
}

.canvas__viewport {
  position: relative;
}

.canvas__inner {
  position: absolute;
  top: 0;
  left: 0;
  transform-origin: 0 0;
}

.canvas__edges {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.canvas__edge-hit {
  fill: none;
  stroke: transparent;
  stroke-width: 14;
  pointer-events: stroke;
  cursor: pointer;
}

.canvas__edge {
  fill: none;
  stroke: var(--ah-color-border-strong);
  stroke-width: 2;
  pointer-events: none;
}

.canvas__edge-group--selected .canvas__edge,
.canvas__edge-hit:hover ~ .canvas__edge {
  stroke: var(--ah-color-brand);
  stroke-width: 2.5;
}

.canvas__edge--true {
  stroke: var(--ah-color-success);
}

.canvas__edge--false {
  stroke: var(--ah-color-danger);
}

.canvas__edge-label {
  fill: var(--ah-color-text-muted);
  font-size: 11px;
  font-family: var(--ah-font-mono, monospace);
  text-anchor: middle;
  pointer-events: none;
  paint-order: stroke;
  stroke: var(--ah-color-bg-elevated);
  stroke-width: 4px;
}

.canvas__edge-label--true {
  fill: var(--ah-color-success);
}

.canvas__edge-label--false {
  fill: var(--ah-color-danger);
}

.canvas__link-preview {
  fill: none;
  stroke: var(--ah-color-brand);
  stroke-width: 2;
  stroke-dasharray: 6 4;
  pointer-events: none;
}

.canvas__empty {
  position: absolute;
  top: 0;
  left: 0;
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  pointer-events: none;
}

.canvas__empty-inner {
  text-align: center;
  padding: var(--ah-space-8);
  border-radius: var(--ah-radius-lg);
  border: 1px dashed var(--ah-color-border);
  background: var(--ah-color-card);
}

.canvas__empty-title {
  margin: 0 0 var(--ah-space-1);
  font-size: var(--ah-font-size-lg);
  font-weight: 600;
}

.canvas__empty-desc {
  margin: 0 0 var(--ah-space-3);
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.canvas__empty-steps {
  display: flex;
  gap: var(--ah-space-2);
  justify-content: center;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.canvas__empty-steps span {
  padding: var(--ah-space-1) var(--ah-space-2);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-card-muted);
}

.canvas__link-tip {
  position: sticky;
  top: var(--ah-space-3);
  z-index: 5;
  margin: var(--ah-space-3) auto 0;
  width: fit-content;
  padding: var(--ah-space-1) var(--ah-space-3);
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-brand);
  color: var(--ah-color-brand-contrast);
  font-size: var(--ah-font-size-xs);
  box-shadow: var(--ah-shadow-md);
}

.canvas__tools {
  position: sticky;
  bottom: var(--ah-space-3);
  z-index: 5;
  margin: 0 auto;
  width: fit-content;
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  padding: var(--ah-space-1) var(--ah-space-2);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-bg-elevated);
  box-shadow: var(--ah-shadow-md);
}

.canvas__scale {
  min-width: 40px;
  text-align: center;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.canvas__tools-sep {
  width: 1px;
  height: 14px;
  background: var(--ah-color-border);
}

/* ---------- 节点 ---------- */

.node {
  position: absolute;
  width: 180px;
  height: 76px;
  box-sizing: border-box;
  padding: var(--ah-space-2) var(--ah-space-3);
  border: 1.5px solid var(--ah-color-border-strong);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card);
  box-shadow: var(--ah-shadow-sm);
  cursor: grab;
  user-select: none;
  transition:
    border-color var(--ah-duration-fast) var(--ah-ease),
    box-shadow var(--ah-duration-fast) var(--ah-ease);
}

.node:hover {
  border-color: var(--ah-color-brand);
}

.node--active {
  border-color: var(--ah-color-brand);
  box-shadow: 0 0 0 2px var(--ah-color-brand-soft);
}

.node--link {
  border-color: var(--ah-color-warning);
  box-shadow: 0 0 0 2px rgba(180, 83, 9, 0.15);
}

.node--linkable {
  border-color: var(--ah-color-success);
  box-shadow: 0 0 0 2px rgba(21, 128, 61, 0.15);
}

.node--run-success {
  border-color: var(--ah-color-success);
}

.node--run-failed {
  border-color: var(--ah-color-danger);
  box-shadow: 0 0 0 2px rgba(185, 28, 28, 0.18);
}

.node--run-running {
  border-color: var(--ah-color-brand);
  animation: node-pulse 1.4s var(--ah-ease) infinite;
}

@keyframes node-pulse {
  0%,
  100% {
    box-shadow: 0 0 0 0 var(--ah-color-brand-soft);
  }
  50% {
    box-shadow: 0 0 0 6px var(--ah-color-brand-soft);
  }
}

.node__head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  margin-bottom: var(--ah-space-1);
}

.node__type {
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: var(--ah-radius-sm);
  font-size: 13px;
}

.node__type--llm {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
}

.node__type--tool {
  color: var(--ah-color-route-deep);
  background: rgba(124, 58, 237, 0.1);
}

.node__type--retriever {
  color: var(--ah-color-success);
  background: rgba(21, 128, 61, 0.1);
}

.node__type--condition {
  color: var(--ah-color-warning);
  background: rgba(180, 83, 9, 0.1);
}

.node__name {
  flex: 1 1 auto;
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.node__id {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.node__del {
  position: absolute;
  top: -9px;
  right: -9px;
  display: none;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border: 1px solid var(--ah-color-border-strong);
  border-radius: 50%;
  background: var(--ah-color-bg-elevated);
  color: var(--ah-color-text-secondary);
  font-size: 14px;
  line-height: 1;
  cursor: pointer;
  padding: 0;
}

.node:hover .node__del {
  display: flex;
}

.node__del:hover {
  color: var(--ah-color-danger);
  border-color: var(--ah-color-danger);
}

.node__port {
  position: absolute;
  top: 50%;
  width: 14px;
  height: 14px;
  margin-top: -7px;
  border: 2px solid var(--ah-color-brand);
  border-radius: 50%;
  background: var(--ah-color-bg-elevated);
  cursor: crosshair;
  padding: 0;
  transition: transform var(--ah-duration-fast) var(--ah-ease);
}

.node__port:hover {
  transform: scale(1.25);
}

.node__port--in {
  left: -8px;
}

.node__port--out {
  right: -8px;
}

/* ---------- 属性面板 ---------- */

.inspector {
  flex: 0 0 300px;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-3);
  border-left: 1px solid var(--ah-color-border);
  background: var(--ah-color-bg-elevated);
  overflow-y: auto;
}

.inspector__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.inspector__type {
  padding: 0 var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  border-radius: var(--ah-radius-sm);
}

.inspector__type--llm {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
}

.inspector__type--tool {
  color: var(--ah-color-route-deep);
  background: rgba(124, 58, 237, 0.1);
}

.inspector__type--retriever {
  color: var(--ah-color-success);
  background: rgba(21, 128, 61, 0.1);
}

.inspector__type--condition {
  color: var(--ah-color-warning);
  background: rgba(180, 83, 9, 0.1);
}

.inspector__empty {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-muted);
}

.inspector__mono {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.inspector__tip {
  margin: 0;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.inspector__vars {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  padding: var(--ah-space-2);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card-muted);
}

.inspector__chips {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-1);
}

.inspector__chip {
  padding: 2px var(--ah-space-2);
  border: 1px solid var(--ah-color-border-strong);
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-card);
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-xs);
  font-family: var(--ah-font-mono, monospace);
  cursor: pointer;
  transition:
    color var(--ah-duration-fast) var(--ah-ease),
    border-color var(--ah-duration-fast) var(--ah-ease);
}

.inspector__chip:hover {
  color: var(--ah-color-brand);
  border-color: var(--ah-color-brand);
}

.inspector__section {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding-top: var(--ah-space-2);
  border-top: 1px solid var(--ah-color-border);
}

.inspector__section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.inspector__section-hint {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.inspector__error {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-danger);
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
  color: var(--ah-color-text-muted);
  line-height: 1.5;
}

.option-main {
  margin-right: var(--ah-space-2);
}

.option-sub {
  float: right;
  max-width: 50%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.edge-row {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  padding: var(--ah-space-1);
  border-radius: var(--ah-radius-sm);
  font-size: var(--ah-font-size-xs);
  cursor: pointer;
}

.edge-row--selected,
.edge-row:hover {
  background: var(--ah-color-card-muted);
}

.edge-row__text {
  flex: 1 1 auto;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--ah-color-text-secondary);
}

.edge-row__when {
  flex: 0 0 auto;
  padding: 0 6px;
  border-radius: var(--ah-radius-full);
  font-size: var(--ah-font-size-xs);
  font-family: var(--ah-font-mono, monospace);
}

.edge-row__when--true {
  color: var(--ah-color-success);
  background: rgba(21, 128, 61, 0.1);
}

.edge-row__when--false {
  color: var(--ah-color-danger);
  background: rgba(185, 28, 28, 0.1);
}

.edge-row__remove {
  border: none;
  background: transparent;
  color: var(--ah-color-danger);
  cursor: pointer;
  font-size: var(--ah-font-size-xs);
}

.editor-input,
.editor-select {
  width: 100%;
}

.editor-select--mini {
  width: 92px;
  flex: 0 0 auto;
}

/* ---------- 运行弹窗 ---------- */

.run-form {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.run-form__tip {
  margin: 0;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  line-height: 1.6;
}

.run-form code {
  padding: 0 4px;
  border-radius: var(--ah-radius-xs);
  background: var(--ah-color-card-muted);
  font-family: var(--ah-font-mono, monospace);
}

/* ---------- 运行面板 ---------- */

.run-panel {
  flex: 0 0 auto;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  max-height: 320px;
  padding: var(--ah-space-2) var(--ah-space-4) var(--ah-space-3);
  border-top: 1px solid var(--ah-color-border);
  background: var(--ah-color-bg-elevated);
  overflow-y: auto;
}

.run-panel__head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
  flex-wrap: wrap;
}

.run-panel__title {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.run-panel__state--running {
  color: var(--ah-color-warning);
}

.run-panel__state--success {
  color: var(--ah-color-success);
}

.run-panel__state--failed {
  color: var(--ah-color-danger);
}

.run-panel__state--idle {
  color: var(--ah-color-text-secondary);
}

.run-panel__meta {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
  font-family: var(--ah-font-mono, monospace);
}

.run-panel__actions {
  margin-left: auto;
  display: flex;
  gap: var(--ah-space-1);
}

.run-panel__body {
  display: flex;
  gap: var(--ah-space-3);
  min-height: 120px;
}

.run-panel__nodes {
  flex: 0 0 300px;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  overflow-y: auto;
}

.run-panel__empty {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.run-node {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  padding: var(--ah-space-1) var(--ah-space-2);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-sm);
  background: var(--ah-color-card);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text);
  cursor: pointer;
  text-align: left;
  transition: border-color var(--ah-duration-fast) var(--ah-ease);
}

.run-node:hover {
  border-color: var(--ah-color-brand);
}

.run-node--open {
  border-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
}

.run-node__dot {
  flex: 0 0 auto;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--ah-color-text-muted);
}

.run-node__dot--success {
  background: var(--ah-color-success);
}

.run-node__dot--failed {
  background: var(--ah-color-danger);
}

.run-node__dot--running {
  background: var(--ah-color-warning);
  animation: node-pulse 1.4s var(--ah-ease) infinite;
}

.run-node__name {
  flex: 1 1 auto;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.run-node__status {
  color: var(--ah-color-text-secondary);
}

.run-node__meta {
  color: var(--ah-color-text-muted);
  font-variant-numeric: tabular-nums;
}

.run-detail {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--ah-space-2);
  padding: var(--ah-space-2);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-sm);
  background: var(--ah-color-card-muted);
  font-size: var(--ah-font-size-xs);
}

.run-detail__block {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  min-width: 0;
}

.run-detail__label {
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.run-detail__json {
  margin: 0;
  max-height: 140px;
  overflow: auto;
  padding: var(--ah-space-1) var(--ah-space-2);
  border-radius: var(--ah-radius-xs);
  border: 1px solid var(--ah-color-border);
  background: var(--ah-color-card);
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  line-height: 1.5;
  white-space: pre-wrap;
  word-break: break-all;
}

.run-detail__error {
  grid-column: 1 / -1;
  color: var(--ah-color-danger);
  word-break: break-all;
}

.run-detail__hint {
  grid-column: 1 / -1;
  color: var(--ah-color-text-muted);
}

.run-panel__stream-wrap {
  flex: 1 1 auto;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  min-width: 0;
}

.run-panel__stream-label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  font-weight: 600;
}

.run-panel__stream {
  flex: 1 1 auto;
  margin: 0;
  padding: var(--ah-space-2);
  min-height: 96px;
  max-height: 200px;
  overflow: auto;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  white-space: pre-wrap;
  word-break: break-all;
}

@media (max-width: 960px) {
  .inspector {
    flex: 0 0 260px;
  }

  .run-panel__body {
    flex-direction: column;
  }

  .run-panel__nodes {
    flex: none;
    max-height: 160px;
  }

  .run-detail {
    grid-template-columns: 1fr;
  }
}
</style>
