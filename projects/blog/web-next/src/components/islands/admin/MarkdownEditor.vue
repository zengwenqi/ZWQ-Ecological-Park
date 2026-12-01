<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import { call, message } from './useAdminAuth';
import { renderMarkdown } from '@/lib/markdown';

/**
 * 管理台通用富文本 Markdown 编辑器：
 * 工具栏 + 图片/视频上传（MinIO）+ emoji 面板 + 实时预览。
 * 通过 v-model 绑定 Markdown 文本，供文章编辑、页面内容维护等模块复用。
 */
const props = withDefaults(defineProps<{ modelValue: string; placeholder?: string; rows?: number }>(), {
  placeholder: '写下内容…支持图片、视频、emoji',
  rows: 16
});

const emit = defineEmits<{ (e: 'update:modelValue', value: string): void }>();

const mode = ref<'write' | 'preview'>('write');
const editorEl = ref<HTMLTextAreaElement | null>(null);
const imageFileEl = ref<HTMLInputElement | null>(null);
const videoFileEl = ref<HTMLInputElement | null>(null);
const uploading = ref('');
const emojiOpen = ref(false);
const error = ref('');

const previewHtml = computed(() =>
  mode.value === 'preview' && props.modelValue.trim() ? renderMarkdown(props.modelValue).html : ''
);

/** 在光标处插入 Markdown 片段（有选中文字时用于加粗/链接等包裹语法） */
function insertSnippet(snippet: string, wrap?: [string, string]) {
  const el = editorEl.value;
  if (!el) return;
  const start = el.selectionStart;
  const end = el.selectionEnd;
  const selected = props.modelValue.slice(start, end);
  const insertion = wrap ? `${wrap[0]}${selected || ''}${wrap[1]}` : snippet;
  emit('update:modelValue', props.modelValue.slice(0, start) + insertion + props.modelValue.slice(end));
  nextTick(() => {
    el.focus();
    const caret = start + (wrap ? wrap[0].length + selected.length : insertion.length);
    el.setSelectionRange(caret, caret);
  });
}

interface ToolAction {
  key: string;
  label: string;
  title: string;
  wrap?: [string, string];
  block?: string;
}

const tools: ToolAction[] = [
  { key: 'bold', label: 'B', title: '粗体', wrap: ['**', '**'] },
  { key: 'italic', label: 'I', title: '斜体', wrap: ['*', '*'] },
  { key: 'h2', label: 'H2', title: '二级标题', block: '## 标题\n' },
  { key: 'h3', label: 'H3', title: '三级标题', block: '### 小标题\n' },
  { key: 'ul', label: '• 列表', title: '无序列表', block: '- 列表项\n' },
  { key: 'ol', label: '1. 列表', title: '有序列表', block: '1. 列表项\n' },
  { key: 'quote', label: '❝ 引用', title: '引用', block: '> 引用内容\n' },
  { key: 'code', label: '</>', title: '代码块', block: '```js\n// 代码\n```\n' },
  { key: 'link', label: '🔗 链接', title: '链接', wrap: ['[', '](https://)'] },
  { key: 'hr', label: '— 分隔', title: '分隔线', block: '\n---\n' }
];

function applyTool(tool: ToolAction) {
  emojiOpen.value = false;
  if (tool.wrap) insertSnippet('', tool.wrap);
  else if (tool.block) insertSnippet(tool.block);
}

/** emoji 面板：常用表情分组 */
const EMOJI_GROUPS: { name: string; items: string[] }[] = [
  {
    name: '心情',
    items: ['😀', '😄', '😁', '😊', '😍', '🥰', '😂', '🤣', '😉', '😜', '🤔', '😏', '😎', '🥳', '😴', '😭', '😅', '🙃', '😇', '🤗']
  },
  {
    name: '手势',
    items: ['👍', '👎', '👌', '✌️', '🤞', '🙏', '💪', '👀', '🤝', '👋', '☘️', '✨']
  },
  {
    name: '生活',
    items: ['❤️', '💔', '🔥', '⭐', '🌈', '☀️', '🌙', '⛅', '🌸', '🍀', '🎧', '🎵', '📷', '📖', '☕', '🍰', '🍜', '🍺', '🚀', '💡']
  }
];

