<script setup lang="ts">
/**
 * 叙事块编辑器：新增/排序/删除块，按类型编辑字段，右侧实时预览。
 * 站点关于页与项目案例页共用。
 */
import { computed } from 'vue';
import type { MediaRef, StoryBlock, StoryBlockType, StoryStat } from '../../api/types';
import StoryRenderer from '../StoryRenderer.vue';
import MarkdownEditor from './MarkdownEditor.vue';
import MediaField from './MediaField.vue';

const props = withDefaults(
  defineProps<{
    modelValue?: StoryBlock[] | null;
    preview?: boolean;
  }>(),
  { modelValue: () => [], preview: false }
);

const emit = defineEmits<{
  (event: 'update:modelValue', value: StoryBlock[]): void;
}>();

const BLOCK_TYPES: Array<{ type: StoryBlockType; label: string }> = [
  { type: 'text', label: '文本' },
  { type: 'image', label: '单图' },
  { type: 'imageText', label: '图文' },
  { type: 'gallery', label: '图库' },
  { type: 'video', label: '视频' },
  { type: 'quote', label: '引言' },
  { type: 'stats', label: '数据' },
  { type: 'cta', label: '行动' },
  { type: 'divider', label: '分隔' }
];

const blocks = computed<StoryBlock[]>(() => props.modelValue ?? []);

function uid(): string {
  return `b${Date.now().toString(36)}${Math.random().toString(36).slice(2, 6)}`;
}

function createBlock(type: StoryBlockType): StoryBlock {
  const base: StoryBlock = { id: uid(), type, tone: 'normal' };
  switch (type) {
    case 'image':
      return { ...base, media: null, layout: 'contained' };
    case 'imageText':
      return { ...base, title: '', text: '', media: null, layout: 'left' };
    case 'gallery':
      return { ...base, items: [{ alt: '' }, { alt: '' }], layout: 'grid' };
    case 'video':
      return { ...base, media: null };
    case 'quote':
      return { ...base, text: '', source: '' };
    case 'stats':
      return { ...base, stats: [{ value: '', label: '' }, { value: '', label: '' }] };
    case 'cta':
      return { ...base, title: '', text: '', url: '' };
    case 'divider':
      return { ...base };
    default:
      return { ...base, text: '' };
  }
}

function commit(next: StoryBlock[]): void {
  emit('update:modelValue', next);
}

function addBlock(type: StoryBlockType): void {
  commit([...blocks.value, createBlock(type)]);
}

function patch(index: number, part: Partial<StoryBlock>): void {
  commit(blocks.value.map((block, position) => (position === index ? { ...block, ...part } : block)));
}

function removeBlock(index: number): void {
  commit(blocks.value.filter((_, position) => position !== index));
}

function moveBlock(index: number, offset: number): void {
  const target = index + offset;
  if (target < 0 || target >= blocks.value.length) {
    return;
  }
  const next = [...blocks.value];
  const [item] = next.splice(index, 1);
  next.splice(target, 0, item);
  commit(next);
}

function changeType(index: number, type: string): void {
  const block = blocks.value[index];
  const next = createBlock(type as StoryBlockType);
  commit(blocks.value.map((item, position) => (position === index
    ? { ...next, id: block.id, tone: block.tone }
    : item)));
}

function setMedia(index: number, media: MediaRef | null): void {
  patch(index, { media });
}

function galleryItems(index: number): MediaRef[] {
  return blocks.value[index].items ?? [];
}

function setGalleryItem(index: number, itemIndex: number, media: MediaRef | null): void {
  const items = [...galleryItems(index)];
  items[itemIndex] = media ?? { alt: '' };
  patch(index, { items });
}

function addGalleryItem(index: number): void {
  const items = [...galleryItems(index), { alt: '' }];
  if (items.length > 9) {
    return;
  }
  patch(index, { items });
}

function removeGalleryItem(index: number, itemIndex: number): void {
  patch(index, { items: galleryItems(index).filter((_, position) => position !== itemIndex) });
}

function statsOf(index: number): StoryStat[] {
  return blocks.value[index].stats ?? [];
}

function setStat(index: number, statIndex: number, part: Partial<StoryStat>): void {
  const stats = statsOf(index).map((stat, position) => (position === statIndex ? { ...stat, ...part } : stat));
  patch(index, { stats });
}

