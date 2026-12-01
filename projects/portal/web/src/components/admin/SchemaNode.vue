<script setup lang="ts">
/**
 * 单个字段渲染器：按 FieldDef.kind 选择控件，repeater / optional 递归自身。
 * 所有写操作直接落到传入的 model 上，父级用 deep watch 判断脏状态。
 */
import { computed, ref } from 'vue';
import {
  cloneItem,
  moveItem,
  type Dict,
  type FieldDef
} from './schema';
import type { MediaRef, StoryBlock } from '../../api/types';
import MarkdownEditor from './MarkdownEditor.vue';
import MediaField from './MediaField.vue';
import StoryEditor from './StoryEditor.vue';

defineOptions({ name: 'SchemaNode' });

const props = withDefaults(
  defineProps<{
    field: FieldDef;
    model: Dict;
    basePath?: string[];
  }>(),
  { basePath: () => [] }
);

const tagInput = ref('');

const spanClass = computed(() => (props.field.span === 'full' ? 'span-full' : ''));
const value = computed(() => props.model[props.field.key]);
const textValue = computed(() => (typeof value.value === 'string' ? value.value : ''));
const isOn = computed(() => value.value === true);

const blocks = computed<StoryBlock[]>(() => {
  const list = props.model[props.field.key];
  return Array.isArray(list) ? (list as StoryBlock[]) : [];
});

const tags = computed<string[]>(() =>
  Array.isArray(props.model[props.field.key]) ? (props.model[props.field.key] as string[]) : []
);

const items = computed<Dict[]>(() =>
  Array.isArray(props.model[props.field.key]) ? (props.model[props.field.key] as Dict[]) : []
);

const atLimit = computed(
  () => Boolean(props.field.maxItems) && items.value.length >= (props.field.maxItems ?? 0)
);

function ensureArray(): Dict[] {
  if (!Array.isArray(props.model[props.field.key])) {
    props.model[props.field.key] = [];
  }
  return props.model[props.field.key] as Dict[];
}

function addItem(): void {
  if (atLimit.value) {
    return;
  }
  ensureArray().push(props.field.factory ? props.field.factory() : {});
}

function duplicateItem(index: number): void {
  const list = ensureArray();
  if (props.field.maxItems && list.length >= props.field.maxItems) {
    return;
  }
  list.splice(index + 1, 0, cloneItem(list[index]));
}

function removeItem(index: number): void {
  ensureArray().splice(index, 1);
}

function move(index: number, offset: number): void {
  moveItem(ensureArray(), index, index + offset);
}

function itemTitle(item: Dict, index: number): string {
  const key = props.field.titleKey;
  const title = key ? item[key] : '';
  if (typeof title === 'string' && title.trim()) {
    return title.trim();
  }
  return `第 ${index + 1} 项`;
}

function addTag(): void {
  const text = tagInput.value.trim();
  if (!text) {
    return;
  }
  const list = Array.isArray(props.model[props.field.key])
    ? (props.model[props.field.key] as string[])
    : (props.model[props.field.key] = [] as string[]);
  if (props.field.maxItems && list.length >= props.field.maxItems) {
    return;
  }
  if (!list.includes(text)) {
    list.push(text);
  }
  tagInput.value = '';
}

function removeTag(index: number): void {
  const list = props.model[props.field.key];
  if (Array.isArray(list)) {
    list.splice(index, 1);
  }
}

function enableOptional(): void {
  props.model[props.field.key] = props.field.factory ? props.field.factory() : {};
}

function clearOptional(): void {
  props.model[props.field.key] = null;
}

function syncColor(event: Event): void {
  props.model[props.field.key] = (event.target as HTMLInputElement).value;
}

function setMedia(media: MediaRef | null): void {
  props.model[props.field.key] = media;
}
</script>

