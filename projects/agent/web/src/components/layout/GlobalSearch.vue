<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Search } from '@element-plus/icons-vue'
import { searchAll, type SearchHit, type SearchHitType, type SearchScope } from '@/api/modules/search'
import { useGlobalSearch } from '@/composables/useGlobalSearch'

const router = useRouter()
const { visible, close } = useGlobalSearch()

const RECENT_KEY = 'agenthub:search:recent'
const RECENT_MAX = 6
const SEARCH_LIMIT = 10

const keyword = ref('')
const scope = ref<SearchScope>('all')
const hits = ref<SearchHit[]>([])
const loading = ref(false)
const activeIndex = ref(0)
const recent = ref<string[]>([])
const inputRef = ref<{ focus?: () => void } | null>(null)
let debounceTimer: number | undefined

const SCOPES: { value: SearchScope; label: string }[] = [
  { value: 'all', label: '全部' },
  { value: 'conversation', label: '会话' },
  { value: 'message', label: '消息' },
  { value: 'document', label: '知识库文档' },
]

const GROUP_LABELS: { type: SearchHitType; label: string }[] = [
  { type: 'conversation', label: '会话' },
  { type: 'message', label: '消息' },
  { type: 'document', label: '知识库文档' },
]

const groups = computed(() =>
  GROUP_LABELS.map((group) => ({
    ...group,
    items: hits.value.filter((hit) => hit.type === group.type),
  })).filter((group) => group.items.length > 0),
)

/** 键盘导航使用的扁平顺序，与分组展示顺序一致 */
const flat = computed(() => groups.value.flatMap((group) => group.items))

const resultCount = computed(() => flat.value.length)

function readRecent(): string[] {
  try {
    const raw = window.localStorage.getItem(RECENT_KEY)
    if (!raw) {
      return []
    }
    const parsed = JSON.parse(raw) as unknown
    return Array.isArray(parsed) ? parsed.filter((item): item is string => typeof item === 'string') : []
  } catch {
    return []
  }
}

function pushRecent(value: string): void {
  const word = value.trim()
  if (!word) {
    return
  }
  const next = [word, ...recent.value.filter((item) => item !== word)].slice(0, RECENT_MAX)
  recent.value = next
  try {
    window.localStorage.setItem(RECENT_KEY, JSON.stringify(next))
  } catch {
    /* 隐私模式下写入失败不影响搜索 */
  }
}

function clearRecent(): void {
  recent.value = []
  try {
    window.localStorage.removeItem(RECENT_KEY)
  } catch {
    /* ignore */
  }
}

async function runSearch(query: string, immediate = false): Promise<void> {
  window.clearTimeout(debounceTimer)
  if (!query) {
    hits.value = []
    loading.value = false
    return
  }
  loading.value = true
  const exec = async () => {
    try {
      const result = await searchAll(query, SEARCH_LIMIT, scope.value)
      // 结果返回时用户可能已改写关键词，丢弃过期响应
      if (query !== keyword.value.trim()) {
        return
      }
      hits.value = result.items
      activeIndex.value = 0
      if (query.length >= 2) {
        pushRecent(query)
      }
    } catch {
      hits.value = []
    } finally {
      if (query === keyword.value.trim()) {
        loading.value = false
      }
    }
  }
  if (immediate) {
    await exec()
  } else {
    debounceTimer = window.setTimeout(() => void exec(), 250)
  }
}

watch(keyword, (value) => {
  void runSearch(value.trim())
})

watch(scope, () => {
  const query = keyword.value.trim()
  if (query) {
    void runSearch(query, true)
  }
})

watch(visible, async (value) => {
  if (!value) {
    return
  }
  keyword.value = ''
  scope.value = 'all'
  hits.value = []
  activeIndex.value = 0
  recent.value = readRecent()
  await nextTick()
  inputRef.value?.focus?.()
})

function move(delta: number): void {
  if (!flat.value.length) {
    return
  }
  activeIndex.value = (activeIndex.value + delta + flat.value.length) % flat.value.length
}

