<script setup lang="ts">
/**
 * Markdown 编辑器：工具栏 + 编写/分栏/预览三态 + 快捷键。
 * 面向叙事与站点正文，支持标题、强调、列表、任务、引用、代码、表格、分割线。
 */
import { computed, nextTick, ref } from 'vue';
import { marked } from 'marked';

const props = withDefaults(
  defineProps<{
    modelValue?: string | null;
    rows?: number;
    maxlength?: number;
    placeholder?: string;
    hint?: string;
  }>(),
  {
    modelValue: '',
    rows: 6,
    maxlength: undefined,
    placeholder: '支持 Markdown：## 标题、**加粗**、- 列表、> 引用、``` 代码块…',
    hint: ''
  }
);

const emit = defineEmits<{
  (e: 'update:modelValue', value: string): void;
}>();

const textarea = ref<HTMLTextAreaElement | null>(null);
const mode = ref<'edit' | 'split' | 'preview'>('edit');

const text = computed(() => props.modelValue ?? '');
const count = computed(() => text.value.length);
const limitLabel = computed(() => (props.maxlength ? `${count.value}/${props.maxlength}` : `${count.value} 字`));

const previewHtml = computed(() => {
  if (!text.value.trim()) {
    return '';
  }
  return marked.parse(text.value, { async: false, gfm: true }) as string;
});

function update(next: string): void {
  emit('update:modelValue', props.maxlength ? next.slice(0, props.maxlength) : next);
}

function focusRange(start: number, end: number): void {
  void nextTick(() => {
    const el = textarea.value;
    if (!el) {
      return;
    }
    el.focus();
    el.setSelectionRange(start, end);
  });
}

function insertText(insert: string, selectFrom = insert.length, selectTo = insert.length): void {
  const el = textarea.value;
  const value = text.value;
  const start = el?.selectionStart ?? value.length;
  const end = el?.selectionEnd ?? value.length;
  update(value.slice(0, start) + insert + value.slice(end));
  focusRange(start + selectFrom, start + selectTo);
}

function wrap(before: string, after: string, placeholder: string): void {
  const el = textarea.value;
  const value = text.value;
  const start = el?.selectionStart ?? value.length;
  const end = el?.selectionEnd ?? value.length;
  const selected = value.slice(start, end) || placeholder;
  update(value.slice(0, start) + before + selected + after + value.slice(end));
  focusRange(start + before.length, start + before.length + selected.length);
}

function prefixLines(prefix: string, numbered = false): void {
  const el = textarea.value;
  const value = text.value;
  const start = el?.selectionStart ?? 0;
  const end = el?.selectionEnd ?? value.length;
  const lineStart = value.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
  const nextBreak = value.indexOf('\n', end);
  const lineEnd = nextBreak === -1 ? value.length : nextBreak;
  const changed = value
    .slice(lineStart, lineEnd)
    .split('\n')
    .map((line, index) => `${numbered ? `${index + 1}. ` : prefix}${line}`)
    .join('\n');
  update(value.slice(0, lineStart) + changed + value.slice(lineEnd));
  focusRange(lineStart, lineStart + changed.length);
}

function insertLink(): void {
  wrap('[', '](https://)', '链接文字');
}

function insertCodeBlock(): void {
  const el = textarea.value;
  const value = text.value;
  const start = el?.selectionStart ?? value.length;
  const end = el?.selectionEnd ?? value.length;
  const selected = value.slice(start, end) || '// code';
  const block = `\n\`\`\`ts\n${selected}\n\`\`\`\n`;
  update(value.slice(0, start) + block + value.slice(end));
  focusRange(start + 6, start + 6 + selected.length);
}

function insertTable(): void {
  insertText(
    '\n| 列 1 | 列 2 |\n| --- | --- |\n| 内容 | 内容 |\n',
    3,
    6
  );
}

function onKeydown(event: KeyboardEvent): void {
  const meta = event.ctrlKey || event.metaKey;
  if (meta && !event.altKey) {
    const key = event.key.toLowerCase();
    if (key === 'b') {
      event.preventDefault();
      wrap('**', '**', '加粗文本');
      return;
    }
    if (key === 'i') {
      event.preventDefault();
      wrap('*', '*', '斜体文本');
      return;
    }
    if (key === 'k') {
      event.preventDefault();
      insertLink();
      return;
    }
  }

  if (event.key === 'Tab') {
    event.preventDefault();
    insertText('  ');
    return;
  }

  if (event.key === 'Enter' && !event.shiftKey) {
    const el = textarea.value;
    const value = text.value;
    if (!el) {
      return;
    }
    const start = el.selectionStart;
    const lineStart = value.lastIndexOf('\n', start - 1) + 1;
    const line = value.slice(lineStart, start);
    const match = /^(\s*)(- \[[ xX]\] |[-*+] |(\d+)\. |> )/.exec(line);
    if (!match) {
      return;
    }
    event.preventDefault();
    if (!line.slice(match[0].length).trim()) {
      const next = value.slice(0, lineStart) + value.slice(start);
      update(next);
      focusRange(lineStart, lineStart);
      return;
    }
    const indent = match[1];
    const marker = match[2];
    const ordered = match[3];
    const nextMarker = ordered
      ? `${Number(ordered) + 1}. `
      : marker.startsWith('- [')
        ? '- [ ] '
        : marker;
    insertText(`\n${indent}${nextMarker}`);
  }
}

