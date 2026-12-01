<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { Download, RefreshLeft } from '@element-plus/icons-vue'
import {
  downloadAudit,
  downloadConversations,
  downloadMessages,
  downloadUsage,
  type ExportFormat,
  type ExportRange,
  type ExportType,
} from '@/api/modules/exports'
import { useAuthStore } from '@/stores/auth'
import { showApiError } from '@/utils/errorToast'
import { formatRelative } from '@/utils/time'

const authStore = useAuthStore()

interface ExportOption {
  key: ExportType
  title: string
  description: string
  fields: string[]
  timeField: string
  adminOnly?: boolean
}

const OPTIONS: ExportOption[] = [
  {
    key: 'messages',
    title: '消息明细',
    description: '逐条导出对话消息正文，适合做内容审计与语料盘点。',
    fields: ['消息 ID', '会话标题', '角色', '状态', '路由', '模型', '正文', '创建时间'],
    timeField: '按消息创建时间筛选',
  },
  {
    key: 'conversations',
    title: '会话清单',
    description: '导出会话标题、模式、消息数与最近活跃时间。',
    fields: ['会话 ID', '标题', '默认模式', '消息数', '置顶', '最后消息时间', '创建/更新时间'],
    timeField: '按会话最近更新时间筛选',
  },
  {
    key: 'usage',
    title: '用量明细',
    description: '按天导出模型调用量、Token 与费用，便于成本核算。',
    fields: ['日期', '路由', '模型', '请求数', '成功数', '输入 Token', '输出 Token', '费用'],
    timeField: '按统计日期筛选',
  },
  {
    key: 'audit',
    title: '审计日志',
    description: '导出管理操作与工具调用留痕，仅管理员可用。',
    fields: ['时间', '操作人', '动作', '资源', '结果', 'IP', '详情', 'Trace ID'],
    timeField: '按操作时间筛选',
    adminOnly: true,
  },
]

type RangePreset = '7d' | '30d' | '90d' | 'all' | 'custom'

const PRESETS: { value: RangePreset; label: string }[] = [
  { value: '7d', label: '近 7 天' },
  { value: '30d', label: '近 30 天' },
  { value: '90d', label: '近 90 天' },
  { value: 'all', label: '全部时间' },
  { value: 'custom', label: '自定义' },
]

const FORMATS: { value: ExportFormat; label: string; description: string }[] = [
  { value: 'csv', label: 'CSV', description: '适合 Excel 打开与表格分析，自动带 BOM 防乱码' },
  { value: 'json', label: 'JSON', description: '适合程序处理、接入 BI 或二次开发' },
]

const activeType = ref<ExportType>('messages')
const format = ref<ExportFormat>('csv')
const rangePreset = ref<RangePreset>('30d')
const customRange = ref<[string, string] | null>(null)
const busy = ref(false)

const visibleOptions = computed(() =>
  OPTIONS.filter((option) => !option.adminOnly || authStore.isAdmin),
)
const active = computed(
  () => visibleOptions.value.find((option) => option.key === activeType.value) ?? OPTIONS[0],
)

const range = computed<ExportRange>(() => {
  if (rangePreset.value === 'all') {
    return {}
  }
  if (rangePreset.value === 'custom') {
    if (!customRange.value) {
      return {}
    }
    const [start, end] = customRange.value
    return {
      from: new Date(`${start}T00:00:00`).getTime(),
      to: new Date(`${end}T23:59:59.999`).getTime(),
    }
  }
  const days = rangePreset.value === '7d' ? 7 : rangePreset.value === '30d' ? 30 : 90
  const now = new Date()
  const start = new Date(now.getFullYear(), now.getMonth(), now.getDate() - (days - 1))
  return {
    from: start.getTime(),
    to: new Date(now.getFullYear(), now.getMonth(), now.getDate(), 23, 59, 59, 999).getTime(),
  }
})

const rangeLabel = computed(() => {
  if (rangePreset.value === 'all') {
    return '全部时间'
  }
  if (rangePreset.value === 'custom') {
    return customRange.value ? `${customRange.value[0]} 至 ${customRange.value[1]}` : '待选择日期'
  }
  const days = rangePreset.value === '7d' ? 7 : rangePreset.value === '30d' ? 30 : 90
  return `近 ${days} 天`
})