function onKeydown(event: Event): void {
  if (!(event instanceof KeyboardEvent)) {
    return
  }
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    move(1)
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    move(-1)
  } else if (event.key === 'Enter') {
    event.preventDefault()
    pick(flat.value[activeIndex.value])
  }
}

function indexOf(hit: SearchHit): number {
  return flat.value.indexOf(hit)
}

function pick(hit?: SearchHit): void {
  if (!hit) {
    return
  }
  pushRecent(keyword.value)
  close()
  if (hit.type === 'document' && hit.kbId) {
    void router.push(`/knowledge/${hit.kbId}`)
  } else if (hit.conversationId) {
    void router.push(`/chat/${hit.conversationId}`)
  }
}

function useRecent(word: string): void {
  keyword.value = word
  void runSearch(word, true)
}

interface Segment {
  text: string
  mark: boolean
}

/** 按关键词拆分文本，命中片段交给模板渲染为 mark，避免使用 v-html */
function highlight(text: string): Segment[] {
  const source = text ?? ''
  const query = keyword.value.trim()
  if (!query) {
    return [{ text: source, mark: false }]
  }
  const lowerSource = source.toLowerCase()
  const lowerQuery = query.toLowerCase()
  const segments: Segment[] = []
  let cursor = 0
  let index = lowerSource.indexOf(lowerQuery)
  while (index >= 0) {
    if (index > cursor) {
      segments.push({ text: source.slice(cursor, index), mark: false })
    }
    segments.push({ text: source.slice(index, index + query.length), mark: true })
    cursor = index + query.length
    index = lowerSource.indexOf(lowerQuery, cursor)
  }
  if (cursor < source.length) {
    segments.push({ text: source.slice(cursor), mark: false })
  }
  return segments.length ? segments : [{ text: source, mark: false }]
}
</script>

<template>
  <el-dialog
    v-model="visible"
    class="gs-dialog"
    width="560px"
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    top="12vh"
    :show-close="false"
    append-to-body
    @closed="keyword = ''"
  >
    <template #header>
      <div class="gs-head">
        <el-icon :size="16"><Search /></el-icon>
        <div class="gs-search" @keydown="onKeydown">
          <el-input
            ref="inputRef"
            v-model="keyword"
            placeholder="搜索会话、消息、知识库文档…"
            clearable
          />
        </div>
      </div>
      <div class="gs-scopes">
        <button
          v-for="item in SCOPES"
          :key="item.value"
          type="button"
          class="gs-scope"
          :class="{ 'gs-scope--on': scope === item.value }"
          @click="scope = item.value"
        >
          {{ item.label }}
        </button>
      </div>
    </template>

    <div class="gs-body">
      <div v-if="loading" class="gs-hint">搜索中…</div>
      <template v-else-if="!keyword.trim()">
        <div v-if="recent.length" class="gs-recent">
          <div class="gs-recent__head">
            <span>最近搜索</span>
            <button type="button" class="gs-recent__clear" @click="clearRecent">清空</button>
          </div>
          <div class="gs-recent__chips">
            <button
              v-for="word in recent"
              :key="word"
              type="button"
              class="gs-chip"
              @click="useRecent(word)"
            >
              {{ word }}
            </button>
          </div>
        </div>
        <div v-else class="gs-hint">输入关键词开始搜索，Esc 关闭，↑↓ 选择，Enter 打开</div>
      </template>
      <div v-else-if="!flat.length" class="gs-hint">没有匹配结果</div>
      <template v-else>
        <div class="gs-count">共 {{ resultCount }} 条结果</div>
        <section v-for="group in groups" :key="group.type" class="gs-group">
          <h4 class="gs-group__title">{{ group.label }}</h4>
          <button
            v-for="hit in group.items"
            :key="`${hit.type}-${hit.id}`"
            type="button"
            class="gs-item"
            :class="{ 'gs-item--active': indexOf(hit) === activeIndex }"
            @mouseenter="activeIndex = indexOf(hit)"
            @click="pick(hit)"
          >
            <span class="gs-item__title">
              <template v-for="(seg, i) in highlight(hit.title || '未命名')" :key="i">
                <mark v-if="seg.mark" class="gs-mark">{{ seg.text }}</mark>
                <span v-else>{{ seg.text }}</span>
              </template>
            </span>
            <span v-if="hit.snippet" class="gs-item__snippet">
              <template v-for="(seg, i) in highlight(hit.snippet)" :key="i">
                <mark v-if="seg.mark" class="gs-mark">{{ seg.text }}</mark>
                <span v-else>{{ seg.text }}</span>
              </template>
            </span>
          </button>
        </section>
      </template>
    </div>
  </el-dialog>