function addStat(index: number): void {
  const stats = [...statsOf(index), { value: '', label: '' }];
  if (stats.length > 4) {
    return;
  }
  patch(index, { stats });
}

function removeStat(index: number, statIndex: number): void {
  patch(index, { stats: statsOf(index).filter((_, position) => position !== statIndex) });
}

function labelOf(type: StoryBlockType): string {
  return BLOCK_TYPES.find((item) => item.type === type)?.label ?? type;
}
</script>

<template>
  <div class="story-editor" :class="{ 'with-preview': preview }">
    <div class="story-editor-main">
      <div class="story-add">
        <span class="story-add-label">添加块</span>
        <button
          v-for="item in BLOCK_TYPES"
          :key="item.type"
          type="button"
          class="story-add-btn"
          @click="addBlock(item.type)"
        >
          + {{ item.label }}
        </button>
      </div>

      <p v-if="!blocks.length" class="story-empty">
        还没有叙事内容。添加「图文」或「单图」，把素材真正放进页面。
      </p>

      <article v-for="(block, index) in blocks" :key="block.id || index" class="story-item">
        <header class="story-item-head">
          <span class="mono story-index">{{ String(index + 1).padStart(2, '0') }}</span>
          <select class="admin-select story-type" :value="block.type" @change="changeType(index, ($event.target as HTMLSelectElement).value)">
            <option v-for="item in BLOCK_TYPES" :key="item.type" :value="item.type">{{ item.label }}</option>
          </select>
          <select
            class="admin-select story-tone"
            :value="block.tone ?? 'normal'"
            @change="patch(index, { tone: ($event.target as HTMLSelectElement).value as StoryBlock['tone'] })"
          >
            <option value="normal">常规</option>
            <option value="muted">弱化</option>
            <option value="accent">强调</option>
          </select>
          <span class="story-tools">
            <button type="button" title="上移" :disabled="index === 0" @click="moveBlock(index, -1)">↑</button>
            <button type="button" title="下移" :disabled="index === blocks.length - 1" @click="moveBlock(index, 1)">↓</button>
            <button type="button" class="danger" title="删除" @click="removeBlock(index)">删除</button>
          </span>
        </header>

        <p class="story-type-hint">{{ labelOf(block.type) }}</p>

        <div v-if="block.type === 'text'" class="story-fields">
          <div class="story-control">
            <span>正文</span>
            <MarkdownEditor
              :model-value="block.text ?? ''"
              :rows="7"
              :maxlength="800"
              hint="支持标题、列表、引用、表格；图片请用「单图」或「图库」块，便于统计使用位置。"
              @update:model-value="patch(index, { text: $event })"
            />
          </div>
        </div>

        <div v-else-if="block.type === 'image'" class="story-fields">
          <MediaField
            :model-value="block.media ?? null"
            media-kind="image"
            label="图片"
            @update:model-value="setMedia(index, $event)"
          />
          <label class="story-control">
            <span>图注（可选）</span>
            <input
              class="admin-input"
              :value="block.text ?? ''"
              maxlength="160"
              placeholder="一句话说明这张图在讲什么"
              @input="patch(index, { text: ($event.target as HTMLInputElement).value })"
            />
          </label>
          <label class="story-control">
            <span>版式</span>
            <select
              class="admin-select"
              :value="block.layout ?? 'contained'"
              @change="patch(index, { layout: ($event.target as HTMLSelectElement).value as StoryBlock['layout'] })"
            >
              <option value="contained">容器内</option>
              <option value="full">全幅出血</option>
            </select>
          </label>
        </div>

        <div v-else-if="block.type === 'imageText'" class="story-fields">
          <div class="story-row">
            <label class="story-control">
              <span>小标题</span>
              <input
                class="admin-input"
                :value="block.title ?? ''"
                maxlength="60"
                @input="patch(index, { title: ($event.target as HTMLInputElement).value })"
              />
            </label>
            <label class="story-control">
              <span>图在</span>
              <select
                class="admin-select"
                :value="block.layout ?? 'left'"
                @change="patch(index, { layout: ($event.target as HTMLSelectElement).value as StoryBlock['layout'] })"
              >
                <option value="left">左侧</option>
                <option value="right">右侧</option>
              </select>
            </label>
          </div>
          <div class="story-control">
            <span>正文</span>
            <MarkdownEditor
              :model-value="block.text ?? ''"
              :rows="5"
              hint="支持 Markdown；配图从媒体库选择，避免正文内链图片绕过使用位置统计。"
              @update:model-value="patch(index, { text: $event })"
            />
          </div>
          <MediaField
            :model-value="block.media ?? null"
            media-kind="image"
            label="配图"
            @update:model-value="setMedia(index, $event)"
          />
        </div>

        <div v-else-if="block.type === 'gallery'" class="story-fields">
          <div class="story-row">
            <label class="story-control">
              <span>标题（可选）</span>
              <input
                class="admin-input"
                :value="block.title ?? ''"
                @input="patch(index, { title: ($event.target as HTMLInputElement).value })"
              />
            </label>
            <label class="story-control">
              <span>排列</span>
              <select
                class="admin-select"
                :value="block.layout ?? 'grid'"
                @change="patch(index, { layout: ($event.target as HTMLSelectElement).value as StoryBlock['layout'] })"
              >
                <option value="grid">网格</option>
                <option value="carousel">横向滑动</option>
              </select>
            </label>
          </div>
          <div class="story-gallery-items">
            <div v-for="(item, itemIndex) in galleryItems(index)" :key="itemIndex" class="story-gallery-item">
              <MediaField
                :model-value="item"
                media-kind="image"
                :label="`第 ${itemIndex + 1} 张`"
                @update:model-value="setGalleryItem(index, itemIndex, $event)"
              />
              <button type="button" class="admin-btn admin-btn-danger admin-btn-sm" @click="removeGalleryItem(index, itemIndex)">
                移除
              </button>
            </div>
          </div>
          <button
            type="button"
            class="admin-btn admin-btn-ghost admin-btn-sm"
            :disabled="galleryItems(index).length >= 9"
            @click="addGalleryItem(index)"
          >
            + 添加一张
          </button>
        </div>

        <div v-else-if="block.type === 'video'" class="story-fields">
          <MediaField
            :model-value="block.media ?? null"
            media-kind="any"
            label="视频"
            hint="选择视频素材；封面暂用视频首帧。"
            @update:model-value="setMedia(index, $event)"
          />
        </div>

        <div v-else-if="block.type === 'quote'" class="story-fields">
          <div class="story-control">
            <span>引言</span>
            <MarkdownEditor
              :model-value="block.text ?? ''"
              :rows="3"
              placeholder="一句值得被强调的话，支持 **加粗** 与 *斜体*。"
              @update:model-value="patch(index, { text: $event })"
            />
          </div>
          <label class="story-control">
            <span>出处</span>
            <input
              class="admin-input"
              :value="block.source ?? ''"
              maxlength="80"
              @input="patch(index, { source: ($event.target as HTMLInputElement).value })"
            />
          </label>
        </div>

        <div v-else-if="block.type === 'stats'" class="story-fields">
          <label class="story-control">
            <span>标题（可选）</span>
            <input
              class="admin-input"
              :value="block.title ?? ''"
              @input="patch(index, { title: ($event.target as HTMLInputElement).value })"
            />
          </label>
          <div v-for="(stat, statIndex) in statsOf(index)" :key="statIndex" class="story-stat-row">
            <input
              class="admin-input"
              placeholder="数值，如 12×"
              :value="stat.value"
              @input="setStat(index, statIndex, { value: ($event.target as HTMLInputElement).value })"
            />
            <input
              class="admin-input"
              placeholder="说明，如 稳定性提升"
              :value="stat.label"
              @input="setStat(index, statIndex, { label: ($event.target as HTMLInputElement).value })"
            />
            <button type="button" class="admin-btn admin-btn-danger admin-btn-sm" @click="removeStat(index, statIndex)">
              移除
            </button>
          </div>
          <button
            type="button"
            class="admin-btn admin-btn-ghost admin-btn-sm"
            :disabled="statsOf(index).length >= 4"
            @click="addStat(index)"
          >
            + 添加数据
          </button>
        </div>

        <div v-else-if="block.type === 'cta'" class="story-fields">
          <div class="story-row">
            <label class="story-control">
              <span>标题</span>
              <input
                class="admin-input"
                :value="block.title ?? ''"
                @input="patch(index, { title: ($event.target as HTMLInputElement).value })"
              />
            </label>
            <label class="story-control">
              <span>链接</span>
              <input
                class="admin-input"
                placeholder="https:// 或 /projects"
                :value="block.url ?? ''"
                @input="patch(index, { url: ($event.target as HTMLInputElement).value })"
              />
            </label>
          </div>
          <div class="story-control">
            <span>说明（可选）</span>
            <MarkdownEditor
              :model-value="block.text ?? ''"
              :rows="3"
              @update:model-value="patch(index, { text: $event })"
            />
          </div>
        </div>

        <p v-else class="admin-hint">分隔块无需内容，用于给长叙事换气。</p>
      </article>
    </div>

    <aside v-if="preview" class="story-editor-preview">
      <header class="story-preview-head">
        <span class="mono">实时预览</span>
        <span class="admin-hint">{{ blocks.length }} 块</span>
      </header>
      <div v-if="blocks.length" class="story-preview-body">
        <StoryRenderer :blocks="blocks" />
      </div>
      <p v-else class="admin-hint story-preview-empty">添加叙事块后在这里预览。</p>
    </aside>
  </div>
