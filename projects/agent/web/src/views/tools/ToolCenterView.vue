<script setup lang="ts">
import { onMounted, reactive, ref, computed, watch } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import {
  createMcpServer,
  deleteMcpServer,
  getMcpMarketRanking,
  getMcpTemplate,
  getToolPermissions,
  installMcpTemplate,
  listMcpServers,
  listMcpTemplates,
  listMyMcpTemplates,
  listToolPermissionRequests,
  listTools,
  rateMcpTemplate,
  syncMcpServer,
  testMcpServer,
  testTool,
  uninstallMcpTemplate,
  updateMcpServer,
  updateToolPermissions,
  upgradeMcpTemplate,
} from '@/api/modules/tools'
import { listUsers } from '@/api/modules/admin'
import { useAuthStore } from '@/stores/auth'
import type {
  McpHealth,
  McpRankingItem,
  McpServer,
  McpServerPayload,
  McpTemplate,
  McpTemplateDetail,
  McpTransport,
  ToolInfo,
  ToolPermissionRequest,
  ToolTestResult,
} from '@/types/tool'
import PermissionRequestDialog from '@/components/tools/PermissionRequestDialog.vue'
import PermissionRequestReviewPanel from '@/components/tools/PermissionRequestReviewPanel.vue'
import TemplateSubmitDialog from '@/components/tools/TemplateSubmitDialog.vue'
import TemplateReviewPanel from '@/components/tools/TemplateReviewPanel.vue'
import { formatRelative } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { rsaEncrypt } from '@/utils/crypto'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

const authStore = useAuthStore()
const { run, isLoading, isRowPending } = useActionLoading('tool-center')

type TabKey = 'servers' | 'templateMarket' | 'market' | 'permissions'

const tab = ref<TabKey>('servers')
const servers = ref<McpServer[]>([])
const tools = ref<ToolInfo[]>([])
const loading = ref(false)
const errorMessage = ref('')

const healthLabels: Record<McpHealth, string> = {
  healthy: '健康',
  unhealthy: '异常',
  unknown: '未知',
}

function healthType(status: McpHealth): 'success' | 'warning' | 'danger' | 'info' {
  if (status === 'healthy') return 'success'
  if (status === 'unhealthy') return 'danger'
  return 'info'
}

async function loadServers(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listMcpServers()
    servers.value = result.items
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, 'MCP 服务加载失败')
  } finally {
    loading.value = false
  }
}

async function loadTools(): Promise<void> {
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listTools()
    tools.value = result.items
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '工具列表加载失败')
  } finally {
    loading.value = false
  }
}

/** 我的权限申请（后端强制普通用户只看自己），驱动工具市场卡片状态机 */
const myRequests = ref<Record<string, ToolPermissionRequest>>({})

async function loadMyRequests(): Promise<void> {
  try {
    const result = await listToolPermissionRequests({ size: 100 })
    const next: Record<string, ToolPermissionRequest> = {}
    for (const item of result.items) {
      if (item.status === 'approved') continue
      next[`${item.serverId}|${item.toolName}`] = item
    }
    myRequests.value = next
  } catch {
    // 申请状态加载失败不阻塞工具市场展示
  }
}

function myRequestOf(tool: ToolInfo): ToolPermissionRequest | undefined {
  return myRequests.value[`${tool.serverId}|${tool.name}`]
}

const requestDialog = reactive({
  visible: false,
  serverId: '',
  serverName: '',
  toolName: '',
})

function openRequest(tool: ToolInfo): void {
  requestDialog.serverId = tool.serverId
  requestDialog.serverName = serverNameOf(tool.serverId)
  requestDialog.toolName = tool.name
  requestDialog.visible = true
}

function onRequestSubmitted(request: ToolPermissionRequest): void {
  myRequests.value[`${request.serverId}|${request.toolName}`] = request
}

function serverNameOf(serverId: string): string {
  return servers.value.find((server) => server.id === serverId)?.name ?? serverId
}

/* ---------- 服务注册 / 编辑 ---------- */

const showForm = ref(false)
const saving = ref(false)
const editingId = ref('')
const form = reactive({
  name: '',
  slug: '',
  transport: 'stdio' as McpTransport,
  command: '',
  argsText: '',
  url: '',
  envText: '',
  headersText: '',
  timeoutMs: 10000,
  enabled: true,
})

function parsePairs(text: string): Record<string, string> {
  const pairs: Record<string, string> = {}
  text
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
    .forEach((line) => {
      const index = line.indexOf('=')
      if (index > 0) {
        pairs[line.slice(0, index).trim()] = line.slice(index + 1).trim()
      }
    })
  return pairs
}

function pairsToText(pairs?: Record<string, string> | null): string {
  if (!pairs) {
    return ''
  }
  return Object.entries(pairs)
    .map(([key, value]) => `${key}=${value}`)
    .join('\n')
}

function resetForm(): void {
  editingId.value = ''
  Object.assign(form, {
    name: '',
    slug: '',
    transport: 'stdio',
    command: '',
    argsText: '',
    url: '',
    envText: '',
    headersText: '',
    timeoutMs: 10000,
    enabled: true,
  })
}

function openCreate(): void {
  resetForm()
  showForm.value = true
}

function openEdit(server: McpServer): void {
  resetForm()
  editingId.value = server.id
  Object.assign(form, {
    name: server.name,
    slug: server.slug,
    transport: server.transport,
    command: server.command ?? '',
    argsText: (server.args ?? []).join(' '),
    url: server.url ?? '',
    envText: pairsToText(server.env),
    headersText: pairsToText(server.headers),
    timeoutMs: server.timeoutMs,
    enabled: server.enabled,
  })
  showForm.value = true
}

/** 隐私值（env/headers）走前端 RSA 加密；掩码回填 **** 表示未修改，原样透传 */
async function encryptPairs(pairs: Record<string, string>): Promise<Record<string, string>> {
  const encrypted: Record<string, string> = {}
  for (const [key, value] of Object.entries(pairs)) {
    encrypted[key] = value === '****' ? value : await rsaEncrypt(value)
  }
  return encrypted
}

async function buildPayload(): Promise<McpServerPayload> {
  const args = form.argsText.trim() ? form.argsText.trim().split(/\s+/) : []
  const payload: McpServerPayload = {
    name: form.name.trim(),
    slug: form.slug.trim(),
    transport: form.transport,
    args,
    env: form.transport === 'stdio' ? await encryptPairs(parsePairs(form.envText)) : undefined,
    headers: form.transport === 'http' ? await encryptPairs(parsePairs(form.headersText)) : undefined,
    command: form.transport === 'stdio' ? form.command.trim() || null : null,
    url: form.transport === 'http' ? form.url.trim() || null : null,
    timeoutMs: form.timeoutMs,
    enabled: form.enabled,
  }
  return payload
}

async function submitForm(): Promise<void> {
  if (!form.name.trim()) {
    ElMessage.warning('请输入服务名称')
    return
  }
  if (!/^[a-z][a-z0-9_]{1,31}$/.test(form.slug.trim())) {
    ElMessage.warning('slug 需以小写字母开头，仅含小写字母、数字与下划线，长度 2-32')
    return
  }
  if (form.transport === 'stdio' && !form.command.trim()) {
    ElMessage.warning('stdio 服务必须填写启动命令')
    return
  }
  if (form.transport === 'http' && !form.url.trim()) {
    ElMessage.warning('http 服务必须填写地址')
    return
  }
  saving.value = true
  try {
    if (editingId.value) {
      await updateMcpServer(editingId.value, await buildPayload())
      ElMessage.success('服务已更新')
    } else {
      await createMcpServer(await buildPayload())
      ElMessage.success('服务已注册，已自动探活并同步工具')
    }
    showForm.value = false
    await loadServers()
  } catch (error) {
    showApiError(error, '保存失败')
  } finally {
    saving.value = false
  }
}

