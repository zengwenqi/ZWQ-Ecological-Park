<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import {
  createPrompt,
  createPromptVersion,
  deletePromptVersion,
  getPrompt,
  listPrompts,
  publishPromptVersion,
  restorePromptVersion,
  rollbackPrompt,
} from '@/api/modules/admin'
import type {
  PromptDetail,
  PromptSummary,
  PromptVersion,
  PromptVersionStatus,
} from '@/types/admin'
import { formatDateTime } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'

const { run, isLoading, isRowPending } = useActionLoading('prompt-admin')

const statusLabels: Record<PromptVersionStatus, string> = {
  draft: '草稿',
  active: '生效中',
  archived: '已归档',
}

function statusType(status: PromptVersionStatus): 'success' | 'warning' | 'info' {
  if (status === 'active') return 'success'
  if (status === 'draft') return 'warning'
  return 'info'
}

/** 各 Prompt 键的用途说明，帮助新人理解每个模板影响哪里 */
const promptDescriptions: Record<string, string> = {
  'rag.answer': '知识库深度问答使用的系统提示词（走检索路径时生效）',
  'chat.system': '普通对话使用的系统提示词（不走知识库时生效）',
}

function promptDescription(item: PromptSummary): string {
  return item.description?.trim() || promptDescriptions[item.key] || '系统内部模板'
}

const prompts = ref<PromptSummary[]>([])
const promptsLoading = ref(false)
const promptsError = ref('')
const selectedKey = ref('')
const detail = ref<PromptDetail | null>(null)
const detailLoading = ref(false)
const detailError = ref('')

/** 版本按新到旧排列，草稿置顶，方便一眼看到最近改动 */
const versions = computed(() =>
  [...(detail.value?.versions ?? [])].sort((a, b) => {
    if (a.status === 'draft' && b.status !== 'draft') return -1
    if (b.status === 'draft' && a.status !== 'draft') return 1
    return b.version - a.version
  }),
)
/** 草稿不占用版本号，发布后才显示 vN */
function versionLabel(version: PromptVersion): string {
  return version.status === 'draft' ? '草稿' : `v${version.version}`
}
const currentPrompt = computed(() =>
  prompts.value.find((item) => item.key === selectedKey.value),
)
const activeVersion = computed(() => versions.value.find((item) => item.status === 'active'))
/** 每个模板只保留一份草稿，再次保存会覆盖它，避免版本号出现空洞 */
const draftVersion = computed(() => versions.value.find((item) => item.status === 'draft'))

/** 当前生效版本内容默认折叠，避免长提示词把页面撑高 */
const activeExpanded = ref(false)

/** 行内展开查看某个版本的完整内容 */
const expandedVersionId = ref('')

function toggleVersionContent(version: PromptVersion): void {
  expandedVersionId.value = expandedVersionId.value === version.id ? '' : version.id
}

/** 内容指纹做缩写展示，悬浮可看完整值 */
function shortHash(hash: string): string {
  return hash.length > 8 ? `${hash.slice(0, 8)}…` : hash
}

async function loadDetail(key: string): Promise<void> {
  detailLoading.value = true
  detailError.value = ''
  try {
    detail.value = await getPrompt(key)
  } catch (error) {
    detail.value = null
    detailError.value = apiErrorMessage(error, '版本列表加载失败')
  } finally {
    detailLoading.value = false
  }
}

async function loadPrompts(selectKey?: string): Promise<void> {
  promptsLoading.value = true
  promptsError.value = ''
  try {
    const result = await listPrompts()
    prompts.value = result.items
    if (selectKey && result.items.some((item) => item.key === selectKey)) {
      selectedKey.value = selectKey
    } else if (!result.items.some((item) => item.key === selectedKey.value)) {
      selectedKey.value = result.items[0]?.key ?? ''
    }
    if (selectedKey.value) {
      await loadDetail(selectedKey.value)
    } else {
      detail.value = null
    }
  } catch (error) {
    promptsError.value = apiErrorMessage(error, 'Prompt 列表加载失败')
  } finally {
    promptsLoading.value = false
  }
}

function selectPrompt(key: string): void {
  if (selectedKey.value === key) {
    return
  }
  selectedKey.value = key
  activeExpanded.value = false
  void loadDetail(key)
}

/* ---------- 新建模板键 ---------- */

const showTemplateForm = ref(false)
const templateSaving = ref(false)
const templateForm = reactive({
  key: '',
  name: '',
  description: '',
  content: '',
  variablesText: '',
  changeNote: '',
})

const formPlaceholders = computed(() => extractPlaceholders(templateForm.content))
const formDeclared = computed(() => {
  try {
    return Object.keys(parseVariables(templateForm.variablesText) ?? {})
  } catch {
    return []
  }
})
const formMissing = computed(() =>
  formPlaceholders.value.filter((name) => !formDeclared.value.includes(name)),
)
const formExtra = computed(() =>
  formDeclared.value.filter((name) => !formPlaceholders.value.includes(name)),
)

function openTemplateForm(): void {
  templateForm.key = ''
  templateForm.name = ''
  templateForm.description = ''
  templateForm.content = ''
  templateForm.variablesText = ''
  templateForm.changeNote = ''
  showTemplateForm.value = true
}

