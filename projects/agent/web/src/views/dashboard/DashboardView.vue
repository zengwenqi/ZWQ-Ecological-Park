<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import type { EChartsOption } from 'echarts'
import { listUsers } from '@/api/modules/admin'
import { listConversations } from '@/api/modules/conversations'
import {
  downloadDashboardCsv,
  getCost,
  getEvalTrend,
  getOverview,
  getToolUsage,
  getUsage,
} from '@/api/modules/dashboard'
import { listDatasets } from '@/api/modules/eval'
import { listMcpServers } from '@/api/modules/tools'
import EChart from '@/components/charts/EChart.vue'
import { useAppStore } from '@/stores/app'
import { useAuthStore } from '@/stores/auth'
import type { AdminUser } from '@/types/admin'
import type { Conversation } from '@/types/domain'
import type { EvalDataset } from '@/types/eval'
import type { McpServer } from '@/types/tool'
import type {
  DashboardCostItem,
  DashboardCostUser,
  DashboardEvalTrendItem,
  DashboardExportType,
  DashboardOverview,
  DashboardToolFailure,
  DashboardToolItem,
  DashboardUsageItem,
} from '@/types/dashboard'
import { formatCost, formatMs, formatNumber, formatPercent } from '@/utils/format'
import { formatDateTime } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'

const authStore = useAuthStore()
const appStore = useAppStore()
const router = useRouter()
const { run, isLoading } = useActionLoading('dashboard')

function toInputDate(date: Date): string {
  const year = date.getFullYear()
  const month = String(date.getMonth() + 1).padStart(2, '0')
  const day = String(date.getDate()).padStart(2, '0')
  return `${year}-${month}-${day}`
}

const now = new Date()
const fromDate = ref(toInputDate(new Date(now.getTime() - 6 * 24 * 60 * 60 * 1000)))
const toDate = ref(toInputDate(now))
const globalScope = ref(false)

/* SG-14：路径 / 模型 / 用户 / MCP 服务 / 工具 / 数据集维度筛选 */
const routeFilter = ref('')
const modelFilter = ref('')
const userFilter = ref('')
const serverFilter = ref('')
const toolFilter = ref('')
const datasetFilter = ref('')
const userOptions = ref<AdminUser[]>([])
const serverOptions = ref<McpServer[]>([])
const datasetOptions = ref<EvalDataset[]>([])
const toolOptions = computed(() => {
  const servers = serverFilter.value
    ? serverOptions.value.filter((item) => item.id === serverFilter.value)
    : serverOptions.value
  const names = servers.flatMap((item) => (item.tools ?? []).map((tool) => tool.name))
  return [...new Set(names)].sort((a, b) => a.localeCompare(b))
})

async function loadFilterOptions(): Promise<void> {
  const tasks: Promise<void>[] = []
  if (authStore.isAdmin) {
    tasks.push(
      listUsers({ size: 100 })
        .then((page) => {
          userOptions.value = page.items
        })
        .catch(() => {
          userOptions.value = []
        }),
    )
  }
  tasks.push(
    listMcpServers()
      .then((result) => {
        serverOptions.value = result.items
      })
      .catch(() => {
        serverOptions.value = []
      }),
  )
  tasks.push(
    listDatasets({ size: 50 })
      .then((page) => {
        datasetOptions.value = page.items
      })
      .catch(() => {
        datasetOptions.value = []
      }),
  )
  await Promise.all(tasks)
}

function resetFilters(): Promise<void> {
  routeFilter.value = ''
  modelFilter.value = ''
  userFilter.value = ''
  serverFilter.value = ''
  toolFilter.value = ''
  datasetFilter.value = ''
  return load()
}

const overview = ref<DashboardOverview | null>(null)
const usage = ref<DashboardUsageItem[]>([])
const cost = ref<DashboardCostItem[]>([])
const costTotal = ref(0)
const costUsers = ref<DashboardCostUser[]>([])
const tools = ref<DashboardToolItem[]>([])
const toolFailures = ref<DashboardToolFailure[]>([])
const trend = ref<DashboardEvalTrendItem[]>([])

/** M-3：最近会话按段渲染，先展示 8 条，避免一次性插入大量节点 */
const RECENT_SEGMENT = 8
/** N-4：最近会话筛选，全部 / 置顶 / 归档 */
type RecentFilter = 'all' | 'pinned' | 'archived'
const RECENT_FILTERS: { value: RecentFilter; label: string }[] = [
  { value: 'all', label: '全部' },
  { value: 'pinned', label: '置顶' },
  { value: 'archived', label: '归档' },
]
const recentFilter = ref<RecentFilter>('all')
const recent = ref<Conversation[]>([])
const recentVisible = ref(RECENT_SEGMENT)
const recentLoading = ref(false)

/** P-3：排序与标签筛选改为服务端参数，切换后重新请求最近会话 */
type RecentSort = 'active' | 'messages' | 'created'
const RECENT_SORTS: { value: RecentSort; label: string }[] = [
  { value: 'active', label: '最近活跃' },
  { value: 'messages', label: '消息量' },
  { value: 'created', label: '创建时间' },
]
const recentSort = ref<RecentSort>('active')
const recentTag = ref('')