async function runServerTest(server: McpServer): Promise<void> {
  try {
    const result = await testMcpServer(server.id)
    if (result.reachable) {
      ElMessage.success(`连接正常，耗时 ${result.latencyMs}ms，工具 ${result.tools.length} 个`)
    } else {
      const detail = result.errorMessage ? `：${result.errorMessage}` : '，请检查地址或命令'
      ElMessage.warning(`连接失败（${result.errorCode ?? '40005'}）${detail}`)
    }
    await loadServers()
  } catch (error) {
    showApiError(error, '测试失败')
  }
}

async function runServerSync(server: McpServer): Promise<void> {
  try {
    const result = await syncMcpServer(server.id)
    ElMessage.success(`已同步 ${result.tools.length} 个工具`)
    await loadServers()
  } catch (error) {
    showApiError(error, '同步失败')
  }
}

async function removeServer(server: McpServer): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认删除「${server.name}」？该服务的授权与工具缓存会一并清理。`,
      '删除 MCP 服务',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await deleteMcpServer(server.id)
    ElMessage.success('服务已删除')
    await loadServers()
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

/* ---------- 工具市场参数结构 ---------- */

interface ParamRow {
  name: string
  type: string
  required: boolean
  description: string
}

/** T-07：展开状态按工具名记录 */
const expandedParams = ref<Record<string, boolean>>({})

function toggleParams(name: string): void {
  expandedParams.value = { ...expandedParams.value, [name]: !expandedParams.value[name] }
}

/** 把工具 parameter schema 拍平成表格行 */
function paramRows(tool: ToolInfo): ParamRow[] {
  const properties = tool.parameters?.properties ?? {}
  const required = new Set(tool.parameters?.required ?? [])
  return Object.entries(properties).map(([name, raw]) => {
    const schema = (raw ?? {}) as Record<string, unknown>
    return {
      name,
      type: typeof schema.type === 'string' ? schema.type : 'any',
      required: required.has(name),
      description: typeof schema.description === 'string' ? schema.description : '',
    }
  })
}

/* ---------- 工具试用 ---------- */

const trialTool = ref<ToolInfo | null>(null)
const trialMode = ref<'form' | 'json'>('form')
const trialJson = ref('{}')
const trialResult = ref<ToolTestResult | null>(null)
const trialShowRaw = ref(false)
const trialing = ref(false)

/** 表单输入分类型存储，避免联合类型 v-model 类型冲突 */
const trialStrings = reactive<Record<string, string>>({})
const trialNumbers = reactive<Record<string, number | null>>({})
const trialBooleans = reactive<Record<string, boolean>>({})
const trialJsons = reactive<Record<string, string>>({})

interface TrialField {
  name: string
  type: string
  kind: 'text' | 'number' | 'boolean' | 'json'
  required: boolean
  description: string
  example: string
}

/** 从参数描述中提取「」/引号内的示例值用于预填 */
function exampleFromDescription(description: string): string {
  const match = description.match(/[「“]([^」”]{1,32})[」”]/)
  return match ? match[1] : ''
}

/** 把工具 parameter schema 拍平成试用表单字段 */
function trialFieldsOf(tool: ToolInfo): TrialField[] {
  const properties = tool.parameters?.properties ?? {}
  const requiredSet = new Set(tool.parameters?.required ?? [])
  return Object.entries(properties).map(([name, raw]) => {
    const schema = (raw ?? {}) as Record<string, unknown>
    const type = typeof schema.type === 'string' ? schema.type : 'any'
    const description = typeof schema.description === 'string' ? schema.description : ''
    const kind: TrialField['kind'] =
      type === 'number' || type === 'integer'
        ? 'number'
        : type === 'boolean'
          ? 'boolean'
          : type === 'object' || type === 'array'
            ? 'json'
            : 'text'
    return {
      name,
      type,
      kind,
      required: requiredSet.has(name),
      description,
      example: exampleFromDescription(description),
    }
  })
}

const trialFields = computed(() => (trialTool.value ? trialFieldsOf(trialTool.value) : []))

function clearTrialForm(): void {
  Object.keys(trialStrings).forEach((key) => delete trialStrings[key])
  Object.keys(trialNumbers).forEach((key) => delete trialNumbers[key])
  Object.keys(trialBooleans).forEach((key) => delete trialBooleans[key])
  Object.keys(trialJsons).forEach((key) => delete trialJsons[key])
}

/** 从表单组装调用参数：空的可选参数省略，必填布尔始终携带 */
function buildTrialArgs(fields: TrialField[]): Record<string, unknown> {
  const args: Record<string, unknown> = {}
  fields.forEach((field) => {
    if (field.kind === 'number') {
      const value = trialNumbers[field.name]
      if (value !== null && value !== undefined) {
        args[field.name] = value
      }
    } else if (field.kind === 'boolean') {
      if (field.required || trialBooleans[field.name]) {
        args[field.name] = trialBooleans[field.name] ?? false
      }
    } else if (field.kind === 'json') {
      const text = (trialJsons[field.name] ?? '').trim()
      if (text) {
        try {
          args[field.name] = JSON.parse(text) as unknown
        } catch {
          /* 非法 JSON 由 hasTrialValue 在提交前拦截 */
        }
      }
    } else {
      const text = (trialStrings[field.name] ?? '').trim()
      if (text) {
        args[field.name] = text
      }
    }
  })
  return args
}

function hasTrialValue(field: TrialField): boolean {
  if (field.kind === 'number') {
    const value = trialNumbers[field.name]
    return value !== null && value !== undefined
  }
  if (field.kind === 'boolean') {
    return true
  }
  if (field.kind === 'json') {
    const text = (trialJsons[field.name] ?? '').trim()
    if (!text) {
      return false
    }
    try {
      JSON.parse(text)
      return true
    } catch {
      return false
    }
  }
  return (trialStrings[field.name] ?? '').trim() !== ''
}

function openTrial(tool: ToolInfo): void {
  trialTool.value = tool
  trialResult.value = null
  trialShowRaw.value = false
  clearTrialForm()
  const fields = trialFieldsOf(tool)
  fields.forEach((field) => {
    if (field.kind === 'number') {
      trialNumbers[field.name] = null
    } else if (field.kind === 'boolean') {
      trialBooleans[field.name] = false
    } else if (field.kind === 'json') {
      trialJsons[field.name] = field.type === 'array' ? '[]' : '{}'
    } else {
      trialStrings[field.name] = field.example
    }
  })
  trialMode.value = fields.length ? 'form' : 'json'
  if (trialMode.value === 'form') {
    trialJson.value = JSON.stringify(buildTrialArgs(fields), null, 2)
  } else {
    const template: Record<string, string> = {}
    ;(tool.parameters?.required ?? []).forEach((name) => {
      template[name] = ''
    })
    trialJson.value = JSON.stringify(template, null, 2)
  }
}

function onTrialModeChange(value: string | number | boolean | undefined): void {
  const mode = value === 'json' ? 'json' : 'form'
  if (mode === trialMode.value) {
    return
  }
  if (mode === 'json') {
    trialJson.value = JSON.stringify(buildTrialArgs(trialFields.value), null, 2)
  } else {
    // 把 JSON 内容回填到表单，支持两种模式来回切换
    try {
      const parsed = JSON.parse(trialJson.value || '{}') as Record<string, unknown>
      trialFields.value.forEach((field) => {
        const value = parsed[field.name]
        if (value === undefined || value === null) {
          return
        }
        if (field.kind === 'number') {
          trialNumbers[field.name] = Number(value)
        } else if (field.kind === 'boolean') {
          trialBooleans[field.name] = Boolean(value)
        } else if (field.kind === 'json') {
          trialJsons[field.name] = JSON.stringify(value, null, 2)
        } else {
          trialStrings[field.name] = String(value)
        }
      })
    } catch {
      /* 非法 JSON 时保留表单当前内容 */
    }
  }
  trialMode.value = mode
}

function prettyTrialJson(value: string): string {
  try {
    return JSON.stringify(JSON.parse(value), null, 2)
  } catch {
    return value
  }
}

/** 提取工具返回的可读正文：优先 content 文本，其次 structuredContent，最后原始 JSON */
function extractTrialText(result: unknown): string {
  if (result === null || result === undefined) {
    return ''
  }
  if (typeof result === 'string') {
    return prettyTrialJson(result)
  }
  if (typeof result !== 'object') {
    return String(result)
  }
  const obj = result as Record<string, unknown>
  const content = Array.isArray(obj.content) ? obj.content : []
  const texts = content
    .filter((item): item is Record<string, unknown> => !!item && typeof item === 'object')
    .filter((item) => item.type === 'text')
    .map((item) => String(item.text ?? ''))
  if (texts.length) {
    return texts.map((text) => prettyTrialJson(text)).join('\n')
  }
  if (obj.structuredContent !== undefined) {
    return JSON.stringify(obj.structuredContent, null, 2)
  }
  if (obj.text !== undefined) {
    return prettyTrialJson(String(obj.text))
  }
  return JSON.stringify(obj, null, 2)
}

const trialView = computed(() => {
  const result = trialResult.value
  if (!result) {
    return null
  }
  return {
    ok: result.status === 'success',
    durationMs: result.durationMs,
    truncated: result.truncated,
    text: extractTrialText(result.result),
    raw: JSON.stringify(result, null, 2),
  }
})

async function copyTrialText(): Promise<void> {
  if (!trialView.value) {
    return
  }
  try {
    await navigator.clipboard.writeText(trialView.value.text)
    ElMessage.success('已复制结果')
  } catch {
    ElMessage.warning('复制失败，请手动选择文本复制')
  }
}

async function submitTrial(): Promise<void> {
  const tool = trialTool.value
  if (!tool) {
    return
  }
  let args: Record<string, unknown>
  if (trialMode.value === 'form' && trialFields.value.length) {
    const missing = trialFields.value.find((field) => field.required && !hasTrialValue(field))
    if (missing) {
      ElMessage.warning(`请填写必填参数「${missing.name}」`)
      return
    }
    args = buildTrialArgs(trialFields.value)
  } else {
    try {
      args = JSON.parse(trialJson.value || '{}') as Record<string, unknown>
    } catch {
      ElMessage.warning('参数需为合法 JSON')
      return
    }
  }
  trialing.value = true
  try {
    trialResult.value = await testTool(tool.name, args)
  } catch (error) {
    showApiError(error, '调用失败')
  } finally {
    trialing.value = false
  }
}

/* ---------- 授权矩阵（主体选择 / 过滤 / 折叠） ---------- */

const subjectType = ref<'role' | 'user'>('role')
/** role 主体：直接传角色编码（后端 resolveSubjectId 支持 code 或 ID） */
const roleCode = ref('admin')
/** user 主体：远程搜索选中的用户 ID */
const userSubjectId = ref('')
const userOptions = ref<Array<{ id: string; username: string; nickname: string }>>([])
const userSearching = ref(false)
let userSearchTimer: number | undefined
const permLoaded = ref(false)
const permSaving = ref(false)
const permState = reactive<Record<string, boolean>>({})
/** 工具名过滤 + 服务折叠（默认收起，过滤命中时自动展开） */
const toolFilter = ref('')
const collapsedServers = reactive<Record<string, boolean>>({})

const effectiveSubjectId = computed(() =>
  subjectType.value === 'role' ? roleCode.value : userSubjectId.value,
)

function permKey(serverId: string, toolName: string): string {
  return `${serverId}|${toolName}`
}

function searchUsers(keyword: string): void {
  window.clearTimeout(userSearchTimer)
  if (!keyword.trim()) {
    userOptions.value = []
    return
  }
  userSearchTimer = window.setTimeout(async () => {
    userSearching.value = true
    try {
      const result = await listUsers({ keyword: keyword.trim(), page: 1, size: 20 })
      userOptions.value = result.items.map((user) => ({
        id: user.id,
        username: user.username,
        nickname: user.nickname,
      }))
    } catch (error) {
      showApiError(error, '用户搜索失败')
    } finally {
      userSearching.value = false
    }
  }, 300)
}

function onSubjectTypeChange(): void {
  permLoaded.value = false
  Object.keys(permState).forEach((key) => delete permState[key])
}

function isServerCollapsed(serverId: string): boolean {
  return Boolean(collapsedServers[serverId])
}

function toggleServer(serverId: string): void {
  collapsedServers[serverId] = !collapsedServers[serverId]
}

const filteredServers = computed(() =>
  servers.value
    .map((server) => ({
      server,
      tools: server.tools.filter((tool) => {
        const keyword = toolFilter.value.trim().toLowerCase()
        return !keyword || tool.name.toLowerCase().includes(keyword)
      }),
    }))
    .filter((entry) => !toolFilter.value.trim() || entry.tools.length > 0),
)

watch(toolFilter, (keyword) => {
  if (keyword.trim()) {
    servers.value.forEach((server) => {
      collapsedServers[server.id] = false
    })
  }
})

async function loadPermissions(): Promise<void> {
  if (!effectiveSubjectId.value) return
  permLoaded.value = false
  Object.keys(permState).forEach((key) => delete permState[key])
  try {
    const result = await getToolPermissions(subjectType.value, effectiveSubjectId.value)
    result.items.forEach((item) => {
      if (item.allowed) {
        permState[permKey(item.serverId, item.toolName)] = true
      }
    })
    permLoaded.value = true
  } catch (error) {
    showApiError(error, '授权加载失败')
  }
}

async function savePermissions(): Promise<void> {
  if (!servers.value.length) {
    ElMessage.warning('服务列表尚未加载完成')
    return
  }
  const items: Array<{ serverId: string; toolName: string; allowed: boolean }> = []
  servers.value.forEach((server) => {
    server.tools.forEach((tool) => {
      if (permState[permKey(server.id, tool.name)]) {
        items.push({ serverId: server.id, toolName: tool.name, allowed: true })
      }
    })
    if (permState[permKey(server.id, '*')]) {
      items.push({ serverId: server.id, toolName: '*', allowed: true })
    }
  })
  permSaving.value = true
  try {
    const result = await updateToolPermissions({
      subjectType: subjectType.value,
      subjectId: effectiveSubjectId.value,
      items,
    })
    ElMessage.success(`授权已更新，共 ${result.updated} 条`)
  } catch (error) {
    showApiError(error, '授权保存失败')
  } finally {
    permSaving.value = false
  }
}

const permReviewPanel = ref<InstanceType<typeof PermissionRequestReviewPanel> | null>(null)

function onRequestDecided(): void {
  // 批准后立即刷新矩阵，反映新授权
  if (permLoaded.value) {
    void loadPermissions()
  }
}

onMounted(() => switchTab('servers'))

/* ---------- 服务市场（模板目录） ---------- */

const templates = ref<McpTemplate[]>([])
const ranking = ref<McpRankingItem[]>([])
const templateKeyword = ref('')
const templateCategory = ref('')
const templateLoading = ref(false)

const templateCategories = computed(() => {
  const set = new Set<string>()
  templates.value.forEach((item) => {
    if (item.category) {
      set.add(item.category)
    }
  })
  return Array.from(set)
})

async function loadTemplateMarket(): Promise<void> {
  templateLoading.value = true
  try {
    const [listResult, rankResult] = await Promise.all([
      listMcpTemplates({
        keyword: templateKeyword.value.trim() || undefined,
        category: templateCategory.value || undefined,
      }),
      getMcpMarketRanking(5),
    ])
    templates.value = listResult.items
    ranking.value = rankResult.items
  } catch (error) {
    showApiError(error, '服务市场加载失败')
  } finally {
    templateLoading.value = false
  }
}

/* ---------- 模板提交 / 我的提交 / 待审核 ---------- */

const myTemplatesPageSize = ref(10)

const myTemplates = ref<McpTemplate[]>([])
const myTemplatesTotal = ref(0)
const myTemplatesPage = ref(1)
const templateReviewPanel = ref<InstanceType<typeof TemplateReviewPanel> | null>(null)
const submitDialog = reactive({ visible: false })
const editingTemplate = ref<McpTemplate | null>(null)

const reviewLabels: Record<string, string> = {
  pending: '审核中',
  approved: '已通过',
  rejected: '已驳回',
}

function reviewTagType(status?: string | null): 'info' | 'success' | 'danger' {
  if (status === 'approved') return 'success'
  if (status === 'rejected') return 'danger'
  return 'info'
}

async function loadMyTemplates(): Promise<void> {
  try {
    const result = await listMyMcpTemplates({
      page: myTemplatesPage.value,
      size: myTemplatesPageSize.value,
    })
    myTemplates.value = result.items
    myTemplatesTotal.value = result.total
  } catch (error) {
    showApiError(error, '我的提交加载失败')
  }
}

function handleMyTemplatesPageChange(payload: { page: number; size: number }): void {
  myTemplatesPage.value = payload.page
  myTemplatesPageSize.value = payload.size
  void run('my-page', loadMyTemplates)
}

function openSubmitTemplate(): void {
  editingTemplate.value = null
  submitDialog.visible = true
}

function editMyTemplate(template: McpTemplate): void {
  editingTemplate.value = template
  submitDialog.visible = true
}

async function onTemplateSubmitted(): Promise<void> {
  await Promise.all([loadMyTemplates(), loadTemplateMarket()])
  templateReviewPanel.value?.refresh()
}

function onTemplateReviewed(): void {
  void loadTemplateMarket()
}

/** tab 懒加载：首次进入对应 tab 才拉取数据，避免进页面即全量请求 */
const loadedTabs = reactive<Record<TabKey, boolean>>({
  servers: false,
  templateMarket: false,
  market: false,
  permissions: false,
})

/** 服务/工具数据失效：安装/卸载/升级模板会改变服务与工具集合，下次进入对应 tab 自动重载 */
function invalidateServerTabs(): void {
  loadedTabs.servers = false
  loadedTabs.market = false
  loadedTabs.permissions = false
}

function switchTab(key: TabKey): void {
  tab.value = key
  if (loadedTabs[key]) return
  loadedTabs[key] = true
  if (key === 'servers') {
    void loadServers()
  } else if (key === 'market') {
    void Promise.all([loadTools(), loadMyRequests()])
  } else if (key === 'templateMarket') {
    void Promise.all([loadTemplateMarket(), loadMyTemplates()])
  } else if (key === 'permissions') {
    // 矩阵渲染依赖服务列表，授权数据在选定主体后按需加载
    void loadServers()
  }
}

/* ---------- 安装 / 卸载 / 升级 / 评分 ---------- */

const installTarget = ref<McpTemplateDetail | null>(null)
const installSaving = ref(false)
const installForm = reactive({
  name: '',
  slug: '',
  enabled: true,
  values: {} as Record<string, string>,
})

async function openInstall(template: McpTemplate): Promise<void> {
  try {
    const detail = await getMcpTemplate(template.id)
    installForm.name = detail.name
    installForm.slug = detail.slug
    installForm.enabled = true
    installForm.values = {}
    detail.params.forEach((param) => {
      installForm.values[param.key] = param.defaultValue ?? ''
    })
    installTarget.value = detail
  } catch (error) {
    showApiError(error, '模板详情加载失败')
  }
}

async function submitInstall(): Promise<void> {
  if (!installTarget.value) {
    return
  }
  if (!/^[a-z][a-z0-9_]{1,31}$/.test(installForm.slug.trim())) {
    ElMessage.warning('slug 需以小写字母开头，仅含小写字母、数字与下划线，长度 2-32')
    return
  }
  const env: Record<string, string> = {}
  const headers: Record<string, string> = {}
  for (const param of installTarget.value.params) {
    const raw = (installForm.values[param.key] ?? '').trim()
    if (!raw) {
      if (param.required) {
        ElMessage.warning(`请填写${param.label || param.key}`)
        return
      }
      continue
    }
    const value = param.secret ? await rsaEncrypt(raw) : raw
    if (param.target === 'header') {
      headers[param.key] = value
    } else {
      env[param.key] = value
    }
  }
  installSaving.value = true
  try {
    const result = await installMcpTemplate(installTarget.value.id, {
      name: installForm.name.trim(),
      slug: installForm.slug.trim(),
      env,
      headers,
      enabled: installForm.enabled,
    })
    ElMessage.success(`已安装「${result.name}」，同步工具 ${result.toolCount} 个`)
    installTarget.value = null
    invalidateServerTabs()
    await loadTemplateMarket()
  } catch (error) {
    showApiError(error, '安装失败')
  } finally {
    installSaving.value = false
  }
}

async function uninstallTemplate(template: McpTemplate): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认卸载「${template.name}」？对应服务实例、工具缓存与授权会一并清理。`,
      '卸载模板',
      { type: 'warning', confirmButtonText: '卸载', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    await uninstallMcpTemplate(template.id)
    ElMessage.success('已卸载')
    invalidateServerTabs()
    await loadTemplateMarket()
  } catch (error) {
    showApiError(error, '卸载失败')
  }
}

