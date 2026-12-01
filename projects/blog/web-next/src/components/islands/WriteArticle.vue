<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { bootstrap, call, loggedIn, message } from '@/lib/auth';
import { renderMarkdown } from '@/lib/markdown';

/**
 * 图文投稿编辑器（CSDN 式博客）：
 * - Markdown 工具栏 + 实时预览
 * - 图片/视频直接上传 MinIO（/blog/v1/me/article-media）
 * - 视频插入 @[video](url) 语法，正文渲染成内嵌播放器
 * - 封面智能生成：正文第一张图 > 视频首帧截图 > 文字式封面（无需上传）
 */
const router = useRouter();
const booting = ref(true);
const editId = ref('');
const loadingDraft = ref(false);
const title = ref('');
const slug = ref('');
const description = ref('');
const tags = ref('');
const type = ref('article');
const content = ref('');
const submitting = ref(false);
const done = ref(false);
const error = ref('');

const mode = ref<'write' | 'preview'>('write');
const editorEl = ref<HTMLTextAreaElement | null>(null);
const coverFileEl = ref<HTMLInputElement | null>(null);
const imageFileEl = ref<HTMLInputElement | null>(null);
const videoFileEl = ref<HTMLInputElement | null>(null);

const uploadingImage = ref(false);
const uploadingVideo = ref(false);
const capturingFrame = ref(false);
const uploadError = ref('');

/** 手动上传的封面；自动封面由正文推导 */
const manualCover = ref('');
/** 视频首帧截图成功后的封面 */
const videoFrameCover = ref('');

const isEdit = computed(() => Boolean(editId.value));
const wordCount = computed(() => content.value.trim().length);

/** 正文第一张图片（自动封面候选 1） */
const firstImage = computed(() => {
  const md = content.value.match(/!\[[^\]]*\]\(([^)\s]+)\)/);
  if (md) return md[1];
  const html = content.value.match(/<img[^>]+src=["']([^"']+)["']/i);
  return html ? html[1] : '';
});

/** 展示用的封面预览（手动 > 视频首帧 > 正文首图） */
const coverPreview = computed(() => manualCover.value || videoFrameCover.value || firstImage.value);

const coverHint = computed(() => {
  if (manualCover.value) return '已手动指定封面';
  if (videoFrameCover.value) return '已截取视频首帧作为封面';
  if (firstImage.value) return '将使用正文第一张图片作为封面';
  return '正文没有图片时，列表页会生成文字式封面卡';
});

const canSubmit = computed(
  () => title.value.trim().length > 0 && content.value.trim().length > 0 && !submitting.value
);

const preview = computed(() => {
  if (mode.value !== 'preview' || !content.value.trim()) return '';
  return renderMarkdown(content.value).html;
});

function goLogin() {
  router.push(`/login?next=${encodeURIComponent(location.pathname + location.search)}`);
}

/* ---------- 工具栏：在光标处插入 Markdown 片段 ---------- */
interface ToolAction {
  key: string;
  label: string;
  title: string;
  wrap?: [string, string];
  block?: string;
}

const tools: ToolAction[] = [
  { key: 'bold', label: 'B', title: '粗体', wrap: ['**', '**'] },
  { key: 'h2', label: 'H2', title: '二级标题', block: '## 标题\n' },
  { key: 'h3', label: 'H3', title: '三级标题', block: '### 小标题\n' },
  { key: 'ul', label: '• 列表', title: '无序列表', block: '- 列表项\n' },
  { key: 'ol', label: '1. 列表', title: '有序列表', block: '1. 列表项\n' },
  { key: 'quote', label: '❝ 引用', title: '引用', block: '> 引用内容\n' },
  { key: 'code', label: '</> 代码', title: '代码块', block: '```js\n// 代码\n```\n' },
  { key: 'link', label: '🔗 链接', title: '链接', wrap: ['[', '](https://)'] },
  { key: 'hr', label: '— 分隔', title: '分隔线', block: '\n---\n' }
];

function insertSnippet(snippet: string, wrap?: [string, string]) {
  const el = editorEl.value;
  if (!el) return;
  const start = el.selectionStart;
  const end = el.selectionEnd;
  const selected = content.value.slice(start, end);
  const insertion = wrap
    ? `${wrap[0]}${selected || ''}${wrap[1]}`
    : snippet;
  content.value = content.value.slice(0, start) + insertion + content.value.slice(end);
  nextTick(() => {
    el.focus();
    const caret = start + (wrap ? wrap[0].length + selected.length : insertion.length);
    el.setSelectionRange(caret, caret);
  });
}