function recentSortParam(): 'recent' | 'messages' | 'created' {
  return recentSort.value === 'active' ? 'recent' : recentSort.value
}

const recentTags = computed(() => {
  const tags = new Set<string>()
  for (const item of recent.value) {
    for (const tag of item.tags ?? []) {
      tags.add(tag)
    }
  }
  return [...tags].sort((a, b) => a.localeCompare(b))
})

const filteredRecent = computed(() => recent.value)
const visibleRecent = computed(() => filteredRecent.value.slice(0, recentVisible.value))
const hasMoreRecent = computed(() => recentVisible.value < filteredRecent.value.length)
const EMPTY_RECENT_HINT = computed(() => {
  if (recentTag.value) {
    return `标签「${recentTag.value}」下暂无会话`
  }
  if (recentFilter.value === 'pinned') {
    return '暂无置顶会话，可在对话列表将常用会话置顶'
  }
  if (recentFilter.value === 'archived') {
    return '暂无归档会话'
  }
  return '暂无会话，去对话页开始第一次提问吧'
})

const quotaExhausted = computed(() => Boolean(overview.value && overview.value.quotaUsedRatio >= 1))

function showMoreRecent(): void {
  recentVisible.value += RECENT_SEGMENT
}

/** O-4 / P-3：切换排序或标签后回到首屏分段并重新请求 */
function resetRecentVisible(): void {
  recentVisible.value = RECENT_SEGMENT
}

function reloadRecent(): void {
  resetRecentVisible()
  void loadRecent()
}

const loading = ref(false)
const errorMessage = ref('')
const exporting = ref<DashboardExportType | ''>('')

const usageMax = computed(() => Math.max(1, ...usage.value.map((item) => item.requests)))
const toolMax = computed(() => Math.max(1, ...tools.value.map((item) => item.calls)))

function barWidth(value: number, max: number): string {
  const ratio = max > 0 ? (value / max) * 100 : 0
  return `${Math.max(2, Math.min(100, Math.round(ratio)))}%`
}

/* SG-15：图表可视化，配色与坐标轴随深浅色主题切换 */
const CHART_COLORS = ['#3b6ef6', '#7c3aed', '#16a34a', '#f59e0b', '#dc2626', '#0891b2']
const isDark = computed(() => appStore.theme === 'dark')
const chartTextColor = computed(() => (isDark.value ? '#a5b4c8' : '#6b7280'))
const chartGridColor = computed(() => (isDark.value ? '#25334d' : '#e5e7eb'))

function axisStyle() {
  return { lineStyle: { color: chartGridColor.value } }
}

function splitLineStyle() {
  return { lineStyle: { color: chartGridColor.value, type: 'dashed' as const } }
}

function legendStyle() {
  return { top: 0, textStyle: { color: chartTextColor.value } }
}

function chartGrid() {
  return { left: 8, right: 20, top: 40, bottom: 8, containLabel: true }
}

const usageDates = computed(() => [...new Set(usage.value.map((item) => item.date))].sort())
const usageRoutes = computed(() => [...new Set(usage.value.map((item) => item.route))].sort())

function usageValue(
  date: string,
  route: string,
  key: 'requests' | 'firstTokenP50' | 'firstTokenP95' | 'durationP95',
): number {
  return usage.value.find((item) => item.date === date && item.route === route)?.[key] ?? 0
}

/** 多路径合并后的成功率，按请求数加权 */
const usageSuccessByDate = computed(() =>
  usageDates.value.map((date) => {
    const rows = usage.value.filter((item) => item.date === date)
    const requests = rows.reduce((sum, item) => sum + item.requests, 0)
    const success = rows.reduce((sum, item) => sum + item.requests * item.successRate, 0)
    return requests > 0 ? success / requests : 0
  }),
)

const usageChartOption = computed<EChartsOption>(() => ({
  color: CHART_COLORS,
  tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
  legend: legendStyle(),
  grid: chartGrid(),
  xAxis: {
    type: 'category',
    data: usageDates.value,
    axisLine: axisStyle(),
    axisLabel: { color: chartTextColor.value },
  },
  yAxis: [
    {
      type: 'value',
      name: '请求数',
      nameTextStyle: { color: chartTextColor.value },
      axisLine: { show: false },
      axisLabel: { color: chartTextColor.value },
      splitLine: splitLineStyle(),
    },
    {
      type: 'value',
      name: '成功率',
      min: 0,
      max: 1,
      nameTextStyle: { color: chartTextColor.value },
      axisLine: { show: false },
      axisLabel: {
        color: chartTextColor.value,
        formatter: (value: number) => `${Math.round(value * 100)}%`,
      },
      splitLine: { show: false },
    },
  ],
  series: [
    ...usageRoutes.value.map((route) => ({
      name: `请求数 · ${route}`,
      type: 'bar' as const,
      stack: 'requests',
      barMaxWidth: 28,
      data: usageDates.value.map((date) => usageValue(date, route, 'requests')),
    })),
    {
      name: '成功率',
      type: 'line' as const,
      yAxisIndex: 1,
      smooth: true,
      data: usageSuccessByDate.value,
    },
  ],
}))