</template>

<style scoped>
.story-editor {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.story-editor.with-preview {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(320px, 0.85fr);
  align-items: start;
  gap: 18px;
}

.story-editor-main {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}

.story-add {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 10px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
}

.story-add-label {
  margin-right: 4px;
  color: var(--ink-3);
  font-size: 11px;
}

.story-add-btn {
  padding: 4px 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--bg-elevated);
  color: var(--ink-2);
  font-size: 11px;
  transition: border-color 160ms ease, color 160ms ease;
}

.story-add-btn:hover {
  border-color: var(--accent);
  color: var(--ink);
}

.story-empty {
  padding: 28px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--radius-sm);
  color: var(--ink-3);
  font-size: 12px;
  text-align: center;
}

.story-item {
  padding: 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--bg-elevated);
}

.story-item-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.story-index {
  color: var(--ink-3);
  font-size: 10px;
}

.story-type {
  width: 120px;
}

.story-tone {
  width: 96px;
}

.story-tools {
  display: flex;
  gap: 2px;
  margin-left: auto;
}

.story-tools button {
  min-width: 26px;
  height: 24px;
  padding: 0 6px;
  border-radius: 6px;
  color: var(--ink-3);
  font-size: 11px;
}

.story-tools button:hover:not(:disabled) {
  background: var(--hover);
  color: var(--ink);
}