function applyTool(tool: ToolAction) {
  if (tool.wrap) insertSnippet('', tool.wrap);
  else if (tool.block) insertSnippet(tool.block);
}

/* ---------- 媒体上传（MinIO） ---------- */
async function uploadMedia(file: File): Promise<string> {
  const form = new FormData();
  form.append('file', file);
  const data = await call<{ url: string }>('/blog/v1/me/article-media', {
    method: 'POST',
    body: form
  });
  return data.url;
}

async function pickImage(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  uploadingImage.value = true;
  uploadError.value = '';
  try {
    const url = await uploadMedia(file);
    insertSnippet(`\n![${file.name.replace(/\.[^.]+$/, '')}](${url})\n`);
  } catch (e) {
    uploadError.value = message(e, '图片上传失败');
  } finally {
    uploadingImage.value = false;
  }
}

async function pickVideo(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  uploadingVideo.value = true;
  uploadError.value = '';
  try {
    const url = await uploadMedia(file);
    insertSnippet(`\n@[video](${url})\n`);
    // 上传成功后尝试截取首帧做封面
    void captureFirstFrame(url);
  } catch (e) {
    uploadError.value = message(e, '视频上传失败');
  } finally {
    uploadingVideo.value = false;
  }
}

/** 截取视频首帧：crossOrigin 读取远端视频画到 canvas，再回传成封面图 */
async function captureFirstFrame(videoUrl: string) {
  capturingFrame.value = true;
  try {
    const blob = await new Promise<Blob | null>((resolve) => {
      const video = document.createElement('video');
      video.crossOrigin = 'anonymous';
      video.preload = 'auto';
      video.muted = true;
      video.playsInline = true;
      video.src = videoUrl;
      const cleanup = () => {
        video.src = '';
      };
      video.onloadeddata = () => {
        video.currentTime = Math.min(0.1, (video.duration || 1) / 10);
      };
      video.onseeked = () => {
        try {
          const canvas = document.createElement('canvas');
          canvas.width = video.videoWidth || 640;
          canvas.height = video.videoHeight || 400;
          const ctx = canvas.getContext('2d');
          if (!ctx) return resolve(null);
          ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
          canvas.toBlob((b) => {
            cleanup();
            resolve(b);
          }, 'image/jpeg', 0.86);
        } catch {
          cleanup();
          resolve(null);
        }
      };
      video.onerror = () => {
        cleanup();
        resolve(null);
      };
    });
    if (blob && !manualCover.value && !firstImage.value) {
      const form = new FormData();
      form.append('file', blob, 'video-frame.jpg');
      const data = await call<{ url: string }>('/blog/v1/me/article-media', {
        method: 'POST',
        body: form
      });
      videoFrameCover.value = data.url;
    }
  } catch {
    // 首帧截取失败不影响投稿：正文没有图就走文字式封面
  } finally {
    capturingFrame.value = false;
  }
}

async function pickCover(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  try {
    manualCover.value = await uploadMedia(file);
  } catch (e) {
    uploadError.value = message(e, '封面上传失败');
  }
}

/* ---------- 草稿与提交 ---------- */
async function loadDraft(id: string) {
  loadingDraft.value = true;
  try {
    const data = await call<{
      article: { title: string; slug: string; description: string; type: string; tags: string[]; cover: string };
      contentMd: string;
    }>(`/blog/v1/me/articles/${id}`);
    title.value = data.article.title;
    slug.value = data.article.slug;
    description.value = data.article.description;
    type.value = data.article.type;
    tags.value = (data.article.tags ?? []).join(', ');
    manualCover.value = data.article.cover ?? '';
    content.value = data.contentMd;
  } catch (e) {
    error.value = message(e, '草稿加载失败');
  } finally {
    loadingDraft.value = false;
  }
}

