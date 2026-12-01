<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus/es/components/message/index.mjs'
import { ElMessageBox } from 'element-plus/es/components/message-box/index.mjs'
import { MagicStick, Search } from '@element-plus/icons-vue'
import {
  clearMemories,
  deleteMemory,
  downloadMemories,
  getMemorySettings,
  listMemories,
  updateMemorySettings,
} from '@/api/modules/memory'
import type { MemorySort } from '@/api/modules/memory'
import type { MemoryItem, MemorySettings, MemoryType } from '@/types/memory'
import { formatDateTime } from '@/utils/time'
import { showApiError, apiErrorMessage } from '@/utils/errorToast'
import { useActionLoading } from '@/composables/useActionLoading'
import TablePager from '@/components/common/TablePager.vue'

const { run, isLoading, isRowPending } = useActionLoading('memory')

const pageSize = ref(8)

const EXAMPLES = [
  '以后回答先给结论，再补细节',
  '我在用 Vue 3 + Spring Boot 开发 AgentHub',
  '这个项目不要用 Mock，始终走真实链路',
]

const TYPE_META: Array<{ key: MemoryType; label: string; color: string }> = [
  { key: 'preference', label: '偏好', color: 'var(--ah-color-brand)' },
  { key: 'fact', label: '事实', color: 'var(--ah-color-success)' },
  { key: 'constraint', label: '约束', color: 'var(--ah-color-warning)' },
]

const typeLabels: Record<MemoryType, string> = {
  preference: '偏好',
  fact: '事实',
  constraint: '约束',
}

const STEPS = [
  { title: '自然表达', desc: '说出偏好、背景或长期规则' },
  { title: '自动抽取', desc: '每 6 轮一次，同类信息自动去重' },
  { title: '按需注入', desc: '最多 5 条，聊天消息标注「记忆 ×N」' },
]

const router = useRouter()

const settings = ref<MemorySettings>({
  enabled: false,
  itemCount: 0,
  activeCount: 0,
  archivedCount: 0,
  typeCounts: { preference: 0, fact: 0, constraint: 0 },
  lastExtractedAt: null,
  lastUsedAt: null,
})
const settingsLoading = ref(false)
const toggling = ref(false)

const items = ref<MemoryItem[]>([])
const total = ref(0)
const page = ref(1)
const typeFilter = ref<MemoryType | ''>('')
const statusFilter = ref<'active' | 'archived' | ''>('active')
const keyword = ref('')
const sort = ref<MemorySort>('createdAt')
const loading = ref(false)
const errorMessage = ref('')
const expanded = ref<Set<string>>(new Set())
let searchTimer: number | undefined

const hasFilter = computed(
  () => Boolean(typeFilter.value) || Boolean(keyword.value.trim()) || statusFilter.value !== 'active',
)

const typeCounts = computed(() => settings.value.typeCounts ?? {})
const typeTotal = computed(() =>
  TYPE_META.reduce((sum, meta) => sum + (typeCounts.value[meta.key] ?? 0), 0),
)

const typeSegments = computed(() => {
  const totalCount = typeTotal.value
  let cursor = 0
  return TYPE_META.map((meta) => {
    const count = typeCounts.value[meta.key] ?? 0
    const start = totalCount ? (cursor / totalCount) * 100 : 0
    cursor += count
    const end = totalCount ? (cursor / totalCount) * 100 : 0
    return {
      ...meta,
      count,
      percent: totalCount ? Math.round((count / totalCount) * 100) : 0,
      start,
      end,
    }
  })
})

const donutStyle = computed(() => {
  if (!typeTotal.value) {
    return { background: 'var(--ah-color-border)' }
  }
  const segments = typeSegments.value
    .filter((segment) => segment.count > 0)
    .map((segment) => `${segment.color} ${segment.start.toFixed(2)}% ${segment.end.toFixed(2)}%`)
  return { background: `conic-gradient(${segments.join(', ')})` }
})

function isLong(value: string): boolean {
  return value.length > 76
}

async function loadSettings(): Promise<void> {
  settingsLoading.value = true
  try {
    settings.value = await getMemorySettings()
  } catch (error) {
    showApiError(error, '记忆设置加载失败')
  } finally {
    settingsLoading.value = false
  }
}