.story-tools button.danger:hover {
  color: var(--danger);
}

.story-tools button:disabled {
  opacity: 0.3;
  pointer-events: none;
}

.story-type-hint {
  margin: 6px 0 10px;
  color: var(--ink-3);
  font-size: 10px;
  letter-spacing: 0.06em;
  text-transform: uppercase;
}

.story-fields {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.story-row {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
}

.story-row > .story-control {
  flex: 1 1 160px;
}

.story-control {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  color: var(--ink-3);
  font-size: 11px;
}

.story-gallery-items {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.story-gallery-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 8px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
}

.story-gallery-item > .media-field {
  flex: 1;
}

.story-stat-row {
  display: flex;
  gap: 8px;
}

.story-stat-row .admin-input:first-child {
  flex: 0 0 130px;
}

.story-editor-preview {
  position: sticky;
  top: 92px;
  max-height: calc(100vh - 120px);
  overflow-y: auto;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--bg-elevated);
}

.story-preview-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 14px;
  border-bottom: 1px solid var(--line);
  color: var(--ink-3);
  font-size: 10px;
  letter-spacing: 0.08em;
  text-transform: uppercase;
}

.story-preview-body {
  padding: 18px 16px 26px;
}

.story-preview-body :deep(.story) {
  gap: 26px;
}

.story-preview-body :deep(.story-image.is-full) {
  width: 100%;
  margin-left: 0;
}

.story-preview-empty {
  padding: 28px 16px;
  text-align: center;
}

@media (max-width: 1080px) {
  .story-editor.with-preview {
    grid-template-columns: 1fr;
  }

  .story-editor-preview {
    position: static;
    max-height: none;
  }
}
</style>