<template>
  <!-- 只读 -->
  <div v-if="field.kind === 'readonly'" class="schema-field" :class="spanClass">
    <span class="schema-label">{{ field.label }}</span>
    <p class="schema-readonly">{{ textValue || '—' }}</p>
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </div>

  <!-- 开关 -->
  <div v-else-if="field.kind === 'switch'" class="schema-field" :class="spanClass">
    <span class="schema-label">{{ field.label }}</span>
    <button
      type="button"
      class="schema-toggle"
      :class="{ on: isOn }"
      role="switch"
      :aria-checked="isOn"
      @click="model[field.key] = !isOn"
    >
      <span class="schema-toggle-track"><span class="schema-toggle-thumb"></span></span>
      <span class="schema-toggle-text">{{ isOn ? '已开启' : '已关闭' }}</span>
    </button>
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </div>

  <!-- 媒体引用 -->
  <div v-else-if="field.kind === 'mediaRef'" class="schema-field" :class="spanClass">
    <MediaField
      :model-value="(model[field.key] as MediaRef | null)"
      :media-kind="field.mediaKind ?? 'any'"
      :label="field.label"
      :hint="field.hint"
      @update:model-value="setMedia"
    />
  </div>

  <!-- 叙事块 -->
  <div v-else-if="field.kind === 'blocks'" class="schema-field span-full">
    <span class="schema-label">
      {{ field.label }}
      <em class="schema-count">{{ blocks.length }}/{{ field.maxItems ?? 30 }}</em>
    </span>
    <StoryEditor :model-value="blocks" @update:model-value="model[field.key] = $event" />
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </div>

  <!-- 标签 -->
  <div v-else-if="field.kind === 'tags'" class="schema-field" :class="spanClass">
    <span class="schema-label">
      {{ field.label }}
      <em v-if="field.maxItems" class="schema-count">{{ tags.length }}/{{ field.maxItems }}</em>
    </span>
    <div v-if="tags.length" class="schema-tags">
      <span v-for="(tag, index) in tags" :key="`${tag}-${index}`" class="schema-tag">
        {{ tag }}
        <button type="button" aria-label="移除" @click="removeTag(index)">×</button>
      </span>
    </div>
    <input
      v-model="tagInput"
      class="admin-input"
      :placeholder="atLimit ? '已达到上限' : (field.placeholder ?? '输入后回车添加')"
      :disabled="atLimit"
      @keydown.enter.prevent="addTag"
      @blur="addTag"
    />
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </div>

  <!-- 可选对象（例如 Hero 的两个按钮） -->
  <div v-else-if="field.kind === 'optional'" class="schema-field" :class="spanClass">
    <span class="schema-label">{{ field.label }}</span>
    <div v-if="!value" class="schema-optional-empty">
      <span>未配置</span>
      <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" @click="enableOptional">
        添加
      </button>
    </div>
    <div v-else class="schema-optional">
      <div class="schema-grid">
        <SchemaNode
          v-for="sub in field.fields"
          :key="sub.key"
          :field="sub"
          :model="value"
          :base-path="[...basePath, field.key]"
        />
      </div>
      <button type="button" class="admin-btn admin-btn-danger admin-btn-sm" @click="clearOptional">
        移除
      </button>
    </div>
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </div>

  <!-- 重复项 -->
  <div v-else-if="field.kind === 'repeater'" class="schema-field span-full">
    <div class="schema-repeater-head">
      <span class="schema-label">
        {{ field.label }}
        <em v-if="field.maxItems" class="schema-count">{{ items.length }}/{{ field.maxItems }}</em>
      </span>
      <button
        type="button"
        class="admin-btn admin-btn-ghost admin-btn-sm"
        :disabled="atLimit"
        @click="addItem"
      >
        + {{ field.addLabel ?? '添加一项' }}
      </button>
    </div>

    <div v-if="items.length" class="schema-repeater">
      <article v-for="(item, index) in items" :key="index" class="schema-item">
        <header class="schema-item-head">
          <span class="schema-item-index mono">{{ String(index + 1).padStart(2, '0') }}</span>
          <span class="schema-item-title">{{ itemTitle(item, index) }}</span>
          <span class="schema-item-tools">
            <button type="button" title="上移" :disabled="index === 0" @click="move(index, -1)">↑</button>
            <button
              type="button"
              title="下移"
              :disabled="index === items.length - 1"
              @click="move(index, 1)"
            >
              ↓
            </button>
            <button type="button" title="复制" @click="duplicateItem(index)">复制</button>
            <button type="button" class="danger" title="删除" @click="removeItem(index)">删除</button>
          </span>
        </header>
        <div class="schema-grid">
          <SchemaNode
            v-for="sub in field.fields"
            :key="sub.key"
            :field="sub"
            :model="item"
            :base-path="[...basePath, field.key, String(index)]"
          />
        </div>
      </article>
    </div>
    <p v-else class="schema-empty">还没有内容，点右上角添加。</p>
  </div>

  <!-- 多行文本 -->
  <label
    v-else-if="field.kind === 'textarea'"
    class="admin-field schema-field"
    :class="spanClass"
  >
    <span>{{ field.label }}</span>
    <textarea
      v-model="model[field.key]"
      class="admin-textarea"
      :rows="field.rows ?? 4"
      :maxlength="field.max"
      :placeholder="field.placeholder"
    ></textarea>
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </label>

  <!-- Markdown -->
  <div v-else-if="field.kind === 'markdown'" class="schema-field" :class="spanClass">
    <span class="schema-label">{{ field.label }}</span>
    <MarkdownEditor
      :model-value="textValue"
      :rows="field.rows ?? 6"
      :maxlength="field.max"
      :placeholder="field.placeholder"
      :hint="field.hint"
      @update:model-value="model[field.key] = $event"
    />
  </div>

  <!-- 下拉 -->
  <label v-else-if="field.kind === 'select'" class="admin-field schema-field" :class="spanClass">
    <span>{{ field.label }}</span>
    <select v-model="model[field.key]" class="admin-select">
      <option v-for="option in field.options ?? []" :key="option.value" :value="option.value">
        {{ option.label }}
      </option>
    </select>
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </label>

  <!-- 颜色 -->
  <div v-else-if="field.kind === 'color'" class="schema-field" :class="spanClass">
    <span class="schema-label">{{ field.label }}</span>
    <div class="schema-color">
      <input
        type="color"
        class="schema-color-picker"
        :value="textValue || '#8ea2ff'"
        @input="syncColor"
      />
      <input v-model="model[field.key]" class="admin-input" maxlength="7" />
    </div>
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </div>

  <!-- 数字 -->
  <label v-else-if="field.kind === 'number'" class="admin-field schema-field" :class="spanClass">
    <span>{{ field.label }}</span>
    <input
      v-model.number="model[field.key]"
      type="number"
      class="admin-input"
      :min="field.min"
      :max="field.max"
    />
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </label>

  <!-- 单行文本 / 日期 -->
  <label v-else class="admin-field schema-field" :class="spanClass">
    <span>{{ field.label }}</span>
    <input
      v-model="model[field.key]"
      :type="field.kind === 'date' ? 'date' : 'text'"
      class="admin-input"
      :maxlength="field.max"
      :placeholder="field.placeholder"
    />
    <small v-if="field.hint" class="schema-hint">{{ field.hint }}</small>
  </label>
