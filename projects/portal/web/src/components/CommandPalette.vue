<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import { useRouter } from 'vue-router';
import { apiGet } from '@/api/client';
import type { Project, ProjectsPage } from '@/api/types';
import { pauseSmoothScroll, resumeSmoothScroll } from '@/utils/smoothScroll';

interface CommandEntry {
  id: string;
  label: string;
  hint: string;
  group: string;
  path: string;
  keywords: string;
}

const router = useRouter();

const open = ref(false);
const query = ref('');
const active = ref(0);
const inputRef = ref<HTMLInputElement | null>(null);

const baseEntries: CommandEntry[] = [
  { id: 'home', label: '首页', hint: 'Hero · Now · 时间线', group: '页面', path: '/', keywords: 'home index start' },
  { id: 'projects', label: '项目', hint: '全部作品与状态', group: '页面', path: '/projects', keywords: 'projects work' },
  { id: 'writing', label: '文章', hint: '来自博客的最近更新', group: '页面', path: '/writing', keywords: 'writing blog posts' },
  { id: 'about', label: '关于', hint: '我在做什么', group: '页面', path: '/about', keywords: 'about me profile' },
  { id: 'ecosystem', label: '生态关系图', hint: '项目之间如何连接', group: '探索', path: '/ecosystem', keywords: 'ecosystem map graph' },
  { id: 'now', label: '动态', hint: '正在发生与完整时间线', group: '探索', path: '/now', keywords: 'now timeline status' },
  { id: 'lab', label: '实验室', hint: '技术栈与工作方式', group: '探索', path: '/lab', keywords: 'lab stack tools' }
];

const projectEntries = ref<CommandEntry[]>([]);
let projectsRequested = false;

const results = computed(() => {
  const q = query.value.trim().toLowerCase();
  const all = [...baseEntries, ...projectEntries.value];
  if (!q) {
    return all;
  }
  return all
    .map((entry) => ({ entry, score: scoreEntry(entry, q) }))
    .filter((item) => item.score > 0)
    .sort((a, b) => b.score - a.score)
    .map((item) => item.entry);
});

function scoreEntry(entry: CommandEntry, q: string): number {
  const haystack = `${entry.label} ${entry.hint} ${entry.group} ${entry.keywords}`.toLowerCase();
  const direct = haystack.indexOf(q);
  if (direct !== -1) {
    return 100 - direct;
  }
  // 子序列匹配：允许跳字符输入，例如 "stk" 命中 "stack"
  let cursor = 0;
  for (const char of q) {
    const next = haystack.indexOf(char, cursor);
    if (next === -1) {
      return 0;
    }
    cursor = next + 1;
  }
  return 10;
}

async function loadProjects(): Promise<void> {
  if (projectsRequested) {
    return;
  }
  projectsRequested = true;
  try {
    const page = await apiGet<ProjectsPage>('/projects');
    projectEntries.value = page.items.map((project: Project) => ({
      id: `project-${project.id}`,
      label: project.name,
      hint: project.tagline,
      group: '项目',
      path: `/projects/${project.id}`,
      keywords: [project.id, project.kind, ...project.stack].join(' ')
    }));
  } catch {
    projectsRequested = false;
  }
}

function show(): void {
  if (open.value) {
    return;
  }
  open.value = true;
  query.value = '';
  active.value = 0;
  document.documentElement.classList.add('palette-open');
  pauseSmoothScroll();
  void nextTick(() => inputRef.value?.focus());
  void loadProjects();
}

function hide(): void {
  if (!open.value) {
    return;
  }
  open.value = false;
  document.documentElement.classList.remove('palette-open');
  resumeSmoothScroll();
}

function move(delta: number): void {
  const total = results.value.length;
  if (!total) {
    return;
  }
  active.value = (active.value + delta + total) % total;
  void nextTick(() => {
    document
      .querySelector('.palette-item.is-active')
      ?.scrollIntoView({ block: 'nearest' });
  });
}

function run(entry?: CommandEntry): void {
  if (!entry) {
    return;
  }
  hide();
  void router.push(entry.path);
}

function onKeydown(event: KeyboardEvent): void {
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault();
    if (open.value) {
      hide();
    } else {
      show();
    }
    return;
  }

  if (!open.value) {
    return;
  }

  if (event.key === 'Escape') {
    event.preventDefault();
    hide();
  } else if (event.key === 'ArrowDown') {
    event.preventDefault();
    move(1);
  } else if (event.key === 'ArrowUp') {
    event.preventDefault();
    move(-1);
  } else if (event.key === 'Enter') {
    event.preventDefault();
    run(results.value[active.value]);
  }
}

function onCommandEvent(): void {
  show();
}

watch(query, () => {
  active.value = 0;
});

watch(
  () => router.currentRoute.value.fullPath,
  () => {
    if (open.value) {
      hide();
    }
  }
);

onMounted(() => {
  window.addEventListener('keydown', onKeydown);
  window.addEventListener('portal:command', onCommandEvent);
});

onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown);
  window.removeEventListener('portal:command', onCommandEvent);
  document.documentElement.classList.remove('palette-open');
  resumeSmoothScroll();
});
</script>

<template>
  <Teleport to="body">
    <Transition name="palette">
      <div v-if="open" class="palette-root" role="dialog" aria-modal="true" aria-label="命令面板">
        <div class="palette-scrim" @click="hide"></div>

        <div class="palette-panel">
          <div class="palette-input-row">
            <svg class="search-icon" viewBox="0 0 16 16" width="15" height="15" aria-hidden="true">
              <circle cx="7" cy="7" r="4.6" fill="none" stroke="currentColor" stroke-width="1.4" />
              <path d="M10.4 10.4L14 14" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" />
            </svg>
            <input
              ref="inputRef"
              v-model="query"
              class="palette-input"
              type="text"
              autocomplete="off"
              spellcheck="false"
              placeholder="搜索页面或项目…"
              aria-label="搜索页面或项目"
            />
            <kbd class="palette-kbd">ESC</kbd>
          </div>

          <ul class="palette-list" role="listbox" aria-label="搜索结果">
            <li v-for="(item, index) in results" :key="item.id">
              <button
                type="button"
                class="palette-item"
                :class="{ 'is-active': index === active }"
                role="option"
                :aria-selected="index === active"
                @click="run(item)"
                @mouseenter="active = index"
              >
                <span class="item-main">
                  <span class="item-label">{{ item.label }}</span>
                  <span class="item-hint">{{ item.hint }}</span>
                </span>
                <span class="item-group mono">{{ item.group }}</span>
              </button>
            </li>
            <li v-if="!results.length" class="palette-empty">没有匹配的结果</li>
          </ul>

          <div class="palette-foot">
            <span><kbd>↑</kbd><kbd>↓</kbd> 选择</span>
            <span><kbd>↵</kbd> 打开</span>
            <span><kbd>esc</kbd> 关闭</span>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.palette-root {
  position: fixed;
  inset: 0;
  z-index: 140;
  display: flex;
  justify-content: center;
  align-items: flex-start;
}

.palette-scrim {
  position: absolute;
  inset: 0;
  background: var(--overlay);
  backdrop-filter: blur(6px);
  -webkit-backdrop-filter: blur(6px);
}

.palette-panel {
  position: relative;
  width: min(640px, calc(100vw - 40px));
  margin-top: 14vh;
  overflow: hidden;
  border: 1px solid var(--line-strong);
  border-radius: 16px;
  background: var(--panel);
  box-shadow: var(--shadow-lg);
  backdrop-filter: blur(26px) saturate(140%);
  -webkit-backdrop-filter: blur(26px) saturate(140%);
}

.palette-input-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 16px 18px;
  border-bottom: 1px solid var(--line);
}

.search-icon {
  flex: none;
  color: var(--ink-3);
}

.palette-input {
  flex: 1;
  min-width: 0;
  border: 0;
  background: none;
  color: var(--ink);
  font-family: var(--font-body);
  font-size: 16px;
  outline: none;
}

.palette-input::placeholder {
  color: var(--ink-3);
}

.palette-kbd,
.palette-foot kbd {
  padding: 2px 6px;
  border: 1px solid var(--line-strong);
  border-radius: 5px;
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.06em;
}

.palette-list {
  max-height: min(46vh, 380px);
  overflow-y: auto;
  padding: 6px;
}

.palette-item {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 16px;
  align-items: center;
  width: 100%;
  padding: 10px 12px 10px 14px;
  border-radius: 9px;
  text-align: left;
  transition: background 120ms ease;
}

.palette-item:hover {
  background: var(--hover);
}

.palette-item.is-active {
  background: var(--surface-2);
  box-shadow: inset 2px 0 0 var(--focus);
}

.item-main {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.item-label {
  color: var(--ink);
  font-size: 14px;
  font-weight: 700;
}

.item-hint {
  overflow: hidden;
  color: var(--ink-3);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.item-group {
  color: var(--ink-3);
  font-size: 9px;
}

.palette-empty {
  padding: 30px 16px;
  color: var(--ink-3);
  font-size: 13px;
  text-align: center;
}

.palette-foot {
  display: flex;
  align-items: center;
  gap: 18px;
  padding: 10px 18px;
  border-top: 1px solid var(--line);
  color: var(--ink-3);
  font-size: 11px;
}

.palette-foot span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.palette-enter-active {
  transition: opacity 180ms ease;
}

.palette-leave-active {
  transition: opacity 140ms ease;
}

.palette-enter-from,
.palette-leave-to {
  opacity: 0;
}

.palette-enter-active .palette-panel {
  transition: transform 260ms var(--ease-out), opacity 260ms ease;
}

.palette-enter-from .palette-panel {
  opacity: 0;
  transform: translateY(-10px) scale(0.985);
}

@media (max-width: 640px) {
  .palette-panel {
    width: calc(100vw - 24px);
    margin-top: 10vh;
  }

  .palette-foot {
    display: none;
  }
}
</style>