function handleInput(event: Event): void {
  update((event.target as HTMLTextAreaElement).value);
}

defineExpose({ focus: () => textarea.value?.focus() });
</script>

<template>
  <div class="md-editor">
    <div class="md-toolbar" role="toolbar" aria-label="Markdown 格式">
      <div class="md-tools">
        <button type="button" title="一级标题" aria-label="一级标题" @click="prefixLines('# ')">H1</button>
        <button type="button" title="二级标题" aria-label="二级标题" @click="prefixLines('## ')">H2</button>
        <button type="button" title="三级标题" aria-label="三级标题" @click="prefixLines('### ')">H3</button>
        <span class="md-divider" aria-hidden="true"></span>
        <button type="button" title="加粗 (Ctrl+B)" aria-label="加粗" @click="wrap('**', '**', '加粗文本')"><strong>B</strong></button>
        <button type="button" title="斜体 (Ctrl+I)" aria-label="斜体" @click="wrap('*', '*', '斜体文本')"><em>I</em></button>
        <button type="button" title="删除线" aria-label="删除线" @click="wrap('~~', '~~', '删除文本')"><s>S</s></button>
        <button type="button" title="行内代码" aria-label="行内代码" @click="wrap('`', '`', 'code')">&lt;/&gt;</button>
        <span class="md-divider" aria-hidden="true"></span>
        <button type="button" title="无序列表" aria-label="无序列表" @click="prefixLines('- ')">•</button>
        <button type="button" title="有序列表" aria-label="有序列表" @click="prefixLines('', true)">1.</button>
        <button type="button" title="任务列表" aria-label="任务列表" @click="prefixLines('- [ ] ')">☑</button>
        <button type="button" title="引用" aria-label="引用" @click="prefixLines('> ')">❝</button>
        <span class="md-divider" aria-hidden="true"></span>
        <button type="button" title="链接 (Ctrl+K)" aria-label="链接" @click="insertLink">链接</button>
        <button type="button" title="代码块" aria-label="代码块" @click="insertCodeBlock">代码</button>
        <button type="button" title="表格" aria-label="表格" @click="insertTable">表格</button>
        <button type="button" title="分割线" aria-label="分割线" @click="insertText('\n---\n')">—</button>
      </div>

      <div class="md-modes" role="group" aria-label="编辑模式">
        <button type="button" :class="{ on: mode === 'edit' }" @click="mode = 'edit'">编写</button>
        <button type="button" :class="{ on: mode === 'split' }" @click="mode = 'split'">分栏</button>
        <button type="button" :class="{ on: mode === 'preview' }" @click="mode = 'preview'">预览</button>
      </div>
    </div>

    <div class="md-body" :class="`mode-${mode}`">
      <textarea
        v-if="mode !== 'preview'"
        ref="textarea"
        class="md-input"
        :value="text"
        :rows="rows"
        :maxlength="maxlength"
        :placeholder="placeholder"
        spellcheck="false"
        @input="handleInput"
        @keydown="onKeydown"
      ></textarea>

      <div v-if="mode !== 'edit'" class="md-preview" :class="{ empty: !previewHtml }">
        <div v-if="previewHtml" v-html="previewHtml"></div>
        <p v-else class="md-empty">还没有内容，左侧写点什么就会在这里出现。</p>
      </div>
    </div>

    <div class="md-foot">
      <small v-if="hint" class="md-hint">{{ hint }}</small>
      <span v-else class="md-hint">Enter 续写列表 · Tab 缩进 · Ctrl/⌘ + B / I / K</span>
      <span class="mono md-count">{{ limitLabel }}</span>
    </div>
  </div>
</template>

<style scoped>
.md-editor {
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--bg-elevated);
  transition: border-color 160ms ease;
}

.md-editor:focus-within {
  border-color: var(--line-strong);
}

.md-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border-bottom: 1px solid var(--line);
  background: var(--surface-2);
}