interface HistoryItem {
  id: string
  type: ExportType
  format: ExportFormat
  from?: number
  to?: number
  rangeLabel: string
  size: number
  at: number
}

const HISTORY_KEY = 'agenthub:export:history'
const history = ref<HistoryItem[]>([])

function loadHistory(): void {
  try {
    const raw = window.localStorage.getItem(HISTORY_KEY)
    const parsed = raw ? (JSON.parse(raw) as HistoryItem[]) : []
    history.value = Array.isArray(parsed)
      ? parsed.filter((item) => item && item.type && item.format && item.at)
      : []
  } catch {
    history.value = []
  }
}

function persistHistory(): void {
  try {
    window.localStorage.setItem(HISTORY_KEY, JSON.stringify(history.value.slice(0, 10)))
  } catch {
    // 本地存储不可用时忽略，不影响导出本身
  }
}

function optionTitle(type: ExportType): string {
  return OPTIONS.find((option) => option.key === type)?.title ?? type
}

function formatSize(bytes: number): string {
  if (!bytes) {
    return '0 KB'
  }
  if (bytes < 1024) {
    return `${bytes} B`
  }
  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(1)} KB`
  }
  return `${(bytes / 1024 / 1024).toFixed(2)} MB`
}

function execute(
  type: ExportType,
  fmt: ExportFormat,
  target: ExportRange,
): Promise<number> {
  switch (type) {
    case 'conversations':
      return downloadConversations(fmt, target)
    case 'usage':
      return downloadUsage(fmt, target)
    case 'audit':
      return downloadAudit(fmt, target)
    case 'messages':
    default:
      return downloadMessages(fmt, target)
  }
}

function addHistory(type: ExportType, fmt: ExportFormat, target: ExportRange, size: number, label: string): void {
  history.value.unshift({
    id: `${Date.now()}-${Math.random().toString(36).slice(2, 8)}`,
    type,
    format: fmt,
    from: target.from,
    to: target.to,
    rangeLabel: label,
    size,
    at: Date.now(),
  })
  history.value = history.value.slice(0, 10)
  persistHistory()
}

async function runExport(): Promise<void> {
  if (busy.value) {
    return
  }
  if (rangePreset.value === 'custom' && !customRange.value) {
    ElMessage.warning('请选择自定义时间范围')
    return
  }
  busy.value = true
  try {
    const size = await execute(activeType.value, format.value, range.value)
    addHistory(activeType.value, format.value, range.value, size, rangeLabel.value)
    ElMessage.success(`导出完成，文件大小 ${formatSize(size)}`)
  } catch (error) {
    showApiError(error, '导出失败')
  } finally {
    busy.value = false
  }
}

async function rerun(item: HistoryItem): Promise<void> {
  if (busy.value) {
    return
  }
  busy.value = true
  try {
    const size = await execute(item.type, item.format, { from: item.from, to: item.to })
    item.size = size
    item.at = Date.now()
    persistHistory()
    ElMessage.success(`已重新导出「${optionTitle(item.type)}」`)
  } catch (error) {
    showApiError(error, '导出失败')
  } finally {
    busy.value = false
  }
}

function clearHistory(): void {
  history.value = []
  persistHistory()
  ElMessage.success('导出记录已清空')
}

onMounted(() => {
  loadHistory()
})
</script>

<template>
  <section class="page export-page">
    <header class="export-page__head">
      <div>
        <h1 class="export-page__title">导出中心</h1>
        <p class="export-page__sub text-secondary">
          按数据类型、时间范围与格式组合导出，结果直接下载；近 10 次导出可在右侧一键重新生成。
        </p>
      </div>
      <span class="export-page__badge text-muted">{{ history.length }} 条导出记录</span>
    </header>

    <div class="export-layout">
      <div class="export-main">
        <section class="export-block">
          <header class="export-block__head">
            <span class="export-step">1</span>
            <div>
              <h2 class="export-block__title">选择数据</h2>
              <p class="export-block__sub text-muted">不同数据对应不同的筛选维度与字段。</p>
            </div>
          </header>
          <div class="type-grid">
            <button
              v-for="option in visibleOptions"
              :key="option.key"
              type="button"
              class="type-card"
              :class="{ 'type-card--on': activeType === option.key }"
              @click="activeType = option.key"
            >
              <span class="type-card__top">
                <span class="type-card__name">{{ option.title }}</span>
                <el-tag v-if="option.adminOnly" size="small" type="warning">管理员</el-tag>
              </span>
              <span class="type-card__desc">{{ option.description }}</span>
              <span class="type-card__time">{{ option.timeField }}</span>
            </button>
          </div>
        </section>

        <section class="export-block">
          <header class="export-block__head">
            <span class="export-step">2</span>
            <div>
              <h2 class="export-block__title">时间范围</h2>
              <p class="export-block__sub text-muted">{{ active.timeField }}</p>
            </div>
          </header>
          <div class="preset-row">
            <button
              v-for="preset in PRESETS"
              :key="preset.value"
              type="button"
              class="preset-chip"
              :class="{ 'preset-chip--on': rangePreset === preset.value }"
              @click="rangePreset = preset.value"
            >
              {{ preset.label }}
            </button>
          </div>
          <el-date-picker
            v-if="rangePreset === 'custom'"
            v-model="customRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            range-separator="至"
            class="preset-picker"
          />
        </section>

        <section class="export-block">
          <header class="export-block__head">
            <span class="export-step">3</span>
            <div>
              <h2 class="export-block__title">文件格式</h2>
              <p class="export-block__sub text-muted">CSV 便于表格查看，JSON 便于程序消费。</p>
            </div>
          </header>
          <div class="format-row">
            <button
              v-for="item in FORMATS"
              :key="item.value"
              type="button"
              class="format-card"
              :class="{ 'format-card--on': format === item.value }"
              @click="format = item.value"
            >
              <span class="format-card__label">{{ item.label }}</span>
              <span class="format-card__desc">{{ item.description }}</span>
            </button>
          </div>
        </section>

        <footer class="export-submit">
          <div class="export-submit__summary">
            <p class="export-submit__title">{{ active.title }} · {{ format.toUpperCase() }}</p>
            <p class="export-submit__meta text-muted">{{ rangeLabel }} · {{ active.timeField }}</p>
          </div>
          <el-button type="primary" :icon="Download" :loading="busy" @click="runExport">
            导出并下载
          </el-button>
        </footer>
      </div>

      <aside class="export-aside">
        <section class="export-block export-block--aside">
          <header class="export-block__head">
            <div>
              <h2 class="export-block__title">包含字段</h2>
              <p class="export-block__sub text-muted">{{ active.title }} 将导出以下字段</p>
            </div>
          </header>
          <ul class="field-list">
            <li v-for="field in active.fields" :key="field">{{ field }}</li>
          </ul>
          <p class="export-note text-muted">
            CSV 默认带 UTF-8 BOM，可直接用 Excel 打开；单次最多导出 2 万条，超出请缩小时间范围。
          </p>
        </section>

        <section class="export-block export-block--aside">
          <header class="export-block__head export-block__head--row">
            <div>
              <h2 class="export-block__title">最近导出</h2>
              <p class="export-block__sub text-muted">保存在当前浏览器，最多保留 10 条</p>
            </div>
            <el-button v-if="history.length" link size="small" type="primary" @click="clearHistory">
              清空
            </el-button>
          </header>
          <div v-if="!history.length" class="history-empty">
            还没有导出记录，完成一次导出后会显示在这里。
          </div>
          <ul v-else class="history-list">
            <li v-for="item in history" :key="item.id" class="history-item">
              <div class="history-item__main">
                <span class="history-item__title">
                  {{ optionTitle(item.type) }}
                  <el-tag size="small" type="info">{{ item.format.toUpperCase() }}</el-tag>
                </span>
                <span class="history-item__meta text-muted">
                  {{ item.rangeLabel }} · {{ formatSize(item.size) }} · {{ formatRelative(item.at) }}
                </span>
              </div>
              <el-button
                link
                size="small"
                type="primary"
                :icon="RefreshLeft"
                :disabled="busy"
                @click="rerun(item)"
              >
                重新下载
              </el-button>
            </li>
          </ul>
        </section>
      </aside>
    </div>
  </section>
</template>

<style scoped>
.export-page {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.export-page__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.export-page__title {
  margin: 0 0 var(--ah-space-1);
  font-size: var(--ah-font-size-xl);
  color: var(--ah-color-text);
}

.export-page__sub {
  margin: 0;
  font-size: var(--ah-font-size-sm);
}

.export-page__badge {
  font-size: var(--ah-font-size-xs);
}

.export-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 320px;
  gap: var(--ah-space-4);
  align-items: start;
}

.export-main {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  min-width: 0;
}

.export-aside {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  position: sticky;
  top: var(--ah-space-4);
}

.export-block {
  padding: var(--ah-space-4);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  background: var(--ah-color-card);
}

.export-block__head {
  display: flex;
  align-items: flex-start;
  gap: var(--ah-space-2);
  margin-bottom: var(--ah-space-3);
}

.export-block__head--row {
  justify-content: space-between;
  align-items: center;
}

.export-block__title {
  margin: 0 0 2px;
  font-size: var(--ah-font-size-base);
  color: var(--ah-color-text);
}

.export-block__sub {
  margin: 0;
  font-size: var(--ah-font-size-xs);
}

.export-step {
  display: flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 auto;
  width: 22px;
  height: 22px;
  margin-top: 2px;
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
  font-size: var(--ah-font-size-xs);
  font-weight: 600;
}

.type-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: var(--ah-space-2);
}

.type-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card);
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  transition: all var(--ah-duration-fast) var(--ah-ease);
}

.type-card:hover {
  border-color: var(--ah-color-brand);
}

.type-card--on {
  border-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  box-shadow: 0 0 0 1px var(--ah-color-brand) inset;
}

.type-card__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.type-card__name {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
}

.type-card__desc {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  line-height: 1.6;
}

.type-card__time {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
}

.preset-row {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-2);
}

.preset-chip {
  padding: 5px 14px;
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-card);
  color: var(--ah-color-text-secondary);
  font-family: inherit;
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
  transition: all var(--ah-duration-fast) var(--ah-ease);
}

.preset-chip:hover {
  border-color: var(--ah-color-brand);
  color: var(--ah-color-brand);
}

.preset-chip--on {
  border-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  color: var(--ah-color-brand);
  font-weight: 600;
}

.preset-picker {
  margin-top: var(--ah-space-3);
  width: 100%;
  max-width: 380px;
}

.format-row {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: var(--ah-space-2);
}

.format-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: var(--ah-space-3);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-md);
  background: var(--ah-color-card);
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  transition: all var(--ah-duration-fast) var(--ah-ease);
}

.format-card:hover {
  border-color: var(--ah-color-brand);
}

.format-card--on {
  border-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  box-shadow: 0 0 0 1px var(--ah-color-brand) inset;
}

.format-card__label {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text);
}

.format-card__desc {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.export-submit {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-3);
  padding: var(--ah-space-4);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  background: var(--ah-color-card-muted);
}

.export-submit__title {
  margin: 0 0 2px;
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.export-submit__meta {
  margin: 0;
  font-size: var(--ah-font-size-xs);
}

.export-block--aside {
  padding: var(--ah-space-3);
}

.field-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.field-list li {
  padding: 3px 8px;
  border-radius: var(--ah-radius-full);
  background: var(--ah-color-card-muted);
  border: 1px solid var(--ah-color-border);
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.export-note {
  margin: var(--ah-space-3) 0 0;
  font-size: var(--ah-font-size-xs);
  line-height: 1.6;
}

.history-empty {
  padding: var(--ah-space-4) 0;
  text-align: center;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.history-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
}

.history-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
  padding: var(--ah-space-2) 0;
  border-bottom: 1px dashed var(--ah-color-border);
}

.history-item:last-child {
  border-bottom: none;
}

.history-item__main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.history-item__title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: var(--ah-font-size-sm);
}

.history-item__meta {
  font-size: var(--ah-font-size-xs);
}

@media (max-width: 1080px) {
  .export-layout {
    grid-template-columns: minmax(0, 1fr);
  }

  .export-aside {
    position: static;
  }
}

@media (max-width: 640px) {
  .export-submit {
    flex-direction: column;
    align-items: stretch;
  }
}
</style>