const latencyChartOption = computed<EChartsOption>(() => ({
  color: CHART_COLORS,
  tooltip: { trigger: 'axis' },
  legend: legendStyle(),
  grid: chartGrid(),
  xAxis: {
    type: 'category',
    data: usageDates.value,
    axisLine: axisStyle(),
    axisLabel: { color: chartTextColor.value },
  },
  yAxis: {
    type: 'value',
    name: '毫秒',
    nameTextStyle: { color: chartTextColor.value },
    axisLine: { show: false },
    axisLabel: { color: chartTextColor.value },
    splitLine: splitLineStyle(),
  },
  series: usageRoutes.value.flatMap((route) => [
    {
      name: `首字 P95 · ${route}`,
      type: 'line' as const,
      smooth: true,
      data: usageDates.value.map((date) => usageValue(date, route, 'firstTokenP95')),
    },
    {
      name: `总耗时 P95 · ${route}`,
      type: 'line' as const,
      smooth: true,
      lineStyle: { type: 'dashed' as const },
      data: usageDates.value.map((date) => usageValue(date, route, 'durationP95')),
    },
  ]),
}))

const costDates = computed(() => [...new Set(cost.value.map((item) => item.date))].sort())
const costModels = computed(() => [...new Set(cost.value.map((item) => item.model))].sort())

function costTokens(date: string, model: string): number {
  const row = cost.value.find((item) => item.date === date && item.model === model)
  return row ? row.inputTokens + row.outputTokens : 0
}

const costChartOption = computed<EChartsOption>(() => ({
  color: CHART_COLORS,
  tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
  legend: legendStyle(),
  grid: chartGrid(),
  xAxis: {
    type: 'category',
    data: costDates.value,
    axisLine: axisStyle(),
    axisLabel: { color: chartTextColor.value },
  },
  yAxis: {
    type: 'value',
    name: 'Token',
    nameTextStyle: { color: chartTextColor.value },
    axisLine: { show: false },
    axisLabel: { color: chartTextColor.value },
    splitLine: splitLineStyle(),
  },
  series: costModels.value.map((model) => ({
    name: model || '未知模型',
    type: 'bar' as const,
    stack: 'tokens',
    barMaxWidth: 32,
    data: costDates.value.map((date) => costTokens(date, model)),
  })),
}))

const topUserChartOption = computed<EChartsOption>(() => {
  const items = [...costUsers.value].reverse()
  return {
    color: CHART_COLORS,
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      valueFormatter: (value) => formatCost(Number(value)),
    },
    grid: { left: 8, right: 32, top: 8, bottom: 8, containLabel: true },
    xAxis: {
      type: 'value',
      axisLabel: { color: chartTextColor.value, formatter: (value: number) => formatCost(value) },
      splitLine: splitLineStyle(),
    },
    yAxis: {
      type: 'category',
      data: items.map((item) => item.name || item.userId),
      axisLine: axisStyle(),
      axisLabel: { color: chartTextColor.value },
    },
    series: [
      {
        name: '成本',
        type: 'bar',
        barMaxWidth: 18,
        itemStyle: { color: '#3b6ef6', borderRadius: [0, 4, 4, 0] },
        data: items.map((item) => item.cost),
      },
    ],
  }
})

const toolChartOption = computed<EChartsOption>(() => ({
  color: CHART_COLORS,
  tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
  legend: legendStyle(),
  grid: chartGrid(),
  xAxis: {
    type: 'category',
    data: tools.value.map((item) => item.toolName),
    axisLine: axisStyle(),
    axisLabel: {
      color: chartTextColor.value,
      interval: 0,
      rotate: 16,
      formatter: (value: string) => (value.length > 16 ? `${value.slice(0, 16)}…` : value),
    },
  },
  yAxis: [
    {
      type: 'value',
      name: '调用次数',
      nameTextStyle: { color: chartTextColor.value },
      axisLine: { show: false },
      axisLabel: { color: chartTextColor.value },
      splitLine: splitLineStyle(),
    },
    {
      type: 'value',
      name: '成功率',
      min: 0,
      max: 1,
      nameTextStyle: { color: chartTextColor.value },
      axisLine: { show: false },
      axisLabel: {
        color: chartTextColor.value,
        formatter: (value: number) => `${Math.round(value * 100)}%`,
      },
      splitLine: { show: false },
    },
  ],
  series: [
    {
      name: '调用次数',
      type: 'bar',
      barMaxWidth: 32,
      itemStyle: { borderRadius: [4, 4, 0, 0] },
      data: tools.value.map((item) => item.calls),
    },
    {
      name: '成功率',
      type: 'line',
      yAxisIndex: 1,
      smooth: true,
      data: tools.value.map((item) => item.successRate),
    },
  ],
}))