async function submitTemplate(): Promise<void> {
  const key = templateForm.key.trim()
  if (!key) {
    ElMessage.warning('请填写模板键')
    return
  }
  if (!/^[a-z][a-z0-9._-]{2,63}$/.test(key)) {
    ElMessage.warning('模板键需以小写字母开头，仅含小写字母、数字、点、下划线或短横线')
    return
  }
  if (!templateForm.content.trim()) {
    ElMessage.warning('首版内容不能为空')
    return
  }
  const parseError = variablesParseError(templateForm.variablesText)
  if (parseError) {
    ElMessage.warning(`变量定义格式有误：${parseError}`)
    return
  }
  if (formMissing.value.length) {
    ElMessage.warning(
      `模板中的变量 ${formatPlaceholders(formMissing.value)} 还没有定义，可点「从模板自动提取」`,
    )
    return
  }
  templateSaving.value = true
  try {
    await createPrompt({
      key,
      name: templateForm.name.trim() || undefined,
      description: templateForm.description.trim() || undefined,
      content: templateForm.content,
      variables: parseVariables(templateForm.variablesText),
      changeNote: templateForm.changeNote.trim() || undefined,
    })
    ElMessage.success('模板已创建，已生成草稿，发布后才会生效')
    showTemplateForm.value = false
    await loadPrompts(key)
  } catch (error) {
    showApiError(error, '创建模板失败')
  } finally {
    templateSaving.value = false
  }
}

/* ---------- 删除版本 ---------- */