async function upgradeTemplate(template: McpTemplate): Promise<void> {
  try {
    const result = await upgradeMcpTemplate(template.id)
    if (result.synced) {
      ElMessage.success(`已升级到 ${result.toVersion}，工具 ${result.toolCount} 个`)
    } else {
      ElMessage.warning(`配置已升级到 ${result.toVersion}，但工具同步失败，请稍后重试`)
    }
    invalidateServerTabs()
    await loadTemplateMarket()
  } catch (error) {
    showApiError(error, '升级失败')
  }
}

async function rateTemplate(template: McpTemplate, score: number): Promise<void> {
  try {
    await rateMcpTemplate(template.id, score)
    ElMessage.success(`已评 ${score} 分`)
    await loadTemplateMarket()
  } catch (error) {
    showApiError(error, '评分失败')
  }
}
</script>

<template>
  <div class="page tools">
    <header class="tools__header">
      <div>
        <h1 class="tools__title">工具中心</h1>
        <p class="text-secondary">注册 MCP 服务、试用工具并按主体配置授权</p>
      </div>
      <el-button v-if="authStore.isAdmin && tab === 'servers'" type="primary" @click="openCreate">
        注册服务
      </el-button>
    </header>

    <nav class="tools__tabs">
      <button
        type="button"
        class="tools__tab"
        :class="{ 'tools__tab--active': tab === 'servers' }"
        @click="switchTab('servers')"
      >
        MCP 服务
      </button>
      <button
        type="button"
        class="tools__tab"
        :class="{ 'tools__tab--active': tab === 'templateMarket' }"
        @click="switchTab('templateMarket')"
      >
        服务市场
      </button>
      <button
        type="button"
        class="tools__tab"
        :class="{ 'tools__tab--active': tab === 'market' }"
        @click="switchTab('market')"
      >
        工具市场
      </button>
      <button
        v-if="authStore.isAdmin"
        type="button"
        class="tools__tab"
        :class="{ 'tools__tab--active': tab === 'permissions' }"
        @click="switchTab('permissions')"
      >
        授权与申请
      </button>
    </nav>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <div v-if="loading" class="tools__hint">加载中…</div>

    <template v-else>
      <section v-if="tab === 'servers'" class="tools__list">
        <div v-if="!servers.length" class="tools__hint">
          还没有 MCP 服务{{ authStore.isAdmin ? '，点击右上角「注册服务」开始' : '' }}
        </div>
        <article v-for="server in servers" :key="server.id" class="server-card">
          <header class="server-card__head">
            <div>
              <h2 class="server-card__name">{{ server.name }}</h2>
              <span class="server-card__slug">{{ server.slug }}</span>
            </div>
            <div class="server-card__tags">
              <el-tag size="small" type="info">{{ server.transport }}</el-tag>
              <el-tag size="small" :type="healthType(server.healthStatus)">
                {{ healthLabels[server.healthStatus] }}
              </el-tag>
              <el-tag v-if="!server.enabled" size="small" type="warning">已停用</el-tag>
            </div>
          </header>

          <p class="server-card__meta">
            <span v-if="server.transport === 'stdio'">
              命令：{{ server.command || '—' }} {{ (server.args ?? []).join(' ') }}
            </span>
            <span v-else>地址：{{ server.url || '—' }}</span>
          </p>
          <p class="server-card__meta">
            工具 {{ server.tools.length }} 个 · 超时 {{ server.timeoutMs }}ms ·
            {{ server.lastCheckAt ? `探活 ${formatRelative(server.lastCheckAt)}` : '尚未探活' }}
          </p>

          <div class="server-card__tools">
            <el-tag v-for="tool in server.tools" :key="tool.name" size="small" type="info">
              {{ tool.name }}
            </el-tag>
          </div>

          <footer v-if="authStore.isAdmin" class="server-card__actions">
            <el-button
              size="small"
              :loading="isLoading('test', server.id)"
              :disabled="isRowPending(server.id)"
              @click="run('test', () => runServerTest(server), server.id)"
            >测试连接</el-button>
            <el-button
              size="small"
              :loading="isLoading('sync', server.id)"
              :disabled="isRowPending(server.id)"
              @click="run('sync', () => runServerSync(server), server.id)"
            >同步工具</el-button>
            <el-button size="small" :disabled="isRowPending(server.id)" @click="openEdit(server)">编辑</el-button>
            <el-button
              size="small"
              type="danger"
              plain
              :loading="isLoading('remove', server.id)"
              :disabled="isRowPending(server.id)"
              @click="run('remove', () => removeServer(server), server.id)"
            >删除</el-button>
          </footer>
        </article>
      </section>

      <section v-else-if="tab === 'templateMarket'" class="template-market">
        <div class="template-market__bar">
          <el-input
            v-model="templateKeyword"
            class="template-market__search"
            placeholder="搜索模板名称、slug 或简介"
            :disabled="isLoading('refresh')"
            @keyup.enter="run('refresh', loadTemplateMarket)"
          />
          <el-select
            v-model="templateCategory"
            class="tools__select"
            :disabled="isLoading('refresh')"
            @change="run('refresh', loadTemplateMarket)"
          >
            <el-option label="全部分类" value="" />
            <el-option
              v-for="category in templateCategories"
              :key="category"
              :label="category"
              :value="category"
            />
          </el-select>
          <el-button :loading="isLoading('refresh') || templateLoading" @click="run('refresh', loadTemplateMarket)">刷新</el-button>
          <el-button type="primary" @click="openSubmitTemplate">提交模板</el-button>
        </div>

        <TemplateReviewPanel
          v-if="authStore.isAdmin"
          ref="templateReviewPanel"
          class="template-market__review"
          @reviewed="onTemplateReviewed"
        />

        <div v-if="myTemplates.length" class="my-templates">
          <header class="my-templates__head">
            <h2 class="my-templates__title">我的提交</h2>
            <el-button size="small" @click="openSubmitTemplate">提交新模板</el-button>
          </header>
          <ul class="my-templates__list">
            <li v-for="template in myTemplates" :key="template.id" class="my-templates__item">
              <div class="my-templates__main">
                <div class="my-templates__meta">
                  <strong>{{ template.name }}</strong>
                  <code class="my-templates__slug">{{ template.slug }}</code>
                  <span class="my-templates__muted">v{{ template.version }}</span>
                  <el-tag size="small" :type="reviewTagType(template.reviewStatus)">
                    {{ reviewLabels[template.reviewStatus] ?? template.reviewStatus }}
                  </el-tag>
                  <span v-if="!template.enabled" class="my-templates__muted">（已下架）</span>
                </div>
                <p v-if="template.reviewStatus === 'rejected' && template.reviewComment" class="my-templates__comment">
                  驳回意见：{{ template.reviewComment }}
                </p>
              </div>
              <el-button
                v-if="template.reviewStatus === 'rejected' || template.reviewStatus === 'pending'"
                size="small"
                @click="editMyTemplate(template)"
              >重新编辑</el-button>
            </li>
          </ul>
          <TablePager
            v-if="myTemplatesTotal > 0"
            :total="myTemplatesTotal"
            :page="myTemplatesPage"
            :size="myTemplatesPageSize"
            :page-sizes="[10, 20, 40]"
            :disabled="isLoading('my-page')"
            @change="handleMyTemplatesPageChange"
          />
        </div>

        <div v-if="templateLoading" class="tools__hint">加载中…</div>
        <template v-else>
          <div v-if="!templates.length" class="tools__hint">暂无上架模板</div>
          <div v-else class="tools__grid">
            <article v-for="template in templates" :key="template.id" class="template-card">
              <header class="server-card__head">
                <div>
                  <h2 class="template-card__name">{{ template.name }}</h2>
                  <span class="server-card__slug">{{ template.slug }}</span>
                </div>
                <div class="server-card__tags">
                  <el-tag size="small" type="info">{{ template.category }}</el-tag>
                  <el-tag size="small">v{{ template.version }}</el-tag>
                  <el-tag v-if="!template.enabled" size="small" type="warning">已下架</el-tag>
                </div>
              </header>
              <p class="tool-card__desc">{{ template.summary || '暂无简介' }}</p>
              <p class="tool-card__meta">
                安装 {{ template.installCount }} 次 · 评分
                {{ template.ratingAvg.toFixed(1) }}（{{ template.ratingCount }} 人）
              </p>
              <p v-if="template.installed" class="tool-card__meta">
                已安装 v{{ template.installedVersion || '—' }}
                <span v-if="template.upgradeAvailable"> · 有新版本可升级</span>
              </p>
              <div class="template-card__stars">
                <span class="tool-card__meta">我的评分</span>
                <button
                  v-for="star in 5"
                  :key="star"
                  type="button"
                  class="template-card__star"
                  :class="{ 'template-card__star--active': (template.myScore ?? 0) >= star }"
                  :disabled="isRowPending(template.id)"
                  @click="run('rate', () => rateTemplate(template, star), template.id)"
                >
                  ★
                </button>
              </div>
              <footer class="server-card__actions">
                <template v-if="authStore.isAdmin">
                  <el-button
                    v-if="!template.installed"
                    size="small"
                    type="primary"
                    :loading="isLoading('open-install', template.id)"
                    :disabled="isRowPending(template.id)"
                    @click="run('open-install', () => openInstall(template), template.id)"
                  >
                    安装
                  </el-button>
                  <template v-else>
                    <el-button
                      size="small"
                      type="primary"
                      :loading="isLoading('upgrade', template.id)"
                      :disabled="!template.upgradeAvailable || isRowPending(template.id)"
                      @click="run('upgrade', () => upgradeTemplate(template), template.id)"
                    >
                      升级
                    </el-button>
                    <el-button
                      size="small"
                      type="danger"
                      plain
                      :loading="isLoading('uninstall', template.id)"
                      :disabled="isRowPending(template.id)"
                      @click="run('uninstall', () => uninstallTemplate(template), template.id)"
                    >
                      卸载
                    </el-button>
                  </template>
                </template>
                <span v-else class="tool-card__meta">
                  {{ template.installed ? '已安装' : '管理员可安装' }}
                </span>
              </footer>
            </article>
          </div>

          <div class="template-market__ranking">
            <h2 class="template-market__title">使用排行</h2>
            <div v-if="!ranking.length" class="tools__hint">暂无排行数据</div>
            <ol v-else class="ranking">
              <li v-for="(item, index) in ranking" :key="item.templateId" class="ranking__item">
                <span class="ranking__index">{{ index + 1 }}</span>
                <span class="ranking__name">{{ item.name }}</span>
                <span class="ranking__slug">{{ item.slug }}</span>
                <span class="ranking__meta">
                  调用 {{ item.callCount }} · 安装 {{ item.installCount }} ·
                  {{ item.ratingAvg.toFixed(1) }} 分
                </span>
              </li>
            </ol>
          </div>
        </template>
      </section>

      <section v-else-if="tab === 'market'" class="tools__grid">
        <div v-if="!tools.length" class="tools__hint">
          暂无工具{{ authStore.isAdmin ? '，请先在「MCP 服务」中同步工具' : '，请联系管理员开通' }}
        </div>
        <article
          v-for="tool in tools"
          :key="tool.name"
          class="tool-card"
          :class="{ 'tool-card--disabled': !tool.authorized }"
        >
          <header class="tool-card__head">
            <h2 class="tool-card__name">{{ tool.name }}</h2>
            <el-tag v-if="!tool.authorized" size="small" type="warning">未授权</el-tag>
            <el-tag v-else size="small" :type="healthType(tool.healthStatus)">
              {{ healthLabels[tool.healthStatus] }}
            </el-tag>
          </header>
          <p class="tool-card__desc">{{ tool.description || '暂无描述' }}</p>
          <p class="tool-card__meta">来源：{{ tool.serverName }}</p>

          <div class="tool-card__params">
            <button type="button" class="tool-card__toggle" @click="toggleParams(tool.name)">
              {{ expandedParams[tool.name] ? '收起参数' : `查看参数（${paramRows(tool).length}）` }}
            </button>
            <table v-if="expandedParams[tool.name]" class="param-table">
              <thead>
                <tr>
                  <th>参数</th>
                  <th>类型</th>
                  <th>必填</th>
                  <th>说明</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="!paramRows(tool).length">
                  <td colspan="4" class="text-muted">该工具无参数</td>
                </tr>
                <tr v-for="row in paramRows(tool)" :key="row.name">
                  <td><code>{{ row.name }}</code></td>
                  <td>{{ row.type }}</td>
                  <td>{{ row.required ? '是' : '否' }}</td>
                  <td>{{ row.description || '—' }}</td>
                </tr>
              </tbody>
            </table>
          </div>

          <footer class="tool-card__actions">
            <template v-if="tool.authorized">
              <el-button v-if="authStore.isAdmin" size="small" type="primary" @click="openTrial(tool)">
                试用
              </el-button>
              <span v-else class="tool-card__meta">已授权</span>
            </template>
            <template v-else-if="myRequestOf(tool)?.status === 'pending'">
              <el-tag size="small" type="info">审批中</el-tag>
            </template>
            <template v-else-if="myRequestOf(tool)?.status === 'rejected'">
              <el-tooltip :content="myRequestOf(tool)?.rejectReason || '已驳回'" placement="top">
                <el-tag size="small" type="danger">已驳回</el-tag>
              </el-tooltip>
              <el-button size="small" @click="openRequest(tool)">重新申请</el-button>
            </template>
            <el-button v-else size="small" type="primary" @click="openRequest(tool)">申请权限</el-button>
          </footer>
        </article>
      </section>

      <section v-else class="permissions">
        <PermissionRequestReviewPanel
          ref="permReviewPanel"
          class="permissions__review"
          @decided="onRequestDecided"
        />

        <div class="permissions__bar">
          <el-select v-model="subjectType" class="tools__select" @change="onSubjectTypeChange">
            <el-option label="角色" value="role" />
            <el-option label="用户" value="user" />
          </el-select>
          <el-select v-if="subjectType === 'role'" v-model="roleCode" class="tools__select">
            <el-option label="管理员（admin）" value="admin" />
            <el-option label="普通用户（user）" value="user" />
          </el-select>
          <el-select
            v-else
            v-model="userSubjectId"
            class="permissions__subject"
            filterable
            remote
            clearable
            :remote-method="searchUsers"
            :loading="userSearching"
            :disabled="isLoading('load-perm')"
            placeholder="输入用户名/昵称前缀搜索"
            @change="run('load-perm', loadPermissions)"
          >
            <el-option
              v-for="user in userOptions"
              :key="user.id"
              :label="`${user.nickname || user.username}（${user.username}）`"
              :value="user.id"
            />
          </el-select>
          <el-button
            v-if="subjectType === 'role'"
            :loading="isLoading('load-perm')"
            @click="run('load-perm', loadPermissions)"
          >加载授权</el-button>
          <el-button type="primary" :loading="permSaving" @click="savePermissions">保存</el-button>
        </div>

        <div v-if="!permLoaded" class="tools__hint">
          选择角色或搜索用户后{{ subjectType === 'role' ? '点击「加载授权」' : '自动加载' }}当前配置
        </div>
        <template v-else>
          <div class="permissions__filter">
            <el-input
              v-model="toolFilter"
              class="permissions__filter-input"
              placeholder="按工具名过滤（如 weather）"
              clearable
            />
          </div>
          <div class="permissions__matrix">
            <div v-for="{ server, tools: visibleTools } in filteredServers" :key="server.id" class="permissions__server">
              <header class="permissions__server-head">
                <button type="button" class="permissions__toggle" @click="toggleServer(server.id)">
                  {{ isServerCollapsed(server.id) ? '▸' : '▾' }} {{ server.name }}（{{ server.slug }}）
                </button>
                <span class="permissions__tool-count">{{ server.tools.length }} 个工具</span>
                <el-checkbox v-model="permState[permKey(server.id, '*')]">
                  全部工具（*）
                </el-checkbox>
              </header>
              <div v-show="!isServerCollapsed(server.id)" class="permissions__tools">
                <el-checkbox
                  v-for="tool in visibleTools"
                  :key="tool.name"
                  v-model="permState[permKey(server.id, tool.name)]"
                >
                  {{ tool.name }}
                </el-checkbox>
                <span v-if="toolFilter.trim() && !visibleTools.length" class="tools__hint">
                  无匹配工具
                </span>
              </div>
            </div>
          </div>
        </template>
      </section>
    </template>

    <div v-if="showForm" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">{{ editingId ? '编辑 MCP 服务' : '注册 MCP 服务' }}</h2>
        <label class="field">
          <span class="field__label">名称</span>
          <el-input v-model="form.name" maxlength="64" placeholder="例如：天气服务" :disabled="saving" />
        </label>
        <label class="field">
          <span class="field__label">slug（工具名前缀）</span>
          <el-input v-model="form.slug" maxlength="32" placeholder="例如：weather" :disabled="saving" />
        </label>
        <label class="field">
          <span class="field__label">传输方式</span>
          <el-select v-model="form.transport" class="tools__select" :disabled="saving">
            <el-option label="stdio（本地进程）" value="stdio" />
            <el-option label="http（远程服务）" value="http" />
          </el-select>
        </label>
        <template v-if="form.transport === 'stdio'">
          <label class="field">
            <span class="field__label">启动命令</span>
            <el-input v-model="form.command" placeholder="例如：python" :disabled="saving" />
          </label>
          <label class="field">
            <span class="field__label">启动参数（空格分隔）</span>
            <el-input v-model="form.argsText" placeholder="-m mcp_servers.weather" :disabled="saving" />
          </label>
          <label class="field">
            <span class="field__label">环境变量（每行 KEY=VALUE）</span>
            <el-input v-model="form.envText" type="textarea" :rows="3" placeholder="WEATHER_KEY=******" :disabled="saving" />
          </label>
        </template>
        <template v-else>
          <label class="field">
            <span class="field__label">服务地址</span>
            <el-input v-model="form.url" placeholder="http://127.0.0.1:18080/mcp" :disabled="saving" />
          </label>
          <label class="field">
            <span class="field__label">请求头（每行 KEY=VALUE）</span>
            <el-input v-model="form.headersText" type="textarea" :rows="3" placeholder="Authorization=****" :disabled="saving" />
          </label>
        </template>
        <label class="field">
          <span class="field__label">超时（毫秒，1000-60000）</span>
          <el-input-number v-model="form.timeoutMs" controls-position="right" :disabled="saving" />
        </label>
        <el-checkbox v-model="form.enabled" :disabled="saving">启用该服务</el-checkbox>
        <p class="text-muted tools__tip">敏感值编辑时显示为 ****，保持不变即可沿用原值。</p>
        <div class="modal__actions">
          <el-button :disabled="saving" @click="showForm = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="submitForm">保存</el-button>
        </div>
      </div>
    </div>

    <div v-if="trialTool" class="modal-mask">
      <div class="modal modal--wide">
        <h2 class="modal__title">试用 {{ trialTool.name }}</h2>
        <p class="text-secondary">{{ trialTool.description || '暂无描述' }}</p>
        <div v-if="trialFields.length" class="trial__mode">
          <el-radio-group v-model="trialMode" size="small" :disabled="trialing" @change="onTrialModeChange">
            <el-radio-button value="form">表单</el-radio-button>
            <el-radio-button value="json">JSON</el-radio-button>
          </el-radio-group>
        </div>
        <div v-if="trialMode === 'form' && trialFields.length" class="trial__fields">
          <label v-for="field in trialFields" :key="field.name" class="field">
            <span class="field__label trial__label">
              <span>{{ field.name }}<em v-if="field.required" class="trial__required">*</em></span>
              <el-tag size="small" type="info">{{ field.type }}</el-tag>
            </span>
            <el-input
              v-if="field.kind === 'text'"
              v-model="trialStrings[field.name]"
              :placeholder="field.description || `请输入 ${field.name}`"
              clearable
              :disabled="trialing"
            />
            <el-input-number
              v-else-if="field.kind === 'number'"
              v-model="trialNumbers[field.name]"
              controls-position="right"
              :placeholder="field.description || `请输入 ${field.name}`"
              class="trial__number"
              :disabled="trialing"
            />
            <el-switch v-else-if="field.kind === 'boolean'" v-model="trialBooleans[field.name]" :disabled="trialing" />
            <el-input
              v-else
              v-model="trialJsons[field.name]"
              type="textarea"
              :rows="3"
              :placeholder="`填写 JSON（${field.type} 类型）`"
              :disabled="trialing"
            />
          </label>
        </div>
        <label v-else class="field">
          <span class="field__label">参数（JSON）</span>
          <el-input v-model="trialJson" type="textarea" :rows="6" :disabled="trialing" />
        </label>
        <div v-if="trialView" class="trial__result">
          <div class="trial__meta">
            <el-tag :type="trialView.ok ? 'success' : 'danger'" size="small">
              {{ trialView.ok ? '调用成功' : '调用失败' }}
            </el-tag>
            <span class="text-secondary">耗时 {{ trialView.durationMs }}ms</span>
            <el-tag v-if="trialView.truncated" type="warning" size="small">结果过长已截断</el-tag>
            <span class="trial__spacer" />
            <el-button size="small" @click="copyTrialText">复制结果</el-button>
            <el-button size="small" text type="primary" @click="trialShowRaw = !trialShowRaw">
              {{ trialShowRaw ? '收起原始 JSON' : '原始 JSON' }}
            </el-button>
          </div>
          <pre class="tools__result">{{ trialView.text }}</pre>
          <pre v-if="trialShowRaw" class="tools__result trial__raw">{{ trialView.raw }}</pre>
        </div>
        <div class="modal__actions">
          <el-button :disabled="trialing" @click="trialTool = null">关闭</el-button>
          <el-button type="primary" :loading="trialing" @click="submitTrial">调用</el-button>
        </div>
      </div>
    </div>

    <div v-if="installTarget" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">安装 {{ installTarget.name }}</h2>
        <p class="text-secondary">{{ installTarget.summary || '暂无简介' }}</p>
        <label class="field">
          <span class="field__label">服务名称</span>
          <el-input v-model="installForm.name" maxlength="64" :disabled="isLoading('install-submit') || installSaving" />
        </label>
        <label class="field">
          <span class="field__label">slug（工具名前缀）</span>
          <el-input v-model="installForm.slug" maxlength="32" :disabled="isLoading('install-submit') || installSaving" />
        </label>
        <label v-for="param in installTarget.params" :key="param.key" class="field">
          <span class="field__label">
            {{ param.label || param.key }}{{ param.required ? '（必填）' : '' }} ·
            {{ param.target === 'header' ? '请求头' : '环境变量' }}
          </span>
          <el-input
            v-model="installForm.values[param.key]"
            :type="param.secret ? 'password' : 'text'"
            :show-password="param.secret"
            :disabled="isLoading('install-submit') || installSaving"
          />
        </label>
        <el-checkbox v-model="installForm.enabled" :disabled="isLoading('install-submit') || installSaving">安装后启用</el-checkbox>
        <p class="text-muted tools__tip">
          安装后会自动探活并同步工具，密钥仅保存在服务配置中。
        </p>
        <div class="modal__actions">
          <el-button :disabled="isLoading('install-submit') || installSaving" @click="installTarget = null">取消</el-button>
          <el-button
            type="primary"
            :loading="isLoading('install-submit') || installSaving"
            @click="run('install-submit', submitInstall)"
          >安装</el-button>
        </div>
      </div>
    </div>

    <PermissionRequestDialog
      v-model="requestDialog.visible"
      :server-id="requestDialog.serverId"
      :server-name="requestDialog.serverName"
      :tool-name="requestDialog.toolName"
      @submitted="onRequestSubmitted"
    />

    <TemplateSubmitDialog
      v-model="submitDialog.visible"
      :editing-template="editingTemplate"
      @submitted="onTemplateSubmitted"
    />
  </div>
