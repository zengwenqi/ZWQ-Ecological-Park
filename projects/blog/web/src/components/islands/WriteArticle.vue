<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { bootstrap, call, loggedIn, message, user } from '@/lib/auth';

const booting = ref(true);
const editId = ref('');
const loadingDraft = ref(false);
const title = ref('');
const slug = ref('');
const description = ref('');
const tags = ref('');
const type = ref('article');
const cover = ref('');
const content = ref('');
const submitting = ref(false);
const done = ref(false);
const error = ref('');

const isEdit = computed(() => Boolean(editId.value));
const wordCount = computed(() => content.value.trim().length);
const canSubmit = computed(
  () => title.value.trim().length > 0 && content.value.trim().length > 0 && !submitting.value
);

function goLogin() {
  location.href = `/login?next=${encodeURIComponent(location.pathname + location.search)}`;
}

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
    cover.value = data.article.cover ?? '';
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
      cover: cover.value.trim()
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
  cover.value = '';
  content.value = '';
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
      <h1>{{ isEdit ? '编辑文章' : '投稿文章' }}</h1>
      <p class="sub">
        {{ isEdit ? '修改后会重新进入站长审核，通过后随下一次构建发布。' : '发布后会进入站长审核，通过后随下一次构建生成静态页面。支持 Markdown 语法。' }}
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
        <a class="btn ghost" href="/me">去个人中心</a>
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

      <label class="field">
        <span>摘要</span>
        <input v-model="description" type="text" maxlength="500" placeholder="留空会从正文自动截取" />
      </label>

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
          <span>封面地址（可选）</span>
          <input v-model="cover" type="text" placeholder="/images/xxx.jpg" />
        </label>
      </div>

      <label class="field">
        <span class="content-label">
          <span>正文（Markdown）</span>
          <span class="count">{{ wordCount }} 字</span>
        </span>
        <textarea
          v-model="content"
          rows="18"
          placeholder="## 小标题&#10;&#10;开始写点什么…"
        ></textarea>
      </label>

      <p v-if="error" class="err">{{ error }}</p>

      <div class="ops">
        <span class="hint">提交后进入 review 状态，站长审核通过即发布。</span>
        <button type="submit" class="btn main" :disabled="!canSubmit">
          {{ submitting ? '提交中…' : isEdit ? '保存并重新提交' : '提交审核' }}
        </button>
      </div>
    </form>
  </div>
</template>

<style scoped>
.write {
  max-width: 900px;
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
  grid-template-columns: 120px 1fr 1fr;
}

.field {
  display: grid;
  gap: 6px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-2);
}

.field input,
.field select,
.field textarea {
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

.field textarea {
  resize: vertical;
  min-height: 320px;
  font-family: var(--font-mono);
  font-size: 13px;
}

.field input:focus,
.field select:focus,
.field textarea:focus {
  border-color: var(--brand);
}

.content-label {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
}

.count {
  font-size: 11px;
  color: var(--ink-3);
  font-variant-numeric: tabular-nums;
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

.btn:disabled {
  opacity: 0.45;
  cursor: default;
}

@media (max-width: 720px) {
  .row.two,
  .row.three {
    grid-template-columns: 1fr;
  }
}
</style>
