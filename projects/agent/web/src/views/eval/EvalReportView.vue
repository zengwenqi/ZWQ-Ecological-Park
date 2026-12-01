<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import {
  compareRuns,
  downloadRunReport,
  getRun,
  listRunResults,
} from '@/api/modules/eval'
import type { EvalReportFormat } from '@/api/modules/eval'
import type {
  EvalCompare,
  EvalCompareCase,
  EvalCompareMetric,
  EvalResult,
  EvalRun,
  EvalRunStatus,
} from '@/types/eval'
import { formatCost, formatDeltaArrow, formatMs, formatPercent } from '@/utils/format'
import { formatDateTime } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

const pageSize = ref(20)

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

const sortedMetrics = computed(() => {
  const rows = compare.value?.metrics ?? []
  const rank = (metric: EvalCompareMetric): number =>
    metricRegressed(metric) ? 0 : metric.delta === 0 ? 2 : 1
  return [...rows].sort((a, b) => rank(a) - rank(b) || Math.abs(b.delta) - Math.abs(a.delta))
})

const sortedChangedCases = computed(() => {
  const rows = compare.value?.changedCases ?? []
  const rank = (item: EvalCompareCase): number =>
    item.change === 'regressed' ? 0 : item.change === 'improved' ? 1 : 2
  return [...rows].sort((a, b) => rank(a) - rank(b) || a.faithfulnessDelta - b.faithfulnessDelta)
})

const route = useRoute()
const router = useRouter()
const { run: runAction, isLoading } = useActionLoading('eval-report')

const runId = computed(() => String(route.params.runId ?? ''))
const baselineId = computed(() =>
  typeof route.query.baseline === 'string' ? route.query.baseline : '',
)

const statusLabels: Record<EvalRunStatus, string> = {
  pending: '排队中',
  running: '运行中',
  completed: '已完成',
  failed: '失败',
  cancelled: '已取消',
}

function statusType(status: EvalRunStatus): 'success' | 'danger' | 'warning' | 'info' {
  if (status === 'completed') return 'success'
  if (status === 'failed') return 'danger'
  if (status === 'running' || status === 'pending') return 'warning'
  return 'info'
}

const run = ref<EvalRun | null>(null)
const runLoading = ref(false)
const errorMessage = ref('')

const results = ref<EvalResult[]>([])
const resultTotal = ref(0)
const resultPage = ref(1)
const resultStatus = ref('')
const resultLoading = ref(false)
const resultError = ref('')

const baselineRun = ref<EvalRun | null>(null)
const compare = ref<EvalCompare | null>(null)
const compareError = ref('')
const compareLoading = ref(false)

const answerResult = ref<EvalResult | null>(null)

const metricCards = computed(() => {
  const metrics = run.value?.metrics
  if (!metrics) {
    return []
  }
  return [
    { key: 'recall', label: '召回率 Recall', value: formatPercent(metrics.recall) },
    { key: 'mrr', label: 'MRR', value: formatPercent(metrics.mrr) },
    { key: 'faithfulness', label: '忠实度', value: formatPercent(metrics.faithfulness) },
    { key: 'relevancy', label: '相关度', value: formatPercent(metrics.relevancy) },
    { key: 'contextPrecision', label: '上下文精度', value: formatPercent(metrics.contextPrecision) },
    { key: 'emptyRate', label: '空回答率', value: formatPercent(metrics.emptyRate) },
    { key: 'citationCoverage', label: '引用覆盖率', value: formatPercent(metrics.citationCoverage) },
    { key: 'avgFirstTokenMs', label: '平均首字延迟', value: formatMs(metrics.avgFirstTokenMs) },
    { key: 'totalCost', label: '总成本', value: formatCost(metrics.totalCost) },
  ]
})

async function loadRun(): Promise<void> {
  if (!runId.value) {
    return
  }
  runLoading.value = true
  errorMessage.value = ''
  try {
    run.value = await getRun(runId.value)
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '评测运行加载失败')
  } finally {
    runLoading.value = false
  }
}

async function loadResults(): Promise<void> {
  if (!runId.value) {
    return
  }
  resultLoading.value = true
  resultError.value = ''
  try {
    const result = await listRunResults(runId.value, {
      status: resultStatus.value || undefined,
      page: resultPage.value,
      size: pageSize.value,
    })
    results.value = result.items
    resultTotal.value = result.total
  } catch (error) {
    resultError.value = apiErrorMessage(error, '评测明细加载失败')
  } finally {
    resultLoading.value = false
  }
}