</template>

<style scoped>
.tools {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.tools__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
}

.tools__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.tools__tabs {
  display: flex;
  gap: var(--ah-space-2);
  border-bottom: 1px solid var(--ah-color-border);
}

.tools__tab {
  padding: var(--ah-space-2) var(--ah-space-3);
  border: none;
  border-bottom: 2px solid transparent;
  background: transparent;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
}

.tools__tab--active {
  color: var(--ah-color-brand);
  border-bottom-color: var(--ah-color-brand);
  font-weight: 600;
}

.tools__hint {
  padding: var(--ah-space-8);
  text-align: center;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.tools__list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.server-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.server-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.server-card__name {
  font-size: 16px;
  font-weight: 600;
}

.server-card__slug {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.server-card__tags {
  display: flex;
  gap: var(--ah-space-1);
}

.server-card__meta {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  word-break: break-all;
}

.server-card__tools {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-1);
}

.server-card__actions {
  display: flex;
  gap: var(--ah-space-2);
  padding-top: var(--ah-space-2);
  border-top: 1px solid var(--ah-color-border);
}

.tools__grid {
  display: grid;
  /* auto-fit 而非 auto-fill：工具数量少时让卡片撑满整行，避免列宽被空轨道压缩 */
  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
  gap: var(--ah-space-3);
}

/* ---------- 服务市场 ---------- */
.template-market {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.template-market__bar {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.template-market__search {
  max-width: 320px;
}

.template-market__review {
  margin-bottom: var(--ah-space-2);
}

.my-templates {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  margin-bottom: var(--ah-space-2);
  padding: var(--ah-space-4);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  background: var(--ah-color-card);
}

.my-templates__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.my-templates__title {
  font-size: 15px;
  font-weight: 600;
}

.my-templates__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
}

.my-templates__item {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  padding: 10px 12px;
  border: 1px solid var(--ah-color-border);
  border-radius: 8px;
}

.my-templates__main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.my-templates__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
}

.my-templates__muted {
  color: var(--ah-color-text-secondary);
  font-size: 12px;
}

.my-templates__slug {
  background: var(--ah-color-card-muted);
  border-radius: 4px;
  padding: 1px 6px;
  font-size: 12px;
}

.my-templates__comment {
  margin: 0;
  color: var(--el-color-danger);
  font-size: 12px;
  word-break: break-all;
}

.template-market__title {
  font-size: 16px;
  font-weight: 600;
}

.template-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.template-card__name {
  font-size: 15px;
  font-weight: 600;
}

.template-card__stars {
  display: flex;
  align-items: center;
  gap: 2px;
}

.template-card__star {
  padding: 0 2px;
  font-size: 18px;
  line-height: 1;
  color: var(--ah-color-border-strong);
  background: transparent;
  border: none;
  cursor: pointer;
}

.template-card__star--active {
  color: #f5a623;
}

.template-market__ranking {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.ranking {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  margin: 0;
  padding: 0;
  list-style: none;
}

.ranking__item {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  padding: var(--ah-space-1) 0;
  border-bottom: 1px solid var(--ah-color-border);
  font-size: var(--ah-font-size-sm);
}

.ranking__index {
  width: 20px;
  color: var(--ah-color-brand);
  font-weight: 600;
  text-align: center;
}

.ranking__name {
  font-weight: 600;
}

.ranking__slug {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.ranking__meta {
  margin-left: auto;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.tool-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  min-width: 0;
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  transition:
    border-color var(--ah-duration) var(--ah-ease),
    box-shadow var(--ah-duration) var(--ah-ease),
    transform var(--ah-duration) var(--ah-ease);
}

.tool-card:hover {
  border-color: var(--ah-color-border-strong);
  box-shadow: var(--ah-shadow-md);
  transform: translateY(-1px);
}

.tool-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  min-width: 0;
}

.tool-card__name {
  min-width: 0;
  font-size: 15px;
  font-weight: 600;
  word-break: break-all;
}

.tool-card__desc {
  min-height: 40px;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  overflow: hidden;
}

.tool-card__meta {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.tool-card__actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: var(--ah-space-2);
  margin-top: auto;
  padding-top: var(--ah-space-2);
  border-top: 1px solid var(--ah-color-border);
}

.tool-card__actions .el-button {
  min-width: 72px;
}

/* T-07：未授权工具置灰 + 参数结构表 */
.tool-card--disabled {
  background: var(--ah-color-card-muted);
  opacity: 0.7;
}

.tool-card--disabled:hover {
  transform: none;
  box-shadow: none;
  border-color: var(--ah-color-border);
}

.tool-card__params {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  margin-top: auto;
}

.tool-card__toggle {
  align-self: flex-start;
  padding: 2px 0;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
  background: transparent;
  border: none;
  border-radius: var(--ah-radius-xs);
  cursor: pointer;
  transition: color var(--ah-duration-fast) var(--ah-ease);
}

.tool-card__toggle:hover {
  color: var(--ah-color-brand-hover);
  text-decoration: underline;
  text-underline-offset: 2px;
}

.param-table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--ah-font-size-xs);
}