</template>

<style scoped>
.schema-field {
  min-width: 0;
}

.schema-field.span-full {
  grid-column: 1 / -1;
}

.schema-label {
  display: flex;
  align-items: center;
  gap: 8px;
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: var(--ink-3);
}

.schema-count {
  padding: 1px 6px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-2);
  font-style: normal;
  letter-spacing: 0;
  text-transform: none;
}

.schema-hint {
  color: var(--ink-3);
  font-size: 11px;
  line-height: 1.55;
}

.schema-readonly {
  padding: 9px 12px;
  border: 1px dashed var(--line-strong);
  border-radius: 10px;
  background: var(--surface-2);
  color: var(--ink-2);
  font-family: var(--font-mono);
  font-size: 13px;
}

.schema-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
}

.schema-toggle {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  width: fit-content;
  padding: 2px 0;
  color: var(--ink-2);
  font-size: 13px;
}

.schema-toggle-track {
  position: relative;
  display: inline-block;
  width: 42px;
  height: 24px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  border: 1px solid var(--line-strong);
  transition: background 220ms ease, border-color 220ms ease;
}

.schema-toggle-thumb {
  position: absolute;
  top: 2px;
  left: 2px;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: var(--ink-3);
  transition: translate 280ms var(--ease-pop), background 180ms ease;
}