async function submit() {
  if (!canSubmit.value) {
    error.value = '请填写标题和正文';
    return;
  }
  error.value = '';
  submitting.value = true;
  try {
    const payload = {
      title: title.value.trim(),
      slug: slug.value.trim(),
      description: description.value.trim(),
      contentMd: content.value,
      type: type.value,
      tags: tags.value
        .split(/[,，\s]+/)
        .map((tag) => tag.trim())
        .filter(Boolean),
      // 封面优先级：手动 > 视频首帧 > 正文首图（后端兜底）/留空则文字式封面
      cover: manualCover.value || videoFrameCover.value || firstImage.value
    };
    if (editId.value) {
      await call(`/blog/v1/me/articles/${editId.value}`, {
        method: 'PATCH',
        body: JSON.stringify(payload)
      });
    } else {
      await call('/blog/v1/me/articles', {
        method: 'POST',
        body: JSON.stringify(payload)
      });
    }
    done.value = true;
  } catch (e) {
    error.value = message(e, '提交失败');
  } finally {
    submitting.value = false;
  }
}

function reset() {
  done.value = false;
  editId.value = '';
  title.value = '';
  slug.value = '';
  description.value = '';
  tags.value = '';
  manualCover.value = '';
  videoFrameCover.value = '';
  content.value = '';
  mode.value = 'write';
}

onMounted(async () => {
  editId.value = new URLSearchParams(location.search).get('id') ?? '';
  await bootstrap();
  booting.value = false;
  if (loggedIn.value && editId.value) {
    await loadDraft(editId.value);
  }
});
</script>

<template>
  <div class="write">
    <header class="write-head">
      <p class="eyebrow">WRITE</p>
      <h1>{{ isEdit ? '编辑文章' : '图文投稿' }}</h1>
      <p class="sub">
        像写博客一样图文混排：图片视频直接插入正文，自动上传到对象存储；封面会从内容里智能生成。
      </p>
    </header>

    <div v-if="booting || loadingDraft" class="state">正在加载…</div>

    <div v-else-if="!loggedIn" class="gate">
      <p>投稿需要登录后使用。</p>
      <button type="button" class="btn main" @click="goLogin">去登录</button>
    </div>

    <div v-else-if="done" class="gate">
      <p class="done-title">{{ isEdit ? '已重新提交审核' : '已提交审核' }}</p>
      <p>站长通过后会发布到站点，你可以在个人中心查看进度。</p>
      <div class="gate-ops">
        <RouterLink class="btn ghost" to="/me">去个人中心</RouterLink>
        <button type="button" class="btn main" @click="reset">再写一篇</button>
      </div>
    </div>

    <form v-else class="form" @submit.prevent="submit">
      <div class="row two">
        <label class="field">
          <span>标题</span>
          <input v-model="title" type="text" maxlength="200" placeholder="给文章起个名字" />
        </label>
        <label class="field">
          <span>URL 短名（可选）</span>
          <input v-model="slug" type="text" maxlength="140" placeholder="留空自动生成，如 my-first-post" />
        </label>
      </div>

      <div class="row three">
        <label class="field">
          <span>分类</span>
          <select v-model="type">
            <option value="article">长文</option>
            <option value="note">笔记</option>
            <option value="log">日志</option>
          </select>
        </label>
        <label class="field">
          <span>标签</span>
          <input v-model="tags" type="text" placeholder="逗号分隔，最多 8 个" />
        </label>
        <label class="field">
          <span>摘要（可选）</span>
          <input v-model="description" type="text" maxlength="500" placeholder="留空从正文自动截取" />
        </label>
      </div>

      <!-- 封面区：智能生成 + 可选手动指定 -->
      <div class="cover-row">
        <div class="cover-preview">
          <img v-if="coverPreview" :src="coverPreview" alt="封面预览" />
          <div v-else class="cover-text-demo">
            <span>{{ title || '标题' }}</span>
            <span class="demo-sub">{{ coverHint }}</span>
          </div>
        </div>
        <div class="cover-meta">
          <p class="cover-title">文章封面</p>
          <p class="cover-hint">{{ coverHint }}</p>
          <div class="cover-ops">
            <button type="button" class="btn ghost" @click="coverFileEl?.click()">上传封面（可选）</button>
            <button
              v-if="manualCover"
              type="button"
              class="btn ghost danger"
              @click="manualCover = ''"
            >清除手动封面</button>
          </div>
          <input ref="coverFileEl" type="file" accept="image/jpeg,image/png,image/webp,image/gif" hidden @change="pickCover" />
        </div>
      </div>

      <!-- 编辑器：工具栏 + 编辑/预览切换 -->
      <div class="editor">
        <div class="editor-bar">
          <div class="mode-tabs">
            <button type="button" :class="{ active: mode === 'write' }" @click="mode = 'write'">编辑</button>
            <button type="button" :class="{ active: mode === 'preview' }" @click="mode = 'preview'">预览</button>
          </div>
          <div v-if="mode === 'write'" class="tools">
            <button
              v-for="tool in tools"
              :key="tool.key"
              type="button"
              class="tool"
              :title="tool.title"
              @click="applyTool(tool)"
            >{{ tool.label }}</button>
            <span class="tool-sep" aria-hidden="true"></span>
            <button
              type="button"
              class="tool media"
              :disabled="uploadingImage"
              @click="imageFileEl?.click()"
            >{{ uploadingImage ? '图片上传中…' : '🖼 插入图片' }}</button>
            <button
              type="button"
              class="tool media"
              :disabled="uploadingVideo"
              @click="videoFileEl?.click()"
            >{{ uploadingVideo ? '视频上传中…' : '🎬 插入视频' }}</button>
            <input ref="imageFileEl" type="file" accept="image/jpeg,image/png,image/webp,image/gif" hidden @change="pickImage" />
            <input ref="videoFileEl" type="file" accept="video/mp4,video/webm,video/ogg,video/quicktime" hidden @change="pickVideo" />
          </div>
        </div>
        <textarea
          v-show="mode === 'write'"
          ref="editorEl"
          v-model="content"
          rows="20"
          placeholder="从这里开始写正文…&#10;&#10;工具栏可以加粗、插标题、传图片和视频，右侧随时切预览。"
        ></textarea>
        <div v-if="mode === 'preview'" class="preview markdown-body">
          <p v-if="!content.trim()" class="preview-empty">还没有内容，切回编辑开始写吧。</p>
          <!-- eslint-disable-next-line vue/no-v-html -->
          <div v-else v-html="preview"></div>
        </div>
        <div class="editor-foot">
          <span>{{ wordCount }} 字</span>
          <span v-if="capturingFrame">正在截取视频首帧做封面…</span>
          <span v-else-if="uploadError" class="up-err">{{ uploadError }}</span>
        </div>
      </div>

      <p v-if="error" class="err">{{ error }}</p>

      <div class="ops">
        <span class="hint">提交后进入 review 状态，站长审核通过即发布；图片视频已实时保存到对象存储。</span>
        <button type="submit" class="btn main" :disabled="!canSubmit">
          {{ submitting ? '提交中…' : isEdit ? '保存并重新提交' : '提交审核' }}
        </button>
      </div>
    </form>
  </div>