async function loadBaseline(): Promise<void> {
  compare.value = null
  compareError.value = ''
  baselineRun.value = null
  if (!baselineId.value) {
    return
  }
  compareLoading.value = true
  try {
    const [runResult, compareResult] = await Promise.all([
      getRun(baselineId.value),
      compareRuns(baselineId.value, runId.value),
    ])
    baselineRun.value = runResult
    compare.value = compareResult
  } catch (error) {
    compareError.value = apiErrorMessage(error, '基线对比加载失败')
  } finally {
    compareLoading.value = false
  }
}

function searchResults(): void {
  resultPage.value = 1
  void loadResults()
}

function handlePageChange(payload: { page: number; size: number }): void {
  resultPage.value = payload.page
  pageSize.value = payload.size
  void runAction('page', loadResults)
}

async function exportReport(format: EvalReportFormat): Promise<void> {
  try {
    await downloadRunReport(runId.value, format)
    ElMessage.success('导出已开始')
  } catch (error) {
    showApiError(error, '导出失败')
  }
}

watch(
  [runId, baselineId],
  () => {
    resultPage.value = 1
    resultStatus.value = ''
    void loadRun()
    void loadResults()
    void loadBaseline()
  },
  { immediate: true },
)
</script>

<template>
  <div class="page report">
    <header class="report__header">
      <div>
        <button type="button" class="report__back" @click="router.push('/eval?tab=runs')">
          ← 返回评测中心
        </button>
        <h1 class="report__title">{{ run?.name || '评测报告' }}</h1>
        <p class="text-secondary">
          {{ run ? `${run.datasetName} · 运行 ID ${run.id}` : '评测运行概况与用例明细' }}
        </p>
      </div>
      <div class="report__actions">
        <el-button
          size="small"
          :loading="isLoading('export-json')"
          :disabled="!run || isLoading('export-json')"
          @click="runAction('export-json', () => exportReport('json'))"
        >
          导出 JSON
        </el-button>
        <el-button
          size="small"
          :loading="isLoading('export-csv')"
          :disabled="!run || isLoading('export-csv')"
          @click="runAction('export-csv', () => exportReport('csv'))"
        >
          导出 CSV
        </el-button>
        <el-button
          size="small"
          :loading="isLoading('export-md')"
          :disabled="!run || isLoading('export-md')"
          @click="runAction('export-md', () => exportReport('md'))"
        >
          导出 Markdown
        </el-button>
      </div>
    </header>

    <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

    <div v-if="runLoading" class="report__hint">加载中…</div>

    <template v-else-if="run">
      <section class="report__card">
        <div class="report__summary">
          <div class="report__summary-item">
            <span class="report__summary-label">状态</span>
            <el-tag size="small" :type="statusType(run.status)">
              {{ statusLabels[run.status] }}
            </el-tag>
          </div>
          <div class="report__summary-item">
            <span class="report__summary-label">用例</span>
            <span>{{ run.succeeded }}/{{ run.total }} 成功 · {{ run.failed }} 失败</span>
          </div>
          <div class="report__summary-item">
            <span class="report__summary-label">创建</span>
            <span>{{ formatDateTime(run.createdAt) }}</span>
          </div>
          <div class="report__summary-item">
            <span class="report__summary-label">开始 / 结束</span>
            <span>
              {{ run.startedAt ? formatDateTime(run.startedAt) : '—' }} /
              {{ run.finishedAt ? formatDateTime(run.finishedAt) : '—' }}
            </span>
          </div>
          <div class="report__summary-item">
            <span class="report__summary-label">发起人</span>
            <span>{{ run.createdByName || run.createdBy || '—' }}</span>
          </div>
        </div>
        <div class="report__progress">
          <div class="report__progress-track">
            <span
              class="report__progress-bar"
              :style="{ width: `${Math.min(100, Math.max(0, run.progress))}%` }"
            ></span>
          </div>
          <span class="report__progress-text">进度 {{ run.progress }}%</span>
        </div>
        <el-alert
          v-if="run.errorMessage"
          :title="run.errorMessage"
          type="error"
          show-icon
          :closable="false"
        />
      </section>

      <section class="report__metrics">
        <template v-if="!metricCards.length">
          <div class="report__hint">
            {{ run.status === 'completed' ? '暂无聚合指标' : '评测尚未产生聚合指标' }}
          </div>
        </template>
        <template v-else>
          <div v-for="card in metricCards" :key="card.key" class="metric-card">
            <span class="metric-card__label">{{ card.label }}</span>
            <span class="metric-card__value">{{ card.value }}</span>
          </div>
        </template>
      </section>

      <section v-if="baselineId" class="report__baseline">
        <h2 class="report__section-title">
          与基线对比
          <span class="text-muted">
            {{ baselineRun ? `「${baselineRun.name}」` : baselineId }}
          </span>
        </h2>
        <el-alert
          v-if="compareError"
          :title="compareError"
          type="error"
          show-icon
          :closable="false"
        />
        <div v-else-if="compareLoading" class="report__hint">对比加载中…</div>
        <template v-else-if="compare">
          <div v-if="!compare.metrics.length" class="report__hint">暂无对比指标</div>
          <div v-else class="report__table-wrap">
            <table class="report__table">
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
                  v-for="metric in sortedMetrics"
                  :key="metric.name"
                  :class="{
                    'report__row--significant': metric.significant,
                    'report__row--regressed': metricRegressed(metric),
                  }"
                >
                  <td class="report__mono">{{ metric.name }}</td>
                  <td>{{ formatPercent(metric.base) }}</td>
                  <td>{{ formatPercent(metric.target) }}</td>
                  <td :class="metricRegressed(metric) ? 'report__delta--regressed' : ''">
                    {{ formatDeltaArrow(metric.delta) }}
                  </td>
                  <td class="report__mono">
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

          <h3 class="report__subtitle">变化用例</h3>
          <div v-if="!compare.changedCases.length" class="report__hint">暂无变化用例</div>
          <div v-else class="report__table-wrap report__changed">
            <table class="report__table">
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
                  v-for="item in sortedChangedCases"
                  :key="item.caseId"
                  :class="{ 'report__row--regressed': item.change === 'regressed' }"
                >
                  <td class="report__mono">{{ item.caseKey }}</td>
                  <td :class="item.recallDelta < 0 ? 'report__delta--regressed' : ''">
                    {{ formatDeltaArrow(item.recallDelta) }}
                  </td>
                  <td :class="item.faithfulnessDelta < 0 ? 'report__delta--regressed' : ''">
                    {{ formatDeltaArrow(item.faithfulnessDelta) }}
                  </td>
                  <td :class="item.change === 'regressed' ? 'report__delta--regressed' : ''">
                    {{ changeLabel(item.change) }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </section>

      <section class="report__results">
        <header class="report__results-head">
          <h2 class="report__section-title">结果明细</h2>
          <div class="report__filters">
            <el-select
              v-model="resultStatus"
              class="report__select"
              :disabled="isLoading('refresh')"
              @change="runAction('refresh', searchResults)"
            >
              <el-option label="全部状态" value="" />
              <el-option label="成功" value="success" />
              <el-option label="失败" value="failed" />
            </el-select>
            <el-button
              size="small"
              :loading="isLoading('refresh') || resultLoading"
              @click="runAction('refresh', searchResults)"
            >
              刷新
            </el-button>
          </div>
        </header>

        <el-alert v-if="resultError" :title="resultError" type="error" show-icon :closable="false" />

        <div v-if="resultLoading" class="report__hint">加载中…</div>
        <div v-else-if="!results.length" class="report__hint">暂无结果明细</div>
        <div v-else class="report__table-wrap">
          <table class="report__table">
            <thead>
              <tr>
                <th>用例键</th>
                <th>问题</th>
                <th>状态</th>
                <th>召回</th>
                <th>MRR</th>
                <th>忠实度</th>
                <th>相关度</th>
                <th>上下文精度</th>
                <th>耗时</th>
                <th>Token</th>
                <th>答案</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="item in results" :key="item.caseId">
                <td class="report__mono">{{ item.caseKey }}</td>
                <td class="report__question">
                  <span class="report__question-text" :title="item.question">{{ item.question }}</span>
                </td>
                <td>
                  <el-tag size="small" :type="item.status === 'success' ? 'success' : 'danger'">
                    {{ item.status }}
                  </el-tag>
                  <el-tag v-if="item.judgeFailed" size="small" type="warning">评判失败</el-tag>
                </td>
                <td>{{ formatPercent(item.recall) }}</td>
                <td>{{ formatPercent(item.mrr) }}</td>
                <td>{{ formatPercent(item.faithfulness) }}</td>
                <td>{{ formatPercent(item.relevancy) }}</td>
                <td>{{ formatPercent(item.contextPrecision) }}</td>
                <td>{{ formatMs(item.latencyMs) }}</td>
                <td class="report__mono">{{ item.tokensIn ?? '—' }} / {{ item.tokensOut ?? '—' }}</td>
                <td>
                  <el-button
                    size="small"
                    :disabled="!item.answer && !item.errorCode"
                    @click="answerResult = item"
                  >
                    查看
                  </el-button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <TablePager
          v-if="resultTotal > 0"
          :total="resultTotal"
          :page="resultPage"
          :size="pageSize"
          :page-sizes="[10, 20, 50, 100]"
          :disabled="isLoading('page')"
          @change="handlePageChange"
        />
      </section>
    </template>

    <div v-else class="report__hint">未找到该评测运行</div>

    <div v-if="answerResult" class="modal-mask">
      <div class="modal">
        <h2 class="modal__title">{{ answerResult.caseKey }} · 回答</h2>
        <p class="text-secondary">{{ answerResult.question }}</p>
        <el-alert
          v-if="answerResult.errorCode"
          :title="`错误码：${answerResult.errorCode}`"
          type="error"
          show-icon
          :closable="false"
        />
        <pre class="report__answer">{{ answerResult.answer || '（无回答内容）' }}</pre>
        <div class="modal__actions">
          <el-button @click="answerResult = null">关闭</el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.report {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.report__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.report__back {
  padding: 0;
  margin-bottom: var(--ah-space-1);
  border: none;
  background: transparent;
  color: var(--ah-color-brand);
  font-size: var(--ah-font-size-sm);
  cursor: pointer;
}

.report__title {
  font-size: 22px;
  line-height: 30px;
  font-weight: 600;
  margin-bottom: var(--ah-space-1);
}

.report__actions {
  display: flex;
  gap: var(--ah-space-2);
}

.report__card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.report__summary {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--ah-space-3);
}

.report__summary-item {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  font-size: var(--ah-font-size-sm);
}

.report__summary-label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.report__progress {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.report__progress-track {
  flex: 1;
  height: 6px;
  border-radius: 999px;
  background: var(--ah-color-border);
  overflow: hidden;
}

.report__progress-bar {
  display: block;
  height: 100%;
  background: var(--ah-color-brand);
  transition: width 0.3s ease;
}

.report__progress-text {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
}

.report__metrics {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(170px, 1fr));
  gap: var(--ah-space-3);
}

.metric-card {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  padding: var(--ah-space-3) var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.metric-card__label {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.metric-card__value {
  font-size: 20px;
  font-weight: 600;
}

.report__baseline,
.report__results {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
}

.report__section-title {
  font-size: 16px;
  font-weight: 600;
}

.report__subtitle {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.report__results-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.report__filters {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.report__select {
  width: 160px;
}

.report__hint {
  padding: var(--ah-space-8);
  text-align: center;
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.report__table-wrap {
  overflow-x: auto;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.report__table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--ah-font-size-sm);
}

.report__table th,
.report__table td {
  padding: var(--ah-space-2) var(--ah-space-3);
  text-align: left;
  border-bottom: 1px solid var(--ah-color-border);
  vertical-align: top;
  white-space: nowrap;
}

.report__table th {
  color: var(--ah-color-text-secondary);
  font-weight: 600;
}

.report__table tbody tr:last-child td {
  border-bottom: none;
}

.report__question {
  max-width: 320px;
}

.report__question-text {
  display: block;
  max-width: 320px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.report__mono {
  font-family: var(--ah-font-mono, monospace);
  font-size: var(--ah-font-size-xs);
  word-break: break-all;
}

.report__row--significant {
  background: var(--ah-color-brand-soft);
}

.report__row--regressed {
  background: rgba(220, 38, 38, 0.08);
}

.report__delta--regressed {
  color: var(--ah-color-danger);
  font-weight: 600;
}

.report__changed {
  max-height: 240px;
  overflow: auto;
}

.report__answer {
  max-height: 360px;
  overflow: auto;
  margin: 0;
  padding: var(--ah-space-3);
  background: var(--ah-color-bg);
  border-radius: var(--ah-radius-sm);
  font-family: var(--ah-font-sans);
  font-size: var(--ah-font-size-sm);
  white-space: pre-wrap;
  word-break: break-word;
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
  width: min(680px, calc(100vw - 32px));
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

.modal__actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--ah-space-2);
  margin-top: var(--ah-space-2);
}
</style>