.schema-toggle.on .schema-toggle-track {
  background: color-mix(in srgb, var(--accent) 24%, transparent);
  border-color: color-mix(in srgb, var(--accent) 55%, var(--line-strong));
}

.schema-toggle.on .schema-toggle-thumb {
  translate: 18px;
  background: var(--accent);
}

.schema-toggle-text {
  font-size: 12px;
  color: var(--ink-3);
}

.schema-media {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  align-items: flex-start;
}

.schema-media-preview {
  display: grid;
  place-items: center;
  flex: 0 0 180px;
  width: 180px;
  aspect-ratio: 16 / 9;
  overflow: hidden;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-elevated);
}

.schema-media-preview img,
.schema-media-preview video {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.schema-media-empty {
  color: var(--ink-3);
  font-size: 11px;
}

.schema-media-body {
  display: flex;
  flex: 1 1 260px;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.schema-media-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.schema-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding: 4px 0;
}

.schema-tag {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 8px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-full);
  background: var(--surface-2);
  font-size: 12px;
  color: var(--ink-2);
}

.schema-tag button {
  color: var(--ink-3);
  font-size: 13px;
  line-height: 1;
}

.schema-tag button:hover {
  color: var(--danger);
}

.schema-optional,
.schema-optional-empty {
  padding: 12px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
}

.schema-optional-empty {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  color: var(--ink-3);
  font-size: 12px;
}

.schema-optional {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.schema-optional > .admin-btn {
  align-self: flex-start;
}

.schema-repeater-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.schema-repeater {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.schema-item {
  padding: 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--bg-elevated);
  transition: border-color 180ms ease, transform 260ms var(--ease-pop);
}

.schema-item:hover {
  border-color: color-mix(in srgb, var(--accent) 32%, var(--line));
}

.schema-item-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.schema-item-index {
  color: var(--ink-3);
  font-size: 10px;
}

.schema-item-title {
  flex: 1;
  overflow: hidden;
  color: var(--ink-2);
  font-size: 13px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.schema-item-tools {
  display: flex;
  gap: 2px;
}

.schema-item-tools button {
  min-width: 26px;
  height: 24px;
  padding: 0 6px;
  border-radius: 6px;
  color: var(--ink-3);
  font-size: 11px;
  transition: background 160ms ease, color 160ms ease;
}

.schema-item-tools button:hover:not(:disabled) {
  background: var(--hover);
  color: var(--ink);
}

.schema-item-tools button.danger:hover {
  color: var(--danger);
}

.schema-item-tools button:disabled {
  opacity: 0.3;
  pointer-events: none;
}

.schema-empty {
  padding: 18px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--radius-sm);
  color: var(--ink-3);
  font-size: 12px;
  text-align: center;
}

.schema-color {
  display: flex;
  align-items: center;
  gap: 8px;
}

.schema-color-picker {
  width: 42px;
  height: 34px;
  padding: 2px;
  border: 1px solid var(--line-strong);
  border-radius: 8px;
  background: var(--bg-elevated);
  cursor: pointer;
}

.schema-code {
  font-family: var(--font-mono);
  font-size: 13px;
}

@media (max-width: 760px) {
  .schema-grid {
    grid-template-columns: 1fr;
  }

  .schema-media-preview {
    flex-basis: 100%;
    width: 100%;
  }
}
</style>