</template>

<style scoped>
.write {
  max-width: 960px;
  margin-inline: auto;
  padding: var(--sp-2) 0 var(--sp-7);
}

.eyebrow {
  margin: 0 0 8px;
  font-family: var(--font-ui);
  font-size: 11px;
  letter-spacing: 6px;
  color: var(--ink-3);
}

.write-head h1 {
  font-size: 32px;
  letter-spacing: 2px;
}

.sub {
  margin: 10px 0 0;
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.8;
  color: var(--ink-2);
}

.state,
.gate {
  margin-top: var(--sp-5);
  padding: var(--sp-6);
  border: 1px dashed var(--line-dash);
  border-radius: var(--radius-lg);
  background: var(--surface);
  text-align: center;
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink-2);
}

.gate p {
  margin: 0 0 10px;
  line-height: 1.8;
}

.done-title {
  font-family: var(--font-title);
  font-size: 20px;
  color: var(--ink);
}

.gate-ops {
  display: flex;
  justify-content: center;
  gap: 10px;
}

.form {
  margin-top: var(--sp-5);
  display: grid;
  gap: var(--sp-4);
}

.row {
  display: grid;
  gap: var(--sp-3);
}

.row.two {
  grid-template-columns: 1fr 1fr;
}

.row.three {
  grid-template-columns: 130px 1fr 1.4fr;
}

.field {
  display: grid;
  gap: 6px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-2);
}

.field input,
.field select {
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  color: var(--ink);
  font-family: var(--font-ui);
  font-size: 13px;
  line-height: 1.7;
  outline: none;
  transition: border-color 140ms linear;
}