.param-table th,
.param-table td {
  padding: 4px 6px;
  text-align: left;
  border-bottom: 1px solid var(--ah-color-border);
  word-break: break-all;
}

.param-table th {
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.param-table code {
  font-family: var(--ah-font-mono);
}

.permissions {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.permissions__bar {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.permissions__subject {
  max-width: 320px;
}

.permissions__matrix {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.permissions__server {
  padding: var(--ah-space-3);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.permissions__server-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  font-weight: 600;
  margin-bottom: var(--ah-space-2);
}

.permissions__tools {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
}

.permissions__review {
  margin-bottom: var(--ah-space-1);
}

.permissions__filter {
  display: flex;
}

.permissions__filter-input {
  max-width: 280px;
}

.permissions__toggle {
  border: none;
  background: none;
  padding: 0;
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
  cursor: pointer;
}

.permissions__toggle:hover {
  color: var(--el-color-primary);
}

.permissions__tool-count {
  margin-left: auto;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-xs);
}

.tools__select {
  width: 180px;
}

.tools__tip {
  font-size: var(--ah-font-size-xs);
}

.tools__result {
  max-height: 240px;
  overflow: auto;
  padding: var(--ah-space-2);
  background: var(--ah-color-bg);
  border-radius: var(--ah-radius-sm);
  font-size: var(--ah-font-size-xs);
  white-space: pre-wrap;
  word-break: break-all;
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

.modal__actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-2);
}

.modal--wide {
  width: min(680px, calc(100vw - 32px));
}

.trial__mode {
  display: flex;
  justify-content: flex-end;
}

.trial__fields {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.trial__label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-1);
}

.trial__required {
  color: var(--el-color-danger, #f56c6c);
  font-style: normal;
  margin-left: 2px;
}

.trial__number {
  /* 宽度由全局 .field .el-input-number 统一为 100% */
  flex: 1;
}

.trial__result {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.trial__meta {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.trial__spacer {
  flex: 1;
}

.trial__raw {
  border-top: 1px dashed var(--ah-color-border);
}
</style>