async function loadItems(): Promise<void> {
  if (!settings.value.enabled) {
    items.value = []
    total.value = 0
    errorMessage.value = ''
    return
  }
  loading.value = true
  errorMessage.value = ''
  try {
    const result = await listMemories({
      type: typeFilter.value || undefined,
      status: statusFilter.value || undefined,
      keyword: keyword.value.trim() || undefined,
      sort: sort.value,
      page: page.value,
      size: pageSize.value,
    })
    items.value = result.items
    total.value = result.total
  } catch (error) {
    errorMessage.value = apiErrorMessage(error, '记忆加载失败')
  } finally {
    loading.value = false
  }
}

async function toggleEnabled(enabled: boolean): Promise<void> {
  toggling.value = true
  try {
    settings.value = await updateMemorySettings(enabled)
    ElMessage.success(enabled ? '已开启长期记忆' : '已关闭长期记忆，已有记忆仍保留')
    page.value = 1
    await loadItems()
  } catch (error) {
    showApiError(error, '设置更新失败')
  } finally {
    toggling.value = false
  }
}

function search(): void {
  page.value = 1
  void loadItems()
}

function handlePageChange(payload: { page: number; size: number }): void {
  page.value = payload.page
  pageSize.value = payload.size
  void run('page', loadItems)
}

function onKeywordInput(): void {
  if (searchTimer) {
    window.clearTimeout(searchTimer)
  }
  searchTimer = window.setTimeout(() => {
    page.value = 1
    void loadItems()
  }, 280)
}

function selectType(value: MemoryType | ''): void {
  typeFilter.value = value
  search()
}

function resetFilters(): void {
  typeFilter.value = ''
  statusFilter.value = 'active'
  keyword.value = ''
  search()
}

function goChat(): void {
  void router.push('/chat')
}

function toggleExpand(id: string): void {
  const next = new Set(expanded.value)
  if (next.has(id)) {
    next.delete(id)
  } else {
    next.add(id)
  }
  expanded.value = next
}

async function copyText(text: string, successTip: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(successTip)
  } catch {
    ElMessage.warning('复制失败，请手动选择文本')
  }
}

async function copyExample(text: string): Promise<void> {
  await copyText(text, '已复制，去对话里发送即可')
}