const failureChartOption = computed<EChartsOption>(() => ({
  color: CHART_COLORS,
  tooltip: { trigger: 'item', formatter: '{b}<br/>{c} 次（{d}%）' },
  legend: { bottom: 0, textStyle: { color: chartTextColor.value } },
  series: [
    {
      type: 'pie',
      radius: ['40%', '66%'],
      center: ['50%', '45%'],
      data: toolFailures.value.map((item) => ({ name: item.reason, value: item.count })),
      label: { color: chartTextColor.value, formatter: '{b}\n{c}' },
      itemStyle: {
        borderColor: isDark.value ? '#111c33' : '#ffffff',
        borderWidth: 2,
      },
    },
  ],
}))

type EvalMetricKey = 'recall' | 'mrr' | 'faithfulness' | 'relevancy'
const EVAL_METRICS: { key: EvalMetricKey; label: string }[] = [
  { key: 'recall', label: '召回率' },
  { key: 'mrr', label: 'MRR' },
  { key: 'faithfulness', label: '忠实度' },
  { key: 'relevancy', label: '相关度' },
]

/** 趋势接口按时间倒序返回，图表按时间正序绘制 */
const trendAsc = computed(() => [...trend.value].reverse())

/** 与上一版本相比下降的指标，用于图表标红与表格标注 */
const degradedByRun = computed<Record<string, EvalMetricKey[]>>(() => {
  const result: Record<string, EvalMetricKey[]> = {}
  const items = trendAsc.value
  items.forEach((item, index) => {
    if (index === 0) {
      result[item.runId] = []
      return
    }
    const previous = items[index - 1]
    result[item.runId] = EVAL_METRICS
      .filter(({ key }) => Number(item.metrics[key] ?? 0) < Number(previous.metrics[key] ?? 0) - 1e-9)
      .map(({ key }) => key)
  })
  return result
})

function degradedLabels(runId: string): string[] {
  return (degradedByRun.value[runId] ?? []).map(
    (key) => EVAL_METRICS.find((metric) => metric.key === key)?.label ?? key,
  )
}

const trendChartOption = computed<EChartsOption>(() => ({
  color: CHART_COLORS,
  tooltip: { trigger: 'axis' },
  legend: legendStyle(),
  grid: chartGrid(),
  xAxis: {
    type: 'category',
    data: trendAsc.value.map((item) => item.name || item.runId.slice(-6)),
    axisLine: axisStyle(),
    axisLabel: {
      color: chartTextColor.value,
      interval: 0,
      rotate: trendAsc.value.length > 5 ? 16 : 0,
    },
  },
  yAxis: {
    type: 'value',
    name: '指标值',
    min: 0,
    max: 1,
    nameTextStyle: { color: chartTextColor.value },
    axisLine: { show: false },
    axisLabel: {
      color: chartTextColor.value,
      formatter: (value: number) => `${Math.round(value * 100)}%`,
    },
    splitLine: splitLineStyle(),
  },
  series: EVAL_METRICS.map(({ key, label }) => ({
    name: label,
    type: 'line' as const,
    smooth: true,
    data: trendAsc.value.map((item, index) => {
      const value = Number(item.metrics[key] ?? 0)
      const previous = index > 0 ? Number(trendAsc.value[index - 1].metrics[key] ?? 0) : null
      const degraded = previous !== null && value < previous - 1e-9
      return degraded
        ? { value, symbolSize: 10, itemStyle: { color: '#dc2626', borderColor: '#dc2626' } }
        : value
    }),
  })),
}))

function buildRange(): { from: number; to: number } {
  const from = new Date(`${fromDate.value}T00:00:00`).getTime()
  const to = new Date(`${toDate.value}T23:59:59.999`).getTime()
  return { from, to }
}

async function load(): Promise<void> {
  if (!fromDate.value || !toDate.value) {
    ElMessage.warning('请选择日期范围')
    return
  }
  const range = buildRange()
  if (range.from > range.to) {
    ElMessage.warning('开始日期不能晚于结束日期')
    return
  }
  loading.value = true
  errorMessage.value = ''
  try {
    const [overviewResult, usageResult, costResult, toolResult, trendResult] = await Promise.all([
      getOverview({
        ...range,
        scope: authStore.isAdmin && globalScope.value ? 'global' : undefined,
      }),
      getUsage({
        ...range,
        granularity: 'day',
        route: routeFilter.value || undefined,
        model: modelFilter.value || undefined,
      }),
      getCost({
        ...range,
        model: modelFilter.value || undefined,
        user: authStore.isAdmin && globalScope.value && userFilter.value ? userFilter.value : undefined,
      }),
      getToolUsage({
        ...range,
        serverId: serverFilter.value || undefined,
        toolName: toolFilter.value || undefined,
      }),
      getEvalTrend(3, datasetFilter.value || undefined),
    ])
    overview.value = overviewResult
    usage.value = usageResult.items
    cost.value = costResult.items
    costTotal.value = costResult.total
    costUsers.value = costResult.users ?? []
    tools.value = toolResult.items
    toolFailures.value = toolResult.failures ?? []
    trend.value = trendResult.items
    void loadRecent()
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '看板数据加载失败')
  } finally {
    loading.value = false
  }
}