.field input:focus,
.field select:focus {
  border-color: var(--brand);
}

/* ---------- 封面行 ---------- */
.cover-row {
  display: flex;
  gap: var(--sp-4);
  padding: var(--sp-4);
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}
.cover-preview {
  flex: 0 0 208px;
  aspect-ratio: 16 / 10;
  border-radius: var(--radius-sm);
  overflow: hidden;
  background: var(--surface-2);
  display: grid;
  place-items: center;
}
.cover-preview img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.cover-text-demo {
  display: grid;
  gap: 8px;
  padding: 14px 16px;
  width: 100%;
  height: 100%;
  align-content: center;
  background: linear-gradient(135deg, #1f2a44, #3a506b);
  color: #fff;
  font-family: var(--font-title);
  font-size: 15px;
  line-height: 1.4;
}
.demo-sub {
  font-family: var(--font-ui);
  font-size: 10.5px;
  opacity: 0.75;
}
.cover-meta {
  flex: 1;
  min-width: 0;
  display: grid;
  gap: 8px;
  align-content: start;
}
.cover-title {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 13px;
  color: var(--ink);
}
.cover-hint {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 12px;
  line-height: 1.7;
  color: var(--ink-3);
}
.cover-ops {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

/* ---------- 编辑器 ---------- */
.editor {
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  overflow: hidden;
}
.editor-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 10px;
  border-bottom: 1px solid var(--line);
  background: var(--surface-2);
  flex-wrap: wrap;
}
.mode-tabs {
  display: inline-flex;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  overflow: hidden;
}
.mode-tabs button {
  padding: 5px 16px;
  border: 0;
  background: transparent;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
  transition: background 140ms linear, color 140ms linear;
}
.mode-tabs button.active {
  background: var(--ink);
  color: var(--surface);
}
.tools {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}
.tool {
  padding: 4px 10px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12px;
  cursor: pointer;
  transition: background 120ms linear, color 120ms linear;
}
.tool:hover {
  background: var(--surface);
  color: var(--ink);
}
.tool.media {
  border: 1px dashed var(--line-dash);
  color: var(--brand-text);
}
.tool.media:disabled {
  opacity: 0.5;
  cursor: default;
}
.tool-sep {
  width: 1px;
  height: 18px;
  background: var(--line);
}
.editor textarea {
  display: block;
  width: 100%;
  min-height: 460px;
  padding: 18px 20px;
  border: 0;
  outline: none;
  resize: vertical;
  background: var(--surface);
  color: var(--ink);
  font-family: var(--font-mono);
  font-size: 13px;
  line-height: 1.8;
}
.preview {
  min-height: 460px;
  padding: 18px 24px;
  overflow: auto;
}
.preview :deep(img) {
  max-width: 100%;
  border-radius: 8px;
}
.preview :deep(video) {
  max-width: 100%;
  border-radius: 8px;
}
.preview-empty {
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 13px;
}
.editor-foot {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 14px;
  border-top: 1px solid var(--line);
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 11px;
}
.up-err {
  color: #d64b6e;
}

.err {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 12.5px;
  color: #d64b6e;
}

.ops {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  flex-wrap: wrap;
}

.hint {
  font-family: var(--font-ui);
  font-size: 11.5px;
  color: var(--ink-3);
}

.btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 9px 22px;
  border-radius: var(--radius-full);
  border: 1px solid transparent;
  font-family: var(--font-ui);
  font-size: 13px;
  cursor: pointer;
}

.btn.main {
  background: var(--brand);
  border-color: var(--brand);
  color: var(--surface);
}

.btn.ghost {
  background: transparent;
  border-color: var(--line);
  color: var(--ink-2);
}

.btn.ghost:hover {
  background: var(--surface-2);
}

.btn.ghost.danger {
  color: #d64b6e;
}

.btn:disabled {
  opacity: 0.45;
  cursor: default;
}

@media (max-width: 720px) {
  .row.two,
  .row.three {
    grid-template-columns: 1fr;
  }
  .cover-row {
    flex-direction: column;
  }
  .cover-preview {
    flex-basis: auto;
    width: 100%;
  }
  .editor textarea {
    min-height: 340px;
  }
}
</style>