function insertEmoji(ch: string) {
  insertSnippet(ch);
  emojiOpen.value = false;
}

function onDocClick(e: Event) {
  const target = e.target as HTMLElement;
  if (emojiOpen.value && !target.closest('.a-emoji-anchor')) emojiOpen.value = false;
}

/** 媒体上传：管理员即登录用户，复用 /me/article-media（MinIO） */
async function uploadMedia(file: File): Promise<string> {
  const payload = new FormData();
  payload.append('file', file);
  const data = await call<{ url: string }>('/blog/v1/me/article-media', {
    method: 'POST',
    body: payload
  });
  return data.url;
}

async function pickImage(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  uploading.value = 'image';
  error.value = '';
  try {
    const url = await uploadMedia(file);
    insertSnippet(`\n![${file.name.replace(/\.[^.]+$/, '')}](${url})\n`);
  } catch (e) {
    error.value = message(e, '图片上传失败');
  } finally {
    uploading.value = '';
  }
}

async function pickVideo(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  uploading.value = 'video';
  error.value = '';
  try {
    const url = await uploadMedia(file);
    insertSnippet(`\n@[video](${url})\n`);
  } catch (e) {
    error.value = message(e, '视频上传失败');
  } finally {
    uploading.value = '';
  }
}

onMounted(() => {
  document.addEventListener('click', onDocClick);
});

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick);
});
</script>

<template>
  <div class="a-editor-block">
    <div class="a-editor-bar">
      <div class="a-editor-tools">
        <button
          v-for="tool in tools"
          :key="tool.key"
          type="button"
          class="a-tool-btn"
          :title="tool.title"
          @click="applyTool(tool)"
        >{{ tool.label }}</button>
        <span class="a-tool-sep" aria-hidden="true"></span>
        <button
          type="button"
          class="a-tool-btn a-tool-upload"
          title="上传图片到正文"
          :disabled="uploading === 'image'"
          @click="imageFileEl?.click()"
        >{{ uploading === 'image' ? '图片上传中…' : '🖼 图片' }}</button>
        <button
          type="button"
          class="a-tool-btn a-tool-upload"
          title="上传视频到正文（内嵌播放器）"
          :disabled="uploading === 'video'"
          @click="videoFileEl?.click()"
        >{{ uploading === 'video' ? '视频上传中…' : '🎬 视频' }}</button>
        <div class="a-emoji-anchor">
          <button
            type="button"
            class="a-tool-btn"
            title="插入表情"
            @click="emojiOpen = !emojiOpen"
          >😀 emoji</button>
          <div v-if="emojiOpen" class="a-emoji-pop">
            <div v-for="group in EMOJI_GROUPS" :key="group.name" class="a-emoji-group">
              <p class="a-emoji-name">{{ group.name }}</p>
              <div class="a-emoji-grid">
                <button v-for="ch in group.items" :key="ch" type="button" @click="insertEmoji(ch)">{{ ch }}</button>
              </div>
            </div>
          </div>
        </div>
      </div>
      <div class="a-editor-modes">
        <button type="button" :class="{ active: mode === 'write' }" @click="((mode = 'write'), (emojiOpen = false))">编辑</button>
        <button type="button" :class="{ active: mode === 'preview' }" @click="((mode = 'preview'), (emojiOpen = false))">预览</button>
      </div>
    </div>

    <textarea
      v-show="mode === 'write'"
      ref="editorEl"
      :value="modelValue"
      :rows="rows"
      class="a-textarea a-editor-area"
      :placeholder="placeholder"
      @input="emit('update:modelValue', ($event.target as HTMLTextAreaElement).value)"
    ></textarea>
    <!-- eslint-disable-next-line vue/no-v-html -->
    <div v-if="mode === 'preview'" class="a-editor-preview prose" v-html="previewHtml"></div>
    <p v-if="mode === 'preview' && !modelValue.trim()" class="a-empty a-empty-inline">还没有内容可预览</p>
    <p v-if="error" class="a-dialog-err">{{ error }}</p>

    <input ref="imageFileEl" type="file" accept="image/*" hidden @change="pickImage" />
    <input ref="videoFileEl" type="file" accept="video/*" hidden @change="pickVideo" />
  </div>
</template>