/** 删除草稿/归档版本；最后一个版本会连带移除整个模板 */
async function removeVersion(version: PromptVersion): Promise<void> {
  const isLast = versions.value.length <= 1
  const label = versionLabel(version)
  const message = isLast
    ? `${label} 是「${currentPrompt.value?.name ?? selectedKey.value}」的最后一个版本，删除后整个模板也会消失，确定继续？`
    : `确定删除 ${label}（${statusLabels[version.status]}）？删除后不可恢复。`
  try {
    await ElMessageBox.confirm(message, '删除版本', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await deletePromptVersion(selectedKey.value, version.version)
    ElMessage.success('版本已删除')
    await loadPrompts(selectedKey.value)
  } catch (error) {
    showApiError(error, '删除版本失败')
  }
}

/* ---------- 变量解析与一致性校验 ---------- */

const PLACEHOLDER_RE = /\{\{\s*([A-Za-z0-9_.-]+)\s*\}\}/g

/** 提取模板里出现的变量名 */
function extractPlaceholders(content: string): string[] {
  const names = new Set<string>()
  for (const match of content.matchAll(PLACEHOLDER_RE)) {
    names.add(match[1])
  }
  return [...names]
}

/** 归一化数组形式的变量声明（variable_schema / 纯数组） */
function normalizeSchemaArray(items: unknown[]): Record<string, unknown> {
  const result: Record<string, unknown> = {}
  for (const item of items) {
    if (!item || typeof item !== 'object') {
      continue
    }
    const meta = item as Record<string, unknown>
    const name = String(meta.key ?? meta.name ?? '').replace(/[{}]/g, '').trim()
    if (!name) {
      continue
    }
    const definition: Record<string, unknown> = {
      type: meta.type ?? 'string',
      required: meta.required ?? false,
    }
    const desc = meta.desc ?? meta.description
    if (desc) {
      definition.description = desc
    }
    result[name] = definition
  }
  return result
}

/** 支持标准对象、variable_schema 数组、键带花括号三种写法 */
function parseVariables(text: string): Record<string, unknown> | undefined {
  const trimmed = text.trim()
  if (!trimmed) {
    return undefined
  }
  const parsed: unknown = JSON.parse(trimmed)
  if (Array.isArray(parsed)) {
    return normalizeSchemaArray(parsed)
  }
  if (typeof parsed !== 'object' || parsed === null) {
    throw new Error('变量定义需为 JSON 对象或数组')
  }
  const record = parsed as Record<string, unknown>
  if (Array.isArray(record.variable_schema)) {
    return normalizeSchemaArray(record.variable_schema)
  }
  const result: Record<string, unknown> = {}
  for (const [name, value] of Object.entries(record)) {
    result[name.replace(/[{}]/g, '').trim()] = value
  }
  return result
}

function variablesParseError(text: string): string {
  if (!text.trim()) {
    return ''
  }
  try {
    parseVariables(text)
    return ''
  } catch (error) {
    return error instanceof Error ? error.message : '变量定义不是合法 JSON'
  }
}

/** 格式化变量名用于展示，避免模板里出现字面量花括号 */
function formatPlaceholders(names: string[]): string {
  return names.length ? names.map((name) => `{{${name}}}`).join('、') : '无'
}

/** 按模板内容一键生成变量定义，保留已填写的定义 */
function fillVariablesFromContent(content: string, target: { variablesText: string }): void {
  const names = extractPlaceholders(content)
  if (!names.length) {
    ElMessage.warning('模板内容中未发现 {{变量}} 占位符')
    return
  }
  let existing: Record<string, unknown> = {}
  try {
    existing = parseVariables(target.variablesText) ?? {}
  } catch {
    existing = {}
  }
  const next: Record<string, unknown> = {}
  for (const name of names) {
    next[name] = existing[name] ?? { type: 'string', required: false }
  }
  target.variablesText = JSON.stringify(next, null, 2)
  ElMessage.success(`已按模板生成 ${names.length} 个变量定义`)
}

/* ---------- 新建版本 ---------- */

const showVersionForm = ref(false)
const versionSaving = ref(false)
const versionForm = reactive({
  content: '',
  variablesText: '',
  changeNote: '',
})

const templatePlaceholders = computed(() => extractPlaceholders(versionForm.content))
const templateDeclared = computed(() => {
  try {
    return Object.keys(parseVariables(versionForm.variablesText) ?? {})
  } catch {
    return []
  }
})
const templateMissing = computed(() =>
  templatePlaceholders.value.filter((name) => !templateDeclared.value.includes(name)),
)
const templateExtra = computed(() =>
  templateDeclared.value.filter((name) => !templatePlaceholders.value.includes(name)),
)
const templateVariablesError = computed(() => variablesParseError(versionForm.variablesText))

/** 打开版本表单：优先基于传入版本，其次回填当前草稿，最后留空 */
function openVersionForm(base?: PromptVersion): void {
  const source = base ?? draftVersion.value
  versionForm.content = source?.content ?? ''
  versionForm.variablesText = source?.variables
    ? JSON.stringify(source.variables, null, 2)
    : ''
  versionForm.changeNote = source
    ? source.changeNote || (source.status === 'draft' ? '更新草稿' : `基于 v${source.version} 调整`)
    : ''
  showVersionForm.value = true
}

/** 一键把当前生效版本的内容复制进输入框 */
function copyFromActive(): void {
  const active = activeVersion.value
  if (!active) {
    return
  }
  versionForm.content = active.content
  versionForm.variablesText = active.variables
    ? JSON.stringify(active.variables, null, 2)
    : ''
  ElMessage.success(`已复制 v${active.version} 的内容，可在此基础上修改`)
}

async function submitVersion(): Promise<void> {
  if (!selectedKey.value) {
    return
  }
  if (!versionForm.content.trim()) {
    ElMessage.warning('Prompt 内容不能为空')
    return
  }
  if (templateVariablesError.value) {
    ElMessage.warning(`变量定义格式有误：${templateVariablesError.value}`)
    return
  }
  if (templateMissing.value.length) {
    ElMessage.warning(
      `模板中的变量 ${formatPlaceholders(templateMissing.value)} 还没有定义，可点「从模板自动提取」`,
    )
    return
  }
  let variables: Record<string, unknown> | undefined
  try {
    variables = parseVariables(versionForm.variablesText)
  } catch (error) {
    ElMessage.warning(error instanceof Error ? error.message : '变量定义需为合法 JSON')
    return
  }
  versionSaving.value = true
  try {
    await createPromptVersion(selectedKey.value, {
      content: versionForm.content,
      variables,
      changeNote: versionForm.changeNote.trim() || undefined,
    })
    ElMessage.success('草稿已保存，发布时会分配正式版本号')
    showVersionForm.value = false
    await loadPrompts(selectedKey.value)
  } catch (error) {
    showApiError(error, '创建失败')
  } finally {
    versionSaving.value = false
  }
}

/* ---------- 发布 / 回滚 ---------- */

async function publish(version: PromptVersion): Promise<void> {
  if (!selectedKey.value) {
    return
  }
  try {
    await ElMessageBox.confirm(
      version.status === 'draft'
        ? '确认发布当前草稿？发布时才会分配正式版本号，当前生效版本将被归档。'
        : `确认发布版本 v${version.version}？当前生效版本将被归档。`,
      '发布版本',
      { type: 'warning', confirmButtonText: '发布', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    const result = await publishPromptVersion(selectedKey.value, version.version)
    ElMessage.success(`已发布 v${result.activeVersion}`)
    await loadPrompts(selectedKey.value)
  } catch (error) {
    showApiError(error, '发布失败')
  }
}

const showRollback = ref(false)
const rollbackTarget = ref(0)
const rollbackSaving = ref(false)

/** 最近一次回滚，用于在页面上给出「撤销回滚」入口 */
const lastRollback = ref<{ key: string; from: number | null; to: number } | null>(null)

/** 只有发布过的版本才能作为回滚目标，草稿不参与 */
const rollbackOptions = computed(() =>
  versions.value.filter((item) => item.status === 'archived'),
)

function openRollback(): void {
  const candidate = rollbackOptions.value[0]
  rollbackTarget.value = candidate ? candidate.version : 0
  showRollback.value = true
}

async function submitRollback(): Promise<void> {
  if (!selectedKey.value) {
    return
  }
  if (!rollbackTarget.value) {
    ElMessage.warning('请选择目标版本')
    return
  }
  const key = selectedKey.value
  const from = activeVersion.value?.version ?? null
  const to = rollbackTarget.value
  rollbackSaving.value = true
  try {
    const result = await rollbackPrompt(key, to)
    ElMessage.success(`已回滚至 v${result.activeVersion}`)
    lastRollback.value = { key, from, to: result.activeVersion }
    showRollback.value = false
    await loadPrompts(key)
  } catch (error) {
    showApiError(error, '回滚失败')
  } finally {
    rollbackSaving.value = false
  }
}

/** 撤销本次回滚：回滚前的生效版本重新生效，被顶替版本还原为回滚前状态 */
async function revertRollback(): Promise<void> {
  const snapshot = lastRollback.value
  if (!snapshot || !snapshot.from) {
    return
  }
  try {
    await restorePromptVersion(snapshot.key, snapshot.from)
    ElMessage.success(`已恢复到 v${snapshot.from}，v${snapshot.to} 已还原为回滚前状态`)
    lastRollback.value = null
    await loadPrompts(snapshot.key)
  } catch (error) {
    showApiError(error, '撤销回滚失败')
  }
}

onMounted(() => {
  void loadPrompts()
})
</script>

<template>
  <div class="page prompt">
    <header class="prompt__header">
      <div>
        <h1 class="prompt__title">Prompt 管理</h1>
        <p class="text-secondary">查看版本历史，创建草稿、发布与回滚 Prompt 模板</p>
      </div>
      <div class="prompt__actions">
        <el-button @click="openTemplateForm">新建模板</el-button>
        <el-button :disabled="!selectedKey" @click="openRollback">回滚版本</el-button>
        <el-button type="primary" :disabled="!selectedKey" @click="openVersionForm()">
          {{ draftVersion ? '编辑草稿' : '新建版本' }}
        </el-button>
      </div>
    </header>

    <!-- 回滚结果可撤销，避免用户误以为状态不可逆 -->
    <div v-if="lastRollback" class="prompt__notice">
      <span class="prompt__notice-text">
        已回滚到 v{{ lastRollback.to }}，原生效版本
        {{ lastRollback.from ? `v${lastRollback.from} 已转为已归档` : '为空' }}。
        归档版本不会丢失，可再次回滚或点「重新发布」恢复。
      </span>
      <span class="prompt__notice-actions">
        <el-button
          v-if="lastRollback.from"
          size="small"
          type="primary"
          plain
          :loading="isLoading('revert')"
          :disabled="isLoading('revert')"
          @click="run('revert', revertRollback)"
        >
          撤销回滚
        </el-button>
        <el-button size="small" text @click="lastRollback = null">关闭</el-button>
      </span>
    </div>

    <!-- 新人引导：先讲清楚这是什么，再给出四步流程 -->
    <section class="prompt__guide">
      <p class="prompt__guide-desc">
        Prompt 是控制模型回答风格与规则的「系统提示词模板」。在这里修改并发布后，对话会立即使用新模板，无需改动代码。
      </p>
      <ol class="prompt__steps">
        <li class="prompt__step">
          <span class="prompt__step-index">1</span>
          <div class="prompt__step-body">
            <span class="prompt__step-name">选择模板</span>
            <span class="prompt__step-desc">在左侧选择要调整的 Prompt</span>
          </div>
        </li>
        <li class="prompt__step">
          <span class="prompt__step-index">2</span>
          <div class="prompt__step-body">
            <span class="prompt__step-name">编辑草稿</span>
            <span class="prompt__step-desc">草稿可反复修改，不影响线上对话</span>
          </div>
        </li>
        <li class="prompt__step">
          <span class="prompt__step-index">3</span>
          <div class="prompt__step-body">
            <span class="prompt__step-name">发布生效</span>
            <span class="prompt__step-desc">发布时自动分配版本号并立即生效</span>
          </div>
        </li>
        <li class="prompt__step">
          <span class="prompt__step-index">4</span>
          <div class="prompt__step-body">
            <span class="prompt__step-name">回滚兜底</span>
            <span class="prompt__step-desc">效果变差可一键回退历史版本</span>
          </div>
        </li>
      </ol>
    </section>

    <el-alert v-if="promptsError" :title="promptsError" type="error" show-icon :closable="false" />

    <div class="prompt__body">
      <aside class="prompt__list">
        <div class="prompt__list-head">
          <span>Prompt 键</span>
          <el-button
            size="small"
            text
            :loading="isLoading('refresh') || promptsLoading"
            @click="run('refresh', () => loadPrompts())"
          >
            刷新
          </el-button>
        </div>
        <div v-if="promptsLoading && !prompts.length" class="prompt__hint">加载中…</div>
        <div v-else-if="!prompts.length" class="prompt__hint">暂无 Prompt</div>
        <button
          v-for="item in prompts"
          :key="item.key"
          type="button"
          class="prompt__list-item"
          :class="{ 'prompt__list-item--active': item.key === selectedKey }"
          @click="selectPrompt(item.key)"
        >
          <span class="prompt__list-name">{{ item.name }}</span>
          <span class="prompt__list-key">{{ item.key }}</span>
          <span class="prompt__list-desc">{{ promptDescription(item) }}</span>
          <span class="prompt__list-meta">
            <span :class="{ 'prompt__list-warning': !item.activeVersion }">
              {{
                item.activeVersion
                  ? `当前生效 v${item.activeVersion}`
                  : '未发布 · 使用内置默认'
              }}
            </span>
            · {{ formatDateTime(item.updatedAt) }}
          </span>
        </button>
      </aside>

      <section class="prompt__panel">
        <template v-if="selectedKey">
          <header class="prompt__panel-head">
            <div>
              <h2 class="prompt__panel-title">{{ currentPrompt?.name || selectedKey }}</h2>
              <span class="prompt__panel-key">{{ selectedKey }}</span>
              <p class="prompt__panel-desc">
                {{ currentPrompt ? promptDescription(currentPrompt) : '' }}
              </p>
            </div>
            <span class="text-secondary">共 {{ versions.length }} 个版本</span>
          </header>

          <!-- 当前生效版本：新人最关心的「线上现在用的是什么」 -->
          <div v-if="activeVersion" class="prompt__active">
            <div class="prompt__active-head">
              <span class="prompt__active-badge">当前生效</span>
              <span class="prompt__active-version">v{{ activeVersion.version }}</span>
              <span class="prompt__active-note">
                {{ activeVersion.changeNote || '无变更说明' }}
              </span>
              <span class="prompt__active-time">
                {{ formatDateTime(activeVersion.createdAt) }} 生效
              </span>
            </div>
            <pre
              class="prompt__active-content"
              :class="{ 'prompt__active-content--expanded': activeExpanded }"
            >{{ activeVersion.content }}</pre>
            <div class="prompt__active-actions">
              <el-button
                v-if="activeVersion.content.length > 160"
                size="small"
                text
                @click="activeExpanded = !activeExpanded"
              >
                {{ activeExpanded ? '收起内容' : '展开全文' }}
              </el-button>
              <el-button size="small" @click="openVersionForm(activeVersion)">
                基于此版本修改
              </el-button>
            </div>
          </div>
          <div v-else class="prompt__active prompt__active--empty">
            该模板暂无生效版本，对话正在使用系统内置的默认提示词。
            新建并发布一个版本后，即可由这里接管。
          </div>

          <el-alert
            v-if="detailError"
            :title="detailError"
            type="error"
            show-icon
            :closable="false"
          />

          <div v-if="detailLoading" class="prompt__hint">加载中…</div>
          <div v-else-if="!versions.length" class="prompt__hint">
            该模板还没有版本。点击右上角「新建版本」创建第一个版本吧。
          </div>
          <div v-else class="prompt__table-wrap">
            <h3 class="prompt__section-title">版本历史（新 → 旧）</h3>
            <table class="prompt__table">
              <thead>
                <tr>
                  <th>版本</th>
                  <th>状态</th>
                  <th title="内容指纹：同一段内容指纹相同，用于快速判断两个版本是否一样">
                    指纹
                  </th>
                  <th>变更说明</th>
                  <th>创建时间</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <template v-for="version in versions" :key="version.id">
                  <tr>
                    <td class="prompt__version">{{ versionLabel(version) }}</td>
                    <td>
                      <el-tag size="small" :type="statusType(version.status)">
                        {{ statusLabels[version.status] }}
                      </el-tag>
                    </td>
                    <td
                      class="prompt__mono"
                      :title="`内容指纹：${version.hash}`"
                    >
                      {{ shortHash(version.hash) }}
                    </td>
                    <td class="prompt__note">{{ version.changeNote || '—' }}</td>
                    <td>{{ formatDateTime(version.createdAt) }}</td>
                    <td>
                      <div class="prompt__row-actions">
                        <el-button size="small" text @click="toggleVersionContent(version)">
                          {{ expandedVersionId === version.id ? '收起内容' : '查看内容' }}
                        </el-button>
                        <el-button size="small" text @click="openVersionForm(version)">
                          {{ version.status === 'draft' ? '编辑草稿' : '复制为草稿' }}
                        </el-button>
                        <el-button
                          v-if="version.status !== 'active'"
                          size="small"
                          type="primary"
                          plain
                          :loading="isLoading('publish', version.id)"
                          :disabled="isRowPending(version.id)"
                          @click="run('publish', () => publish(version), version.id)"
                        >
                          {{ version.status === 'archived' ? '重新发布' : '发布' }}
                        </el-button>
                        <el-button
                          v-if="version.status === 'draft'"
                          size="small"
                          text
                          type="danger"
                          :loading="isLoading('remove', version.id)"
                          :disabled="isRowPending(version.id)"
                          @click="run('remove', () => removeVersion(version), version.id)"
                        >
                          删除
                        </el-button>
                      </div>
                    </td>
                  </tr>
                  <tr v-if="expandedVersionId === version.id" class="prompt__content-row">
                    <td colspan="6">
                      <pre class="prompt__content">{{ version.content }}</pre>
                    </td>
                  </tr>
                </template>
              </tbody>
            </table>
          </div>
        </template>
        <div v-else class="prompt__hint">请选择左侧 Prompt 查看版本</div>
      </section>
    </div>

    <div v-if="showTemplateForm" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">新建模板</h2>
        <p class="prompt__modal-hint">
          模板由「键」唯一标识，创建后会生成一份草稿，发布时才分配 v1 并真正生效。
          若只是修改已有模板，请直接在左侧选中它再点「新建版本」。
        </p>
        <div class="field">
          <span class="field__label">模板键</span>
          <el-input
            v-model="templateForm.key"
            maxlength="64"
            placeholder="例如 workflow.summarize"
            :disabled="templateSaving"
          />
          <span class="field__hint">
            长度 3-64，小写字母开头，仅含小写字母、数字、点、下划线或短横线，创建后不可修改。
            运行时按此键取用模板，请与代码或工作流节点中配置的键保持一致。
          </span>
        </div>
        <div class="field">
          <span class="field__label">显示名称</span>
          <el-input
            v-model="templateForm.name"
            maxlength="100"
            placeholder="例如 工作流摘要"
            :disabled="templateSaving"
          />
          <span class="field__hint">仅用于后台展示，留空则直接显示模板键。</span>
        </div>
        <div class="field">
          <span class="field__label">用途说明（选填）</span>
          <el-input
            v-model="templateForm.description"
            maxlength="255"
            placeholder="例如 工作流摘要节点使用的提示词"
            :disabled="templateSaving"
          />
          <span class="field__hint">会显示在左侧列表和右侧标题下，帮助团队理解这个模板管什么。</span>
        </div>
        <div class="field">
          <span class="field__label">首版内容</span>
          <el-input
            v-model="templateForm.content"
            type="textarea"
            :rows="8"
            placeholder="例如：请基于以下对话内容生成摘要，要求不超过 200 字：……"
            :disabled="templateSaving"
          />
          <span class="field__hint">
            支持双花括号变量占位（如 question），运行时会替换为真实内容。
          </span>
        </div>
        <div class="field">
          <div class="field__head">
            <span class="field__label">变量定义（选填）</span>
            <el-button
              size="small"
              text
              type="primary"
              :disabled="templateSaving"
              @click="fillVariablesFromContent(templateForm.content, templateForm)"
            >
              从模板自动提取
            </el-button>
          </div>
          <el-input
            v-model="templateForm.variablesText"
            type="textarea"
            :rows="5"
            placeholder='{"question": {"type": "string", "required": true}}'
            :disabled="templateSaving"
          />
          <div class="prompt__vars">
            <span>模板变量：<code>{{ formatPlaceholders(formPlaceholders) }}</code></span>
            <span v-if="formMissing.length" class="prompt__vars-state prompt__vars-state--error">
              缺少定义：{{ formatPlaceholders(formMissing) }}
            </span>
            <span v-else-if="formExtra.length" class="prompt__vars-state prompt__vars-state--warn">
              未在模板中使用：{{ formExtra.join('、') }}（声明会保留）
            </span>
            <span v-else-if="formDeclared.length" class="prompt__vars-state prompt__vars-state--ok">
              变量已对齐
            </span>
          </div>
          <span class="field__hint">
            模板中用到的每个变量都必须在这里声明。支持两种写法：对象映射
            <code>{"question": {"type": "string"}}</code>
            或数组 <code>{"variable_schema": [{"key": "question", "type": "string"}]}</code>。
          </span>
        </div>
        <div class="field">
          <span class="field__label">变更说明（选填）</span>
          <el-input
            v-model="templateForm.changeNote"
            maxlength="200"
            placeholder="例如 首次创建"
            :disabled="templateSaving"
          />
        </div>
        <div class="modal__actions">
          <el-button :disabled="templateSaving" @click="showTemplateForm = false">取消</el-button>
          <el-button type="primary" :loading="templateSaving" @click="submitTemplate">
            创建草稿
          </el-button>
        </div>
      </div>
    </div>

    <div v-if="showVersionForm" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">
          {{ draftVersion ? '编辑草稿' : '新建版本' }} ·
          {{ currentPrompt?.name || selectedKey }}
        </h2>
        <p class="prompt__modal-hint">
          每个模板只保留一份草稿，草稿可反复修改、不占用版本号。
          <template v-if="draftVersion">本次保存会直接覆盖当前草稿；</template>
          <template v-else>本次保存会新建一份草稿；</template>
          点「发布」时才分配正式版本号并影响线上对话。
        </p>
        <div class="field">
          <div class="field__head">
            <span class="field__label">Prompt 内容</span>
            <el-button
              v-if="activeVersion"
              size="small"
              text
              type="primary"
              :disabled="versionSaving"
              @click="copyFromActive"
            >
              复制生效版本（v{{ activeVersion.version }}）
            </el-button>
          </div>
          <el-input
            v-model="versionForm.content"
            type="textarea"
            :rows="10"
            placeholder="例如：请基于以下资料回答用户问题，要求简洁准确……"
            :disabled="versionSaving"
          />
          <span class="field__hint">
            提示词正文。支持双花括号变量占位（如 question），运行时会替换为真实内容。
          </span>
        </div>
        <div class="field">
          <div class="field__head">
            <span class="field__label">变量定义（选填）</span>
            <el-button
              size="small"
              text
              type="primary"
              :disabled="versionSaving"
              @click="fillVariablesFromContent(versionForm.content, versionForm)"
            >
              从模板自动提取
            </el-button>
          </div>
          <el-input
            v-model="versionForm.variablesText"
            type="textarea"
            :rows="5"
            placeholder='{"question": {"type": "string", "required": true}}'
            :disabled="versionSaving"
          />
          <div class="prompt__vars">
            <span>模板变量：<code>{{ formatPlaceholders(templatePlaceholders) }}</code></span>
            <span
              v-if="templateMissing.length"
              class="prompt__vars-state prompt__vars-state--error"
            >
              缺少定义：{{ formatPlaceholders(templateMissing) }}
            </span>
            <span
              v-else-if="templateExtra.length"
              class="prompt__vars-state prompt__vars-state--warn"
            >
              未在模板中使用：{{ templateExtra.join('、') }}（声明会保留）
            </span>
            <span
              v-else-if="templateVariablesError"
              class="prompt__vars-state prompt__vars-state--error"
            >
              {{ templateVariablesError }}
            </span>
            <span
              v-else-if="templateDeclared.length"
              class="prompt__vars-state prompt__vars-state--ok"
            >
              变量已对齐
            </span>
          </div>
          <span class="field__hint">
            模板中用到的每个变量都必须在这里声明，否则无法保存。支持两种写法：对象映射
            <code>{"question": {"type": "string"}}</code>
            或数组 <code>{"variable_schema": [{"key": "question", "type": "string"}]}</code>。
          </span>
        </div>
        <div class="field">
          <span class="field__label">变更说明</span>
          <el-input
            v-model="versionForm.changeNote"
            maxlength="200"
            placeholder="例如：补充引用来源要求"
            :disabled="versionSaving"
          />
          <span class="field__hint">写清楚这次改了什么，方便日后回滚时辨认版本。</span>
        </div>
        <div class="modal__actions">
          <el-button :disabled="versionSaving" @click="showVersionForm = false">取消</el-button>
          <el-button type="primary" :loading="versionSaving" @click="submitVersion">
            保存草稿
          </el-button>
        </div>
      </div>
    </div>

    <div v-if="showRollback" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">回滚 · {{ currentPrompt?.name || selectedKey }}</h2>
        <p class="prompt__modal-hint">
          回滚只是切换「谁是生效版本」，不会删除任何内容：目标版本重新生效，当前生效版本转为「已归档」，
          随时可以再次回滚或点「重新发布」切回来，因此这个操作是<b>可逆</b>的。
        </p>
        <div class="prompt__rollback-diff">
          <div class="prompt__rollback-side">
            <span class="prompt__rollback-label">当前生效</span>
            <span class="prompt__rollback-value">
              {{ activeVersion ? `v${activeVersion.version}` : '无' }}
            </span>
          </div>
          <span class="prompt__rollback-arrow">→</span>
          <div class="prompt__rollback-side">
            <span class="prompt__rollback-label">回滚后生效</span>
            <span class="prompt__rollback-value prompt__rollback-value--target">
              {{ rollbackTarget ? `v${rollbackTarget}` : '未选择' }}
            </span>
          </div>
        </div>
        <div v-if="rollbackOptions.length" class="field">
          <span class="field__label">回滚到哪个版本</span>
          <el-select
            v-model.number="rollbackTarget"
            class="prompt__select"
            :disabled="rollbackSaving"
          >
            <el-option
              v-for="version in rollbackOptions"
              :key="version.id"
              :label="`v${version.version} · ${statusLabels[version.status]} · ${version.changeNote || '无说明'}`"
              :value="version.version"
            />
          </el-select>
          <span class="field__hint">
            仅列出已归档版本；草稿需先发布才能参与回滚，原生效版本会自动归档。
          </span>
        </div>
        <div v-else class="prompt__hint">暂无可回滚版本</div>
        <div class="modal__actions">
          <el-button :disabled="rollbackSaving" @click="showRollback = false">取消</el-button>
          <el-button
            type="primary"
            :loading="rollbackSaving"
            :disabled="!rollbackOptions.length"
            @click="submitRollback"
          >
            回滚
          </el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.prompt {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.prompt__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.prompt__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.prompt__actions {
  display: flex;
  gap: var(--ah-space-2);
}

.prompt__body {
  display: flex;
  gap: var(--ah-space-4);
  align-items: flex-start;
}

.prompt__list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  width: 260px;
  flex: 0 0 auto;
}

.prompt__list-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 var(--ah-space-2);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.prompt__list-item {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  padding: var(--ah-space-2) var(--ah-space-3);
  border: 1px solid transparent;
  border-radius: var(--ah-radius-md);
  background: transparent;
  color: var(--ah-color-text-secondary);
  cursor: pointer;
  text-align: left;
}

.prompt__list-item:hover {
  background: var(--ah-color-brand-soft);
}

.prompt__list-item--active {
  background: var(--ah-color-brand-soft);
  border-color: var(--ah-color-brand);
  color: var(--ah-color-brand);
}

.prompt__list-name {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.prompt__list-key {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  word-break: break-all;
}

.prompt__list-meta {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.prompt__panel {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.prompt__panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-3);
}

.prompt__panel-title {
  font-size: 16px;
  font-weight: 600;
}

.prompt__panel-key {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.prompt__hint {
  padding: var(--ah-space-8);
  text-align: center;
  color: var(--ah-color-text-secondary);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.prompt__table-wrap {
  overflow-x: auto;
}

.prompt__table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.prompt__table th,
.prompt__table td {
  padding: var(--ah-space-2) var(--ah-space-3);
  text-align: left;
  border-bottom: 1px solid var(--ah-color-border);
  vertical-align: top;
}

.prompt__table th {
  color: var(--ah-color-text-secondary);
  font-weight: 600;
  white-space: nowrap;
}

.prompt__table tbody tr:last-child td {
  border-bottom: none;
}

.prompt__version {
  font-weight: 600;
  white-space: nowrap;
}

.prompt__mono {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  max-width: 180px;
  word-break: break-all;
}

.prompt__note {
  max-width: 240px;
  color: var(--ah-color-text-secondary);
  word-break: break-all;
}

.prompt__select {
  width: 100%;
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
  width: min(720px, calc(100vw - 32px));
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

/* ---------- 新人引导条带 ---------- */

.prompt__guide {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-4);
  background: var(--ah-color-brand-soft);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.prompt__guide-desc {
  margin: 0;
  font-size: var(--ah-font-size-sm);
  line-height: 1.6;
  color: var(--ah-color-text-secondary);
}

.prompt__steps {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--ah-space-3);
  margin: 0;
  padding: 0;
  list-style: none;
}

.prompt__step {
  display: flex;
  align-items: flex-start;
  gap: var(--ah-space-2);
}

.prompt__step-index {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  flex: 0 0 auto;
  border-radius: 50%;
  background: var(--ah-color-brand);
  color: #fff;
  font-size: var(--ah-font-size-xs);
  font-weight: 600;
}

.prompt__step-body {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.prompt__step-name {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.prompt__step-desc {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
  line-height: 1.5;
}

/* ---------- 左侧列表补充 ---------- */

.prompt__list-desc {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
  line-height: 1.5;
}

.prompt__list-warning {
  color: var(--ah-color-warning, #e6a23c);
  font-weight: 600;
}

/* ---------- 右侧面板补充 ---------- */

.prompt__panel-desc {
  margin: var(--ah-space-1) 0 0;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
  line-height: 1.5;
}

.prompt__section-title {
  margin: 0 0 var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.prompt__active {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  padding: var(--ah-space-3) var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-brand);
  border-radius: var(--ah-radius-md);
}

.prompt__active--empty {
  border: 1px dashed var(--ah-color-border);
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-sm);
  line-height: 1.6;
}

.prompt__active-head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.prompt__active-badge {
  padding: 2px 8px;
  border-radius: var(--ah-radius-sm, 4px);
  background: var(--ah-color-brand);
  color: #fff;
  font-size: var(--ah-font-size-xs);
  font-weight: 600;
}

.prompt__active-version {
  font-weight: 600;
}

.prompt__active-note {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.prompt__active-time {
  margin-left: auto;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.prompt__active-content,
.prompt__content {
  margin: 0;
  padding: var(--ah-space-3);
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--ah-color-bg);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.prompt__content {
  max-height: 260px;
  overflow: auto;
}

/* 生效版本默认只展示约 4 行，避免长提示词撑高页面 */
.prompt__active-content {
  max-height: 92px;
  overflow: hidden;
  position: relative;
  mask-image: linear-gradient(to bottom, #000 62%, transparent 100%);
}

.prompt__active-content--expanded {
  max-height: 420px;
  overflow: auto;
  mask-image: none;
}

.prompt__active-actions {
  display: flex;
  justify-content: flex-end;
}

.prompt__row-actions {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
  flex-wrap: wrap;
}

.prompt__content-row td {
  background: var(--ah-color-bg);
}

/* ---------- 弹窗补充 ---------- */

.prompt__modal-hint {
  margin: 0;
  font-size: var(--ah-font-size-sm);
  line-height: 1.6;
  color: var(--ah-color-text-secondary);
}

.field__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.field__hint {
  font-size: var(--ah-font-size-xs);
  line-height: 1.5;
  color: var(--ah-color-text-muted);
}

/* ---------- 变量一致性提示 ---------- */

.prompt__vars {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
  flex-wrap: wrap;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.prompt__vars code {
  padding: 0 4px;
  border-radius: 3px;
  background: var(--ah-color-surface-2, rgba(127, 127, 127, 0.12));
  font-family: var(--ah-font-mono, monospace);
}

.prompt__vars-state--error {
  color: var(--ah-color-danger, #f56c6c);
  font-weight: 600;
}

.prompt__vars-state--warn {
  color: var(--ah-color-warning, #e6a23c);
}

.prompt__vars-state--ok {
  color: var(--ah-color-success, #67c23a);
  font-weight: 600;
}

/* ---------- 回滚提示与对比 ---------- */

.prompt__notice {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-3);
  flex-wrap: wrap;
  padding: var(--ah-space-3) var(--ah-space-4);
  background: var(--ah-color-warning-soft, rgba(230, 162, 60, 0.12));
  border: 1px solid var(--ah-color-warning, #e6a23c);
  border-radius: var(--ah-radius-md);
}

.prompt__notice-text {
  font-size: var(--ah-font-size-sm);
  line-height: 1.6;
}

.prompt__notice-actions {
  display: flex;
  align-items: center;
  gap: var(--ah-space-1);
}

.prompt__rollback-diff {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
  padding: var(--ah-space-3);
  background: var(--ah-color-bg);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
}

.prompt__rollback-side {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
}

.prompt__rollback-label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.prompt__rollback-value {
  font-size: var(--ah-font-size-lg, 18px);
  font-weight: 600;
}

.prompt__rollback-value--target {
  color: var(--ah-color-brand);
}

.prompt__rollback-arrow {
  font-size: var(--ah-font-size-lg, 18px);
  color: var(--ah-color-text-muted);
}

@media (max-width: 900px) {
  .prompt__steps {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