/** M-3：最近会话独立加载，失败不影响看板主体数据；N-4 支持全部/置顶/归档筛选 */
async function loadRecent(): Promise<void> {
  recentLoading.value = true
  try {
    const page = await listConversations({
      limit: 20,
      sort: recentSortParam(),
      tag: recentTag.value || undefined,
      pinned: recentFilter.value === 'pinned' ? true : undefined,
      archived: recentFilter.value === 'archived' ? true : undefined,
    })
    recent.value = page.items
    recentVisible.value = RECENT_SEGMENT
  } catch {
    recent.value = []
  } finally {
    recentLoading.value = false
  }
}

function switchRecentFilter(value: RecentFilter): void {
  if (recentFilter.value === value) {
    return
  }
  recentFilter.value = value
  recentTag.value = ''
  void loadRecent()
}

async function exportCsv(type: DashboardExportType): Promise<void> {
  if (!fromDate.value || !toDate.value) {
    ElMessage.warning('请选择日期范围')
    return
  }
  exporting.value = type
  try {
    await downloadDashboardCsv(type, buildRange())
    ElMessage.success('导出已开始')
  } catch (error) {
    showApiError(error, '导出失败')
  } finally {
    exporting.value = ''
  }
}

watch(globalScope, () => {
  if (!globalScope.value) {
    userFilter.value = ''
  }
  void load()
})

watch(serverFilter, () => {
  if (toolFilter.value && !toolOptions.value.includes(toolFilter.value)) {
    toolFilter.value = ''
  }
})

onMounted(() => {
  void loadFilterOptions()
  void load()
})
</script>