.md-tools,
.md-modes {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 2px;
}

.md-tools button,
.md-modes button {
  min-width: 26px;
  height: 26px;
  padding: 0 7px;
  border: 1px solid transparent;
  border-radius: 6px;
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-mono);
  font-size: 11px;
  line-height: 1;
  cursor: pointer;
  transition: background 140ms ease, color 140ms ease, border-color 140ms ease;
}

.md-tools button:hover,
.md-modes button:hover {
  background: var(--surface);
  color: var(--ink);
}

.md-tools button:focus-visible,
.md-modes button:focus-visible {
  outline: 2px solid var(--focus);
  outline-offset: 1px;
}

.md-modes button {
  min-width: 40px;
}

.md-modes button.on {
  border-color: var(--line-strong);
  background: var(--surface);
  color: var(--ink);
}

.md-divider {
  width: 1px;
  height: 16px;
  margin-inline: 4px;
  background: var(--line);
}

.md-body {
  display: grid;
  min-height: 0;
}

.md-body.mode-split {
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
}

.md-input {
  width: 100%;
  min-height: 120px;
  padding: 14px 16px;
  border: 0;
  background: transparent;
  color: var(--ink);
  font-family: var(--font-mono);
  font-size: 13px;
  line-height: 1.8;
  resize: vertical;
  outline: none;
}

.md-input::placeholder {
  color: var(--ink-3);
}

.mode-split .md-input {
  resize: none;
  border-right: 1px solid var(--line);
}

.md-preview {
  min-height: 120px;
  max-height: 520px;
  padding: 14px 16px;
  overflow: auto;
  color: var(--ink-2);
  font-size: 14px;
  line-height: 1.8;
}

.mode-split .md-preview {
  border-left: 1px solid transparent;
}

.md-preview.empty {
  display: grid;
  place-items: center;
}

.md-empty {
  color: var(--ink-3);
  font-size: 12px;
}

.md-preview :deep(h1),
.md-preview :deep(h2),
.md-preview :deep(h3),
.md-preview :deep(h4) {
  margin: 1.2em 0 0.5em;
  color: var(--ink);
  line-height: 1.3;
}

.md-preview :deep(h1) {
  font-size: 24px;
}

.md-preview :deep(h2) {
  font-size: 20px;
}

.md-preview :deep(h3) {
  font-size: 16px;
}

.md-preview :deep(p) {
  margin: 0.7em 0;
}

.md-preview :deep(a) {
  color: var(--ink);
  text-decoration: underline;
  text-underline-offset: 3px;
}

.md-preview :deep(ul),
.md-preview :deep(ol) {
  margin: 0.6em 0;
  padding-left: 1.4em;
}

.md-preview :deep(li) {
  margin: 0.25em 0;
}

.md-preview :deep(blockquote) {
  margin: 0.8em 0;
  padding: 4px 0 4px 14px;
  border-left: 2px solid var(--line-strong);
  color: var(--ink-3);
}

.md-preview :deep(code) {
  padding: 2px 5px;
  border-radius: 4px;
  background: color-mix(in srgb, var(--ink) 8%, transparent);
  font-family: var(--font-mono);
  font-size: 0.9em;
}

.md-preview :deep(pre) {
  margin: 0.8em 0;
  padding: 12px 14px;
  overflow: auto;
  border-radius: var(--radius-sm);
  background: var(--surface-2);
}

.md-preview :deep(pre code) {
  padding: 0;
  background: transparent;
}

.md-preview :deep(table) {
  width: 100%;
  margin: 0.8em 0;
  border-collapse: collapse;
  font-size: 13px;
}

.md-preview :deep(th),
.md-preview :deep(td) {
  padding: 7px 10px;
  border: 1px solid var(--line);
  text-align: left;
}

.md-preview :deep(th) {
  background: var(--surface-2);
  color: var(--ink);
}

.md-preview :deep(hr) {
  margin: 1.2em 0;
  border: 0;
  border-top: 1px solid var(--line);
}

.md-preview :deep(img) {
  max-width: 100%;
  border-radius: var(--radius-sm);
}

.md-preview :deep(input[type='checkbox']) {
  margin-right: 6px;
}

.md-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 6px 12px;
  border-top: 1px solid var(--line);
  background: var(--surface-2);
}

.md-hint {
  overflow: hidden;
  color: var(--ink-3);
  font-size: 10px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.md-count {
  flex: none;
  color: var(--ink-3);
  font-size: 10px;
}

@media (max-width: 720px) {
  .md-body.mode-split {
    grid-template-columns: 1fr;
  }

  .mode-split .md-input {
    border-right: 0;
    border-bottom: 1px solid var(--line);
  }
}
</style>