</template>

<style scoped>
.gs-head {
  display: flex;
  align-items: center;
  gap: var(--ah-space-2);
}

.gs-search {
  flex: 1 1 auto;
  min-width: 0;
}

.gs-scopes {
  display: flex;
  gap: var(--ah-space-1);
  margin-top: var(--ah-space-2);
}

.gs-scope {
  padding: 2px var(--ah-space-2);
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  border: 1px solid transparent;
  border-radius: 999px;
  cursor: pointer;
}

.gs-scope:hover {
  color: var(--ah-color-brand);
}

.gs-scope--on {
  color: var(--ah-color-brand);
  border-color: var(--ah-color-brand);
  background: var(--ah-color-brand-soft);
}

.gs-body {
  max-height: 52vh;
  overflow-y: auto;
}

.gs-hint {
  padding: var(--ah-space-6) 0;
  color: var(--ah-color-text-muted);
  font-size: var(--ah-font-size-sm);
  text-align: center;
}

.gs-count {
  padding: var(--ah-space-1) 0;
  color: var(--ah-color-text-muted);
  font-size: var(--ah-font-size-xs);
}

.gs-recent {
  padding: var(--ah-space-2) 0;
}

.gs-recent__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  color: var(--ah-color-text-muted);
  font-size: var(--ah-font-size-xs);
  margin-bottom: var(--ah-space-2);
}

.gs-recent__clear {
  padding: 0;
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: transparent;
  border: none;
  cursor: pointer;
}

.gs-recent__clear:hover {
  color: var(--ah-color-brand);
}

.gs-recent__chips {
  display: flex;
  flex-wrap: wrap;
  gap: var(--ah-space-1);
}

.gs-chip {
  padding: 2px var(--ah-space-2);
  font-family: inherit;
  font-size: var(--ah-font-size-xs);
  color: var(--ah-color-text-secondary);
  background: var(--ah-color-card-muted);
  border: none;
  border-radius: 999px;
  cursor: pointer;
}

.gs-chip:hover {
  color: var(--ah-color-brand);
}

.gs-group + .gs-group {
  margin-top: var(--ah-space-3);
}

.gs-group__title {
  margin-bottom: var(--ah-space-1);
  color: var(--ah-color-text-muted);
  font-size: var(--ah-font-size-xs);
  font-weight: 500;
}

.gs-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  width: 100%;
  padding: var(--ah-space-2);
  border: none;
  border-radius: var(--ah-radius-md);
  background: transparent;
  color: var(--ah-color-text);
  text-align: left;
  cursor: pointer;
}

.gs-item--active,
.gs-item:hover {
  background: var(--ah-color-card-muted);
}

.gs-item__title {
  font-size: var(--ah-font-size-sm);
  font-weight: 500;
}

.gs-item__snippet {
  overflow: hidden;
  color: var(--ah-color-text-secondary);
  font-size: var(--ah-font-size-xs);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.gs-mark {
  padding: 0 1px;
  color: var(--ah-color-brand);
  font-weight: 600;
  background: var(--ah-color-brand-soft);
  border-radius: 2px;
}
</style>

<style>
/* 对话框被 teleport 到 body，需使用全局样式覆盖内容区内边距 */
.gs-dialog .el-dialog__header {
  margin-right: 0;
  padding-bottom: var(--ah-space-2);
}

.gs-dialog .el-dialog__body {
  padding-top: 0;
}
</style>