<template>
  <div class="page dash">
    <header class="dash__header">
      <div>
        <h1 class="dash__title">数据看板</h1>
        <p class="text-secondary">调用量、延迟、成本与评测趋势，数据按自然日聚合</p>
      </div>
      <div class="dash__exports">
        <el-button size="small" type="primary" :disabled="quotaExhausted" @click="router.push('/chat')">
          新建对话
        </el-button>
        <el-button size="small" :loading="exporting === 'usage'" @click="exportCsv('usage')">
          导出用量
        </el-button>
        <el-button size="small" :loading="exporting === 'cost'" @click="exportCsv('cost')">
          导出成本
        </el-button>
        <el-button size="small" :loading="exporting === 'tools'" @click="exportCsv('tools')">
          导出工具
        </el-button>
      </div>
    </header>

    <section class="dash__filters">
      <label class="dash__filter">
        <span class="dash__filter-label">开始</span>
        <el-date-picker
          v-model="fromDate"
          type="date"
          value-format="YYYY-MM-DD"
          class="dash__date"
        />
      </label>
      <label class="dash__filter">
        <span class="dash__filter-label">结束</span>
        <el-date-picker v-model="toDate" type="date" value-format="YYYY-MM-DD" class="dash__date" />
      </label>
      <label class="dash__filter">
        <span class="dash__filter-label">路径</span>
        <el-select v-model="routeFilter" class="dash__date">
          <el-option label="全部路径" value="" />
          <el-option label="快速 fast" value="fast" />
          <el-option label="深度 deep" value="deep" />
        </el-select>
      </label>
      <label class="dash__filter">
        <span class="dash__filter-label">模型</span>
        <el-input v-model.trim="modelFilter" class="dash__date" placeholder="全部模型" />
      </label>
      <label v-if="authStore.isAdmin" class="dash__filter">
        <span class="dash__filter-label">用户</span>
        <el-select
          v-model="userFilter"
          class="dash__date"
          :disabled="!globalScope"
          title="仅在全局范围下生效"
        >
          <el-option label="全部用户" value="" />
          <el-option
            v-for="user in userOptions"
            :key="user.id"
            :label="user.nickname || user.username"
            :value="user.id"
          />
        </el-select>
      </label>
      <label class="dash__filter">
        <span class="dash__filter-label">MCP 服务</span>
        <el-select v-model="serverFilter" class="dash__date">
          <el-option label="全部服务" value="" />
          <el-option
            v-for="server in serverOptions"
            :key="server.id"
            :label="server.name"
            :value="server.id"
          />
        </el-select>
      </label>
      <label class="dash__filter">
        <span class="dash__filter-label">工具</span>
        <el-select v-model="toolFilter" class="dash__date">
          <el-option label="全部工具" value="" />
          <el-option v-for="name in toolOptions" :key="name" :label="name" :value="name" />
        </el-select>
      </label>
      <label class="dash__filter">
        <span class="dash__filter-label">数据集</span>
        <el-select v-model="datasetFilter" class="dash__date">
          <el-option label="全部数据集" value="" />
          <el-option
            v-for="dataset in datasetOptions"
            :key="dataset.id"
            :label="dataset.name"
            :value="dataset.id"
          />
        </el-select>
      </label>
      <el-checkbox v-if="authStore.isAdmin" v-model="globalScope">全局范围</el-checkbox>
      <el-button :loading="isLoading('load')" @click="run('load', resetFilters)">重置</el-button>
      <el-button type="primary" :loading="isLoading('load') || loading" @click="run('load', load)">
        查询
      </el-button>
    </section>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <el-alert
      v-if="quotaExhausted"
      type="warning"
      show-icon
      :closable="false"
      title="今日配额已用尽"
      description="当前时间范围内配额使用率已达 100%，新建与发送对话会被拒绝，请等待次日 00:00 自动恢复或联系管理员调整额度。"
    />

    <div v-if="loading" class="dash__hint">加载中…</div>

    <template v-else>
      <section v-if="overview" class="dash__overview">
        <div class="dash-card">
          <span class="dash-card__label">请求量</span>
          <span class="dash-card__value">{{ formatNumber(overview.requests) }}</span>
        </div>
        <div class="dash-card">
          <span class="dash-card__label">成功率</span>
          <span class="dash-card__value">{{ formatPercent(overview.successRate) }}</span>
        </div>
        <div class="dash-card">
          <span class="dash-card__label">平均首字延迟</span>
          <span class="dash-card__value">{{ formatMs(overview.avgFirstTokenMs) }}</span>
        </div>
        <div class="dash-card">
          <span class="dash-card__label">P95 首字延迟</span>
          <span class="dash-card__value">{{ formatMs(overview.p95FirstTokenMs) }}</span>
        </div>
        <div class="dash-card">
          <span class="dash-card__label">总 Token</span>
          <span class="dash-card__value">{{ formatNumber(overview.totalTokens) }}</span>
        </div>
        <div class="dash-card">
          <span class="dash-card__label">成本</span>
          <span class="dash-card__value">{{ formatCost(overview.cost) }}</span>
        </div>
        <div class="dash-card">
          <span class="dash-card__label">活跃用户</span>
          <span class="dash-card__value">{{ formatNumber(overview.activeUsers) }}</span>
        </div>
        <div class="dash-card">
          <span class="dash-card__label">工具调用</span>
          <span class="dash-card__value">{{ formatNumber(overview.toolCalls) }}</span>
        </div>
        <div class="dash-card">
          <span class="dash-card__label">配额使用率</span>
          <span class="dash-card__value">{{ formatPercent(overview.quotaUsedRatio) }}</span>
        </div>
      </section>
      <div v-else class="dash__hint">暂无概览数据</div>

      <section class="dash__section">
        <div class="dash__section-head">
          <h2 class="dash__section-title">最近会话</h2>
          <div class="dash__recent-tools">
            <div class="dash__segmented">
              <button
                v-for="option in RECENT_FILTERS"
                :key="option.value"
                type="button"
                class="dash__segmented-btn"
                :class="{ 'dash__segmented-btn--active': recentFilter === option.value }"
                @click="switchRecentFilter(option.value)"
              >
                {{ option.label }}
              </button>
            </div>
            <el-select v-model="recentSort" class="dash__select" @change="reloadRecent">
              <el-option
                v-for="option in RECENT_SORTS"
                :key="option.value"
                :label="`按${option.label}`"
                :value="option.value"
              />
            </el-select>
            <el-select
              v-if="recentTags.length"
              v-model="recentTag"
              class="dash__select"
              @change="reloadRecent"
            >
              <el-option label="全部标签" value="" />
              <el-option v-for="tag in recentTags" :key="tag" :label="`#${tag}`" :value="tag" />
            </el-select>
            <span v-if="recent.length" class="text-muted">
              已显示 {{ visibleRecent.length }} / {{ filteredRecent.length }}
            </span>
          </div>
        </div>
        <p v-if="recentLoading" class="dash__hint">加载中…</p>
        <div v-else-if="!filteredRecent.length" class="dash__hint">{{ EMPTY_RECENT_HINT }}</div>
        <ul v-else class="dash__recent">
          <li v-for="item in visibleRecent" :key="item.id">
            <button type="button" class="dash__recent-item" @click="router.push(`/chat/${item.id}`)">
              <span class="dash__recent-title">
                <span v-if="item.pinned" class="dash__recent-pin">置顶</span>
                {{ item.title || '未命名会话' }}
              </span>
              <span class="dash__recent-meta text-muted">
                {{ item.messageCount }} 条 · {{ formatDateTime(item.lastMessageAt ?? item.updatedAt) }}
                <span v-if="item.tags?.length" class="dash__recent-tags">
                  <span v-for="tag in item.tags" :key="tag" class="dash__recent-tag">#{{ tag }}</span>
                </span>
              </span>
              <span class="dash__recent-cta">继续对话 →</span>
            </button>
          </li>
        </ul>
        <el-button v-if="hasMoreRecent" size="small" @click="showMoreRecent">
          显示更多（剩余 {{ filteredRecent.length - visibleRecent.length }} 条）
        </el-button>
      </section>

      <section class="dash__section">
        <h2 class="dash__section-title">按日用量</h2>
        <div v-if="!usage.length" class="dash__hint">暂无用量数据</div>
        <template v-else>
          <div class="dash__chart-grid">
            <div class="dash__chart">
              <h3 class="dash__chart-title">请求量与成功率</h3>
              <EChart :option="usageChartOption" :height="300" />
            </div>
            <div class="dash__chart">
              <h3 class="dash__chart-title">首字与总耗时 P95</h3>
              <EChart :option="latencyChartOption" :height="300" />
            </div>
          </div>
          <div class="dash__table-wrap">
            <table class="dash__table">
              <thead>
                <tr>
                  <th>日期</th>
                  <th>路径</th>
                  <th>请求数</th>
                  <th>成功率</th>
                  <th>首字 P50</th>
                  <th>首字 P95</th>
                  <th>耗时 P95</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(item, index) in usage" :key="`${item.date}-${item.route}-${index}`">
                  <td>{{ item.date }}</td>
                  <td>
                    <el-tag size="small" type="info">{{ item.route }}</el-tag>
                  </td>
                  <td class="dash__bar-cell">
                    <div class="dash__bar">
                      <span
                        class="dash__bar-fill"
                        :style="{ width: barWidth(item.requests, usageMax) }"
                      ></span>
                    </div>
                    <span class="dash__bar-value">{{ formatNumber(item.requests) }}</span>
                  </td>
                  <td>{{ formatPercent(item.successRate) }}</td>
                  <td>{{ formatMs(item.firstTokenP50) }}</td>
                  <td>{{ formatMs(item.firstTokenP95) }}</td>
                  <td>{{ formatMs(item.durationP95) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </section>

      <section class="dash__section">
        <h2 class="dash__section-title">成本</h2>
        <div v-if="!cost.length" class="dash__hint">暂无成本数据</div>
        <template v-else>
          <div class="dash__chart-grid">
            <div class="dash__chart">
              <h3 class="dash__chart-title">Token 用量（按模型堆叠）</h3>
              <EChart :option="costChartOption" :height="300" />
            </div>
            <div v-if="globalScope && costUsers.length" class="dash__chart">
              <h3 class="dash__chart-title">成本 Top10 用户</h3>
              <EChart :option="topUserChartOption" :height="300" />
            </div>
          </div>
          <div class="dash__table-wrap">
            <table class="dash__table">
              <thead>
                <tr>
                  <th>日期</th>
                  <th>模型</th>
                  <th>输入 Token</th>
                  <th>输出 Token</th>
                  <th>成本</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(item, index) in cost" :key="`${item.date}-${item.model}-${index}`">
                  <td>{{ item.date }}</td>
                  <td>{{ item.model }}</td>
                  <td>{{ formatNumber(item.inputTokens) }}</td>
                  <td>{{ formatNumber(item.outputTokens) }}</td>
                  <td>{{ formatCost(item.cost) }}</td>
                </tr>
              </tbody>
              <tfoot>
                <tr>
                  <td colspan="4" class="dash__total-label">合计</td>
                  <td class="dash__total-value">{{ formatCost(costTotal) }}</td>
                </tr>
              </tfoot>
            </table>
          </div>
        </template>
      </section>

      <section class="dash__section">
        <h2 class="dash__section-title">工具调用</h2>
        <div v-if="!tools.length" class="dash__hint">暂无工具调用数据</div>
        <template v-else>
          <div class="dash__chart-grid">
            <div class="dash__chart">
              <h3 class="dash__chart-title">调用次数与成功率</h3>
              <EChart :option="toolChartOption" :height="300" />
            </div>
            <div class="dash__chart">
              <h3 class="dash__chart-title">失败原因分布</h3>
              <EChart v-if="toolFailures.length" :option="failureChartOption" :height="300" />
              <div v-else class="dash__chart-empty">暂无失败调用</div>
            </div>
          </div>
          <div class="dash__table-wrap">
            <table class="dash__table">
              <thead>
                <tr>
                  <th>工具</th>
                  <th>调用次数</th>
                  <th>成功率</th>
                  <th>耗时 P95</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in tools" :key="item.toolName">
                  <td class="dash__mono">{{ item.toolName }}</td>
                  <td class="dash__bar-cell">
                    <div class="dash__bar">
                      <span class="dash__bar-fill" :style="{ width: barWidth(item.calls, toolMax) }"></span>
                    </div>
                    <span class="dash__bar-value">{{ formatNumber(item.calls) }}</span>
                  </td>
                  <td>{{ formatPercent(item.successRate) }}</td>
                  <td>{{ formatMs(item.p95DurationMs) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </section>

      <section class="dash__section">
        <h2 class="dash__section-title">评测趋势</h2>
        <div v-if="!trend.length" class="dash__hint">暂无评测运行</div>
        <template v-else>
          <div class="dash__chart">
            <h3 class="dash__chart-title">各版本指标折线（红点为较上一版本劣化）</h3>
            <EChart :option="trendChartOption" :height="320" />
          </div>
          <div class="dash__table-wrap">
            <table class="dash__table">
              <thead>
                <tr>
                  <th>运行</th>
                  <th>时间</th>
                  <th>召回率</th>
                  <th>MRR</th>
                  <th>忠实度</th>
                  <th>相关度</th>
                  <th>劣化项</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in trend" :key="item.runId">
                  <td>{{ item.name }}</td>
                  <td>{{ formatDateTime(item.createdAt) }}</td>
                  <td>{{ formatPercent(item.metrics.recall) }}</td>
                  <td>{{ formatPercent(item.metrics.mrr) }}</td>
                  <td>{{ formatPercent(item.metrics.faithfulness) }}</td>
                  <td>{{ formatPercent(item.metrics.relevancy) }}</td>
                  <td>
                    <template v-if="degradedLabels(item.runId).length">
                      <el-tag
                        v-for="label in degradedLabels(item.runId)"
                        :key="label"
                        type="danger"
                        size="small"
                        class="dash__degraded-tag"
                      >
                        {{ label }}
                      </el-tag>
                    </template>
                    <span v-else class="text-muted">—</span>
                  </td>
                  <td>
                    <el-button size="small" @click="router.push(`/eval/runs/${item.runId}`)">
                      报告
                    </el-button>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </section>
    </template>
  </div>
</template>

<style scoped>
.dash {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.dash__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.dash__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.dash__exports {
  display: flex;
  gap: var(--ah-space-2);
}

.dash__filters {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
  flex-wrap: wrap;
  padding: var(--ah-space-3);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.dash__filter {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.dash__filter-label {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
}

.dash__date {
  --el-date-editor-width: 180px;
  width: 180px;
}

.dash__hint {
  padding: var(--ah-space-8);
  text-align: center;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.dash__overview {
  display: grid;
  /* auto-fit：指标卡数量少于一行容量时撑满整行，避免右侧大片留白 */
  grid-template-columns: repeat(auto-fit, minmax(160px, 1fr));
  gap: var(--ah-space-3);
}

.dash-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  padding: var(--ah-space-3) var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.dash-card__label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.dash-card__value {
  font-size: 20px;
  font-weight: 600;
}

.dash__section {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.dash__section-title {
  font-size: 16px;
  font-weight: 600;
}

.dash__section-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--ah-space-3);
}

.dash__recent {
  list-style: none;
  margin: 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
  gap: var(--ah-space-2);
}

.dash__recent-item {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--ah-space-2) var(--ah-space-3);
  text-align: left;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  cursor: pointer;
  transition: border-color 0.15s ease;
}

.dash__recent-item:hover {
  border-color: var(--ah-color-brand);
}

.dash__recent-title {
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dash__recent-meta {
  font-size: var(--ah-font-size-xs);
}

.dash__recent-tags {
  display: inline-flex;
  gap: 4px;
  margin-left: var(--ah-space-1);
}

.dash__recent-tag {
  color: var(--ah-color-brand);
}

.dash__select {
  width: 160px;
}

.dash__recent-tools {
  display: flex;
  align-items: center;
  gap: var(--ah-space-3);
  flex-wrap: wrap;
}

.dash__segmented {
  display: inline-flex;
  padding: 2px;
  background: var(--ah-color-bg-subtle, var(--ah-color-bg));
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-sm);
}

.dash__segmented-btn {
  padding: 2px 10px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: none;
  border-radius: calc(var(--ah-radius-sm) - 1px);
  cursor: pointer;
}

.dash__segmented-btn--active {
  color: var(--ah-color-brand);
  background: var(--ah-color-card);
  font-weight: 600;
}

.dash__recent-pin {
  display: inline-block;
  margin-right: var(--ah-space-1);
  padding: 0 4px;
  font-size: 10px;
  line-height: 16px;
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  border-radius: var(--ah-radius-sm);
  vertical-align: 1px;
}

.dash__recent-cta {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-brand);
  opacity: 0;
  transition: opacity 0.15s ease;
}

.dash__recent-item:hover .dash__recent-cta,
.dash__recent-item:focus-visible .dash__recent-cta {
  opacity: 1;
}

.dash__chart-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(420px, 1fr));
  gap: var(--ah-space-3);
}

.dash__chart {
  padding: var(--ah-space-3);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.dash__chart-title {
  margin-bottom: var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.dash__chart-empty {
  display: flex;
  align-items: center;
  justify-content: center;
  height: 300px;
  color: var(--ah-color-text-muted);
  font-size: var(--ah-font-size-sm);
}

.dash__degraded-tag {
  margin-right: var(--ah-space-1);
}

.dash__table-wrap {
  overflow-x: auto;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.dash__table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.dash__table th,
.dash__table td {
  padding: var(--ah-space-2) var(--ah-space-3);
  text-align: left;
  border-bottom: 1px solid var(--ah-color-border);
  vertical-align: middle;
}

.dash__table th {
  color: var(--ah-color-text-secondary);
  font-weight: 600;
  white-space: nowrap;
}

.dash__table tbody tr:last-child td {
  border-bottom: none;
}

.dash__table tfoot td {
  border-top: 1px solid var(--ah-color-border);
  border-bottom: none;
  font-weight: 600;
}

.dash__total-label {
  text-align: right;
  color: var(--ah-color-text-secondary);
}

.dash__bar-cell {
  min-width: 180px;
}

.dash__bar {
  display: inline-block;
  width: 120px;
  height: 6px;
  margin-right: var(--ah-space-2);
  border-radius: 999px;
  background: var(--ah-color-border);
  overflow: hidden;
  vertical-align: middle;
}

.dash__bar-fill {
  display: block;
  height: 100%;
  background: var(--ah-color-brand);
}

.dash__bar-value {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.dash__mono {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  word-break: break-all;
}
</style>