async function removeItem(item: MemoryItem): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除记忆「${item.value}」？`, '删除记忆', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    await deleteMemory(item.id)
    ElMessage.success('已删除')
    await Promise.all([loadSettings(), loadItems()])
  } catch (error) {
    showApiError(error, '删除失败')
  }
}

async function clearAll(): Promise<void> {
  try {
    await ElMessageBox.confirm('清空后所有长期记忆会被标记删除，确认继续？', '清空记忆', {
      type: 'warning',
      confirmButtonText: '清空',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  try {
    const result = await clearMemories()
    ElMessage.success(`已清空 ${result.deletedCount} 条记忆`)
    await Promise.all([loadSettings(), loadItems()])
  } catch (error) {
    showApiError(error, '清空失败')
  }
}

async function exportMemories(): Promise<void> {
  try {
    await downloadMemories()
    ElMessage.success('导出已开始')
  } catch (error) {
    showApiError(error, '导出失败')
  }
}

onMounted(async () => {
  await loadSettings()
  await loadItems()
})

onBeforeUnmount(() => {
  if (searchTimer) {
    window.clearTimeout(searchTimer)
  }
})
</script>

<template>
  <div class="page memory">
    <header class="memory-hero">
      <div>
        <h1 class="memory-hero__title">记忆管理</h1>
        <p class="memory-hero__desc">
          让助手跨会话记住你的偏好、背景和红线，下次对话自动生效，不用重复交代。
        </p>
      </div>
      <div class="memory-hero__actions">
        <el-button
          :disabled="!settings.enabled"
          :loading="isLoading('export')"
          @click="run('export', exportMemories)"
        >
          导出 JSON
        </el-button>
        <el-button
          :disabled="!settings.enabled || !settings.itemCount"
          type="danger"
          plain
          :loading="isLoading('clear')"
          @click="run('clear', clearAll)"
        >
          清空记忆
        </el-button>
      </div>
    </header>

    <section class="memory-stats">
      <article class="stat-block">
        <div class="stat-block__head">
          <span class="stat-block__title">长期记忆</span>
          <el-switch
            :model-value="settings.enabled"
            :loading="toggling || settingsLoading"
            @change="toggleEnabled($event as boolean)"
          />
        </div>
        <div class="stat-block__value">
          {{ settings.itemCount }}<em>条</em>
        </div>
        <div class="stat-chips">
          <span class="stat-chip"><strong>{{ settings.activeCount ?? 0 }}</strong> 生效中</span>
          <span class="stat-chip"><strong>{{ settings.archivedCount ?? 0 }}</strong> 已归档</span>
        </div>
      </article>

      <article class="stat-block stat-block--types">
        <div class="memory-donut" :style="donutStyle">
          <div class="memory-donut__hole">
            <strong>{{ typeTotal }}</strong>
            <span>条</span>
          </div>
        </div>
        <ul class="stat-legend">
          <li v-for="segment in typeSegments" :key="segment.key">
            <span class="stat-legend__dot" :style="{ background: segment.color }"></span>
            <span class="stat-legend__label">{{ segment.label }}</span>
            <span class="stat-legend__count">{{ segment.count }}</span>
            <span class="stat-legend__pct">{{ segment.percent }}%</span>
          </li>
        </ul>
      </article>

      <article class="stat-block">
        <span class="stat-block__title">使用情况</span>
        <div class="stat-block__value stat-block__value--sm">
          {{ settings.enabled ? '自动抽取中' : '未开启' }}
        </div>
        <dl class="stat-times">
          <div>
            <dt>最近新增</dt>
            <dd>{{ settings.lastExtractedAt ? formatDateTime(settings.lastExtractedAt) : '—' }}</dd>
          </div>
          <div>
            <dt>最近使用</dt>
            <dd>{{ settings.lastUsedAt ? formatDateTime(settings.lastUsedAt) : '尚未使用' }}</dd>
          </div>
        </dl>
      </article>
    </section>

    <ol class="memory-guide">
      <li v-for="(step, index) in STEPS" :key="step.title">
        <span class="memory-guide__index">{{ index + 1 }}</span>
        <div>
          <strong>{{ step.title }}</strong>
          <p>{{ step.desc }}</p>
        </div>
      </li>
    </ol>

    <el-alert
      v-if="errorMessage"
      :title="errorMessage"
      type="error"
      show-icon
      :closable="false"
    />

    <section v-if="!settings.enabled" class="memory-off">
      <h2 class="memory-off__title">开启后可以做什么</h2>
      <ul class="memory-off__list">
        <li><strong>少说重复话</strong>：回答风格、语言、篇幅一次说清，之后自动沿用。</li>
        <li><strong>记住你的背景</strong>：技术栈、正在做的项目不用每次重新介绍。</li>
        <li><strong>守住长期红线</strong>：「不要用 Mock」这类约束会被持续遵守。</li>
      </ul>
      <p class="memory-off__hint">打开上方开关后，从下一轮对话开始自动抽取。</p>
    </section>

    <template v-else>
      <div class="memory-toolbar">
        <el-input
          v-model="keyword"
          class="memory-search"
          placeholder="搜索记忆内容或分类"
          clearable
          @input="onKeywordInput"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-select v-model="sort" class="memory-toolbar__select" @change="search">
          <el-option label="最新新增" value="createdAt" />
          <el-option label="最近使用" value="lastHit" />
          <el-option label="置信度" value="confidence" />
        </el-select>
        <el-select v-model="statusFilter" class="memory-toolbar__select" @change="search">
          <el-option label="生效中" value="active" />
          <el-option label="已归档" value="archived" />
          <el-option label="全部状态" value="" />
        </el-select>
      </div>

      <div class="memory-tabs">
        <button
          type="button"
          class="memory-tab"
          :class="{ 'is-active': !typeFilter }"
          @click="selectType('')"
        >
          全部 <span>{{ settings.activeCount ?? 0 }}</span>
        </button>
        <button
          v-for="meta in TYPE_META"
          :key="meta.key"
          type="button"
          class="memory-tab"
          :class="{ 'is-active': typeFilter === meta.key }"
          @click="selectType(meta.key)"
        >
          <span class="memory-tab__dot" :style="{ background: meta.color }"></span>
          {{ meta.label }} <span>{{ typeCounts[meta.key] ?? 0 }}</span>
        </button>
        <span class="memory-tabs__total">共 {{ total }} 条</span>
      </div>

      <div v-if="loading && !items.length" class="memory-skeleton">
        <div v-for="n in 4" :key="n" class="memory-skeleton__row"></div>
      </div>

      <div v-else-if="!items.length" class="memory-empty">
        <template v-if="hasFilter">
          <el-icon class="memory-empty__icon"><Search /></el-icon>
          <h3 class="memory-empty__title">没有符合条件的记忆</h3>
          <p class="memory-empty__text">换个类型、状态或关键词再试试。</p>
          <el-button size="small" @click="resetFilters">清除筛选</el-button>
        </template>
        <template v-else>
          <el-icon class="memory-empty__icon"><MagicStick /></el-icon>
          <h3 class="memory-empty__title">还没有记住任何信息</h3>
          <p class="memory-empty__text">
            在对话中说出下面这类内容，最多 6 轮后就会自动出现在这里。点击可直接复制：
          </p>
          <div class="memory-examples">
            <button
              v-for="example in EXAMPLES"
              :key="example"
              type="button"
              class="memory-example"
              @click="copyExample(example)"
            >
              {{ example }}
            </button>
          </div>
          <el-button type="primary" @click="goChat">去对话</el-button>
        </template>
      </div>

      <ul v-else class="memory-list" :class="{ 'is-loading': loading }">
        <li
          v-for="item in items"
          :key="item.id"
          class="memory-card"
          :data-type="item.type"
        >
          <div class="memory-card__aside">
            <span class="memory-card__type">{{ typeLabels[item.type] }}</span>
            <span class="memory-card__key">{{ item.key }}</span>
          </div>

          <div class="memory-card__body">
            <p
              class="memory-card__value"
              :class="{ 'is-clamped': !expanded.has(item.id) && isLong(item.value) }"
            >
              {{ item.value }}
            </p>
            <div class="memory-card__meta">
              <span>{{ item.lastHitAt ? `最近使用 ${formatDateTime(item.lastHitAt)}` : '尚未被使用' }}</span>
              <span class="memory-card__sep">·</span>
              <span>创建于 {{ formatDateTime(item.createdAt) }}</span>
            </div>
          </div>

          <div class="memory-card__side">
            <div class="memory-card__confidence">
              <span class="memory-card__bar">
                <i :style="{ width: `${(item.confidence * 100).toFixed(0)}%` }"></i>
              </span>
              <span>{{ (item.confidence * 100).toFixed(0) }}%</span>
            </div>
            <div class="memory-card__actions">
              <el-button
                v-if="isLong(item.value)"
                text
                size="small"
                :disabled="isRowPending(item.id)"
                @click="toggleExpand(item.id)"
              >
                {{ expanded.has(item.id) ? '收起' : '展开' }}
              </el-button>
              <el-button
                text
                size="small"
                :disabled="isRowPending(item.id)"
                @click="copyText(item.value, '已复制记忆内容')"
              >
                复制
              </el-button>
              <el-button
                text
                size="small"
                type="danger"
                :loading="isLoading('remove', item.id)"
                :disabled="isRowPending(item.id)"
                @click="run('remove', () => removeItem(item), item.id)"
              >
                删除
              </el-button>
            </div>
          </div>
        </li>
      </ul>

      <TablePager
        v-if="total > 0"
        :total="total"
        :page="page"
        :size="pageSize"
        :page-sizes="[8, 16, 32, 64]"
        :disabled="isLoading('page')"
        align="center"
        @change="handlePageChange"
      />
    </template>
  </div>
</template>

<style scoped>
.memory-list,
.stat-legend,
.memory-guide,
.memory-off__list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.stat-times,
.stat-times dd {
  margin: 0;
}

.memory {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-4);
}

.memory-hero {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--ah-space-4);
  flex-wrap: wrap;
}

.memory-hero__title {
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
}

.memory-hero__desc {
  max-width: 680px;
  margin-top: 4px;
  font-size: var(--ah-font-size-sm);
  line-height: 20px;
  color: var(--ah-color-text-secondary);
}

.memory-hero__actions {
  display: flex;
  gap: var(--ah-space-2);
}

/* 顶部横向统计块 */
.memory-stats {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--ah-space-3);
}

.stat-block {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  min-width: 0;
  padding: 14px;
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  box-shadow: var(--ah-shadow-xs);
}

.stat-block__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.stat-block__title {
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
  color: var(--ah-color-text-secondary);
}

.stat-block__value {
  font-size: 26px;
  line-height: 32px;
  font-weight: 600;
}

.stat-block__value em {
  margin-left: 4px;
  font-size: var(--ah-font-size-xs);
  font-style: normal;
  font-weight: 400;
  color: var(--ah-color-text-muted);
}

.stat-block__value--sm {
  font-size: 15px;
  line-height: 22px;
}

.stat-chips {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.stat-chip {
  padding: 3px 10px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  border-radius: var(--ah-radius-full);
}

.stat-chip strong {
  margin-right: 2px;
  font-weight: 600;
  color: var(--ah-color-text);
}

.stat-block--types {
  flex-direction: row;
  align-items: center;
  gap: 10px;
}

.memory-donut {
  position: relative;
  flex: 0 0 auto;
  width: 82px;
  height: 82px;
  border-radius: 50%;
  transition: background 0.3s ease;
}

.memory-donut__hole {
  position: absolute;
  inset: 10px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background: var(--ah-color-card);
  border-radius: 50%;
}

.memory-donut__hole strong {
  font-size: 19px;
  line-height: 22px;
  font-weight: 600;
}

.memory-donut__hole span {
  font-size: 11px;
  color: var(--ah-color-text-muted);
}

.stat-legend {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  flex: 1;
}

.stat-legend li {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: var(--ah-font-size-xs);
}

.stat-legend__dot {
  width: 7px;
  height: 7px;
  flex: 0 0 auto;
  border-radius: var(--ah-radius-full);
}

.stat-legend__label {
  color: var(--ah-color-text-secondary);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.stat-legend__count {
  margin-left: auto;
  flex: 0 0 auto;
  font-weight: 600;
}

.stat-legend__pct {
  min-width: 26px;
  flex: 0 0 auto;
  text-align: right;
  color: var(--ah-color-text-muted);
}

.stat-times {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.stat-times div {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--ah-space-2);
}

.stat-times dt {
  flex: 0 0 auto;
}

.stat-times dd {
  text-align: right;
  color: var(--ah-color-text-secondary);
}

/* 三步说明横向条 */
.memory-guide {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--ah-space-4);
  padding: var(--ah-space-3) var(--ah-space-4);
  background: var(--ah-color-card);
  border-radius: var(--ah-radius-lg);
}

.memory-guide li {
  display: flex;
  align-items: flex-start;
  gap: var(--ah-space-2);
  min-width: 0;
}

.memory-guide__index {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: 0 0 auto;
  width: 20px;
  height: 20px;
  font-size: var(--ah-font-size-xs);
  font-weight: 600;
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  border-radius: var(--ah-radius-full);
}

.memory-guide strong {
  display: block;
  font-size: var(--ah-font-size-sm);
  font-weight: 600;
}

.memory-guide p {
  margin-top: 2px;
  font-size: var(--ah-font-size-xs);
  line-height: 17px;
  color: var(--ah-color-text-muted);
}

.memory-toolbar {
  display: flex;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.memory-search {
  flex: 1;
  min-width: 220px;
}

.memory-toolbar__select {
  width: 148px;
}

.memory-tabs {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
  flex-wrap: wrap;
}

.memory-tab {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 6px 12px;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-full);
  cursor: pointer;
  transition: all 0.15s ease;
}

.memory-tab:hover {
  color: var(--ah-color-text);
  border-color: var(--ah-color-border-strong);
}

.memory-tab.is-active {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  border-color: var(--ah-color-brand);
}

.memory-tab span {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.memory-tab.is-active span {
  color: var(--ah-color-brand);
}

.memory-tab__dot {
  width: 7px;
  height: 7px;
  border-radius: var(--ah-radius-full);
}

.memory-tabs__total {
  margin-left: auto;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.memory-off {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-3);
  padding: var(--ah-space-5);
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.memory-off__title {
  font-size: 16px;
  font-weight: 600;
}

.memory-off__list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  font-size: var(--ah-font-size-sm);
  line-height: 21px;
  color: var(--ah-color-text-secondary);
}

.memory-off__list strong {
  color: var(--ah-color-text);
}

.memory-off__hint {
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.memory-skeleton {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
}

.memory-skeleton__row {
  height: 78px;
  border-radius: var(--ah-radius-lg);
  background: linear-gradient(
    90deg,
    var(--ah-color-card-muted) 25%,
    var(--ah-color-card) 37%,
    var(--ah-color-card-muted) 63%
  );
  background-size: 400% 100%;
  animation: memory-shimmer 1.4s ease infinite;
}

@keyframes memory-shimmer {
  0% {
    background-position: 100% 50%;
  }
  100% {
    background-position: 0 50%;
  }
}

.memory-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--ah-space-2);
  padding: var(--ah-space-8) var(--ah-space-4);
  text-align: center;
  background: var(--ah-color-card);
  border: 1px dashed var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
}

.memory-empty__icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  font-size: 22px;
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  border-radius: var(--ah-radius-full);
}

.memory-empty__title {
  font-size: 16px;
  font-weight: 600;
}

.memory-empty__text {
  max-width: 460px;
  font-size: var(--ah-font-size-sm);
  line-height: 20px;
  color: var(--ah-color-text-secondary);
}

.memory-examples {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-1);
  width: 100%;
  max-width: 460px;
  margin: var(--ah-space-1) 0 var(--ah-space-2);
}

.memory-example {
  padding: 8px 12px;
  text-align: left;
  font-size: var(--ah-font-size-sm);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  border: 1px solid transparent;
  border-radius: var(--ah-radius-md);
  cursor: pointer;
  transition: all 0.15s ease;
}

.memory-example:hover {
  color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
  border-color: var(--ah-color-brand);
}

.memory-list {
  display: flex;
  flex-direction: column;
  gap: var(--ah-space-2);
  transition: opacity 0.15s ease;
}

.memory-list.is-loading {
  opacity: 0.55;
}

/* 横向卡片：类型 / 内容 / 置信度与操作 */
.memory-card {
  --type-color: var(--ah-color-brand);
  --type-soft: var(--ah-color-brand-soft);
  position: relative;
  display: grid;
  grid-template-columns: 132px minmax(0, 1fr) 176px;
  gap: var(--ah-space-4);
  align-items: center;
  padding: var(--ah-space-3) var(--ah-space-4);
  background: var(--ah-color-card);
  border: 1px solid var(--ah-color-border);
  border-radius: var(--ah-radius-lg);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.memory-card::before {
  content: '';
  position: absolute;
  left: 0;
  top: 12px;
  bottom: 12px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--type-color);
  opacity: 0.85;
}

.memory-card:hover {
  border-color: var(--ah-color-border-strong);
  box-shadow: var(--ah-shadow-sm);
}

.memory-card[data-type='preference'] {
  --type-color: var(--ah-color-brand);
  --type-soft: var(--ah-color-brand-soft);
}

.memory-card[data-type='fact'] {
  --type-color: var(--ah-color-success);
  --type-soft: color-mix(in srgb, var(--ah-color-success) 12%, transparent);
}

.memory-card[data-type='constraint'] {
  --type-color: var(--ah-color-warning);
  --type-soft: color-mix(in srgb, var(--ah-color-warning) 14%, transparent);
}

.memory-card__aside {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
}

.memory-card__type {
  padding: 1px 8px;
  font-size: var(--ah-font-size-xs);
  font-weight: 600;
  color: var(--type-color);
  background: var(--type-soft);
  border-radius: var(--ah-radius-full);
}

.memory-card__key {
  font-size: var(--ah-font-size-xs);
  line-height: 16px;
  color: var(--ah-color-text-secondary);
  word-break: break-all;
}

.memory-card__body {
  min-width: 0;
}

.memory-card__value {
  font-size: var(--ah-font-size-sm);
  line-height: 21px;
  color: var(--ah-color-text);
  word-break: break-word;
}

.memory-card__value.is-clamped {
  display: -webkit-box;
  overflow: hidden;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}

.memory-card__meta {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 6px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.memory-card__sep {
  opacity: 0.6;
}

.memory-card__side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: var(--ah-space-2);
}

.memory-card__confidence {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-muted);
}

.memory-card__bar {
  display: inline-block;
  width: 72px;
  height: 5px;
  overflow: hidden;
  background: var(--ah-color-border);
  border-radius: 3px;
}

.memory-card__bar i {
  display: block;
  height: 100%;
  background: var(--type-color);
  border-radius: 3px;
}

.memory-card__actions {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}

@media (max-width: 940px) {
  .memory-stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .memory-stats > :last-child {
    grid-column: 1 / -1;
  }

  .memory-card {
    grid-template-columns: minmax(0, 1fr) auto;
    row-gap: var(--ah-space-2);
  }

  .memory-card__body {
    grid-column: 1 / -1;
    order: 3;
  }

  .memory-card__side {
    align-items: flex-end;
  }

  .memory-guide {
    grid-template-columns: 1fr;
    gap: var(--ah-space-2);
  }
}

@media (max-width: 640px) {
  .memory-stats {
    grid-template-columns: minmax(0, 1fr);
  }

  .memory-stats > :last-child {
    grid-column: auto;
  }

  .memory-toolbar__select {
    flex: 1;
  }
}
</style>
