<script setup lang="ts">
import { computed, inject, onMounted, ref } from 'vue';
import { call, message } from './useAdminAuth';
import AdminPager from './AdminPager.vue';
import { NOTIFY_KEY } from './types';
import type { ArticleDetail, ArticlePage, ArticleRow } from './types';

const props = defineProps<{ presetStatus: string | null }>();

const notify = inject(NOTIFY_KEY)!;

const rows = ref<ArticleRow[]>([]);
const total = ref(0);
const page = ref(1);
const size = ref(20);
const status = ref<string | null>(props.presetStatus);
const word = ref('');
const loading = ref(false);
const failed = ref(false);
const busyId = ref('');

const pages = computed(() => Math.max(1, Math.ceil(total.value / size.value)));

const STATUS_LABEL: Record<string, string> = {
  draft: '草稿',
  review: '待审',
  published: '已发布',
  rejected: '已驳回'
};

const STATUS_FILTERS = [
  { key: null, label: '全部' },
  { key: 'review', label: '待审' },
  { key: 'published', label: '已发布' },
  { key: 'rejected', label: '已驳回' },
  { key: 'draft', label: '草稿' }
] as const;

function statusText(value: string) {
  return STATUS_LABEL[value] ?? value;
}

function when(value: string | null) {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('zh-CN', { hour12: false });
}

async function load() {
  loading.value = true;
  failed.value = false;
  try {
    const query = new URLSearchParams({ page: String(page.value), size: String(size.value) });
    if (status.value) query.set('status', status.value);
    const keyword = word.value.trim();
    if (keyword) query.set('word', keyword);
    const data = (await call(`/blog/v1/admin/articles?${query.toString()}`)) as ArticlePage;
    rows.value = data.items;
    total.value = data.total;
  } catch (e) {
    failed.value = true;
    notify('err', message(e, '文章列表加载失败'));
  } finally {
    loading.value = false;
  }
}

function setStatus(next: string | null) {
  status.value = next;
  page.value = 1;
  void load();
}

function search() {
  page.value = 1;
  void load();
}

function goPage(next: number) {
  const target = Math.min(Math.max(1, next), pages.value);
  if (target === page.value) return;
  page.value = target;
  void load();
}

function setSize(next: number) {
  if (next === size.value) return;
  size.value = next;
  page.value = 1;
  void load();
}

/* ---------- 审核 ---------- */

async function review(row: ArticleRow, next: string, note = '') {
  busyId.value = row.id;
  try {
    await call(`/blog/v1/admin/articles/${row.id}/review`, {
      method: 'POST',
      body: JSON.stringify({ status: next, note })
    });
    notify('ok', next === 'published' ? '已发布，下次构建后前台可见' : '已驳回并通知作者修改');
    await load();
  } catch (e) {
    notify('err', message(e, '审核失败'));
  } finally {
    busyId.value = '';
  }
}

const rejectId = ref('');
const rejectNote = ref('');
const rejectBusy = ref(false);

function openReject(row: ArticleRow) {
  rejectId.value = row.id;
  rejectNote.value = row.rejectReason || '';
}

async function confirmReject() {
  const row = rows.value.find((item) => item.id === rejectId.value);
  if (!row) return;
  rejectBusy.value = true;
  try {
    await review(row, 'rejected', rejectNote.value.trim());
    rejectId.value = '';
  } finally {
    rejectBusy.value = false;
  }
}

/* ---------- 编辑 ---------- */

const editorOpen = ref(false);
const editorLoading = ref(false);
const editorSaving = ref(false);
const editorError = ref('');
const editingId = ref('');
const form = ref({
  title: '',
  slug: '',
  description: '',
  type: 'article',
  tags: '',
  cover: '',
  no: '',
  contentMd: ''
});

async function openEditor(row: ArticleRow) {
  editorOpen.value = true;
  editorLoading.value = true;
  editorError.value = '';
  editingId.value = row.id;
  try {
    const data = (await call(`/blog/v1/admin/articles/${row.id}`)) as ArticleDetail;
    const article = data.article;
    form.value = {
      title: article.title,
      slug: article.slug,
      description: article.description,
      type: article.type || 'article',
      tags: (article.tags ?? []).join(', '),
      cover: article.cover || '',
      no: article.no === null || article.no === undefined ? '' : String(article.no),
      contentMd: data.contentMd || ''
    };
  } catch (e) {
    editorError.value = message(e, '文章详情加载失败');
  } finally {
    editorLoading.value = false;
  }
}

async function saveEditor() {
  if (!form.value.title.trim()) {
    editorError.value = '请填写标题';
    return;
  }
  if (!form.value.contentMd.trim()) {
    editorError.value = '正文不能为空';
    return;
  }
  editorSaving.value = true;
  editorError.value = '';
  try {
    await call(`/blog/v1/admin/articles/${editingId.value}`, {
      method: 'PATCH',
      body: JSON.stringify({
        title: form.value.title.trim(),
        slug: form.value.slug.trim(),
        description: form.value.description.trim(),
        contentMd: form.value.contentMd,
        type: form.value.type,
        tags: form.value.tags
          .split(/[,，]/)
          .map((tag) => tag.trim())
          .filter(Boolean),
        cover: form.value.cover.trim(),
        no: form.value.no.trim() === '' ? null : Number(form.value.no)
      })
    });
    editorOpen.value = false;
    notify('ok', '文章已保存');
    await load();
  } catch (e) {
    editorError.value = message(e, '保存失败');
  } finally {
    editorSaving.value = false;
  }
}

/* ---------- 删除 ---------- */

const confirmId = ref('');
let confirmTimer: ReturnType<typeof setTimeout> | null = null;

function removeFlow(row: ArticleRow) {
  if (confirmId.value === row.id) {
    if (confirmTimer) clearTimeout(confirmTimer);
    confirmId.value = '';
    void removeArticle(row);
    return;
  }
  confirmId.value = row.id;
  if (confirmTimer) clearTimeout(confirmTimer);
  confirmTimer = setTimeout(() => {
    confirmId.value = '';
  }, 3000);
}

async function removeArticle(row: ArticleRow) {
  busyId.value = row.id;
  try {
    await call(`/blog/v1/admin/articles/${row.id}`, { method: 'DELETE' });
    notify('ok', '已删除 1 篇文章');
    if (rows.value.length === 1 && page.value > 1) page.value -= 1;
    await load();
  } catch (e) {
    notify('err', message(e, '删除失败'));
  } finally {
    busyId.value = '';
  }
}

onMounted(load);
</script>

<template>
  <section class="a-module">
    <div class="a-toolbar">
      <div class="a-chips">
        <button
          v-for="item in STATUS_FILTERS"
          :key="item.label"
          type="button"
          :class="{ active: status === item.key }"
          @click="setStatus(item.key)"
        >{{ item.label }}</button>
      </div>
      <form class="a-search" @submit.prevent="search">
        <input v-model="word" type="search" placeholder="搜索标题或 slug" />
        <button type="submit">搜索</button>
      </form>
      <button type="button" class="a-btn-ghost" @click="load">刷新</button>
    </div>

    <div v-if="loading" class="a-empty">加载中…</div>
    <div v-else-if="failed" class="a-empty">
      加载失败，<button type="button" class="a-link" @click="load">重试</button>
    </div>
    <div v-else-if="!rows.length" class="a-empty">
      {{ word.trim() || status ? '该筛选下没有文章' : '还没有文章，用户在 /write 投稿后会出现在这里' }}
    </div>

    <template v-else>
      <div class="a-table a-grid-articles">
        <div class="a-row a-row-head">
          <span class="a-cell">标题</span>
          <span class="a-cell">作者</span>
          <span class="a-cell">状态</span>
          <span class="a-cell">更新时间</span>
          <span class="a-cell a-cell-ops">操作</span>
        </div>
        <div v-for="row in rows" :key="row.id" class="a-row">
          <span class="a-cell a-cell-content">
            <span class="a-clamp a-cell-nick" :title="row.title">{{ row.title }}</span>
            <span class="a-article-meta">
              <span class="a-badge">{{ row.type }}</span>
              <span class="a-cell-dim">{{ row.slug }}</span>
              <span v-if="row.rejectReason" class="a-reject-note">驳回原因：{{ row.rejectReason }}</span>
            </span>
          </span>
          <span class="a-cell a-cell-dim">{{ row.authorName }}</span>
          <span class="a-cell">
            <span class="a-status" :class="`st-${row.status}`">{{ statusText(row.status) }}</span>
          </span>
          <span class="a-cell a-cell-time">{{ when(row.updatedAt) }}</span>
          <span class="a-cell a-cell-ops">
            <a
              v-if="row.status === 'published'"
              class="a-btn-ghost"
              :href="`/posts/${row.slug}`"
              target="_blank"
              rel="noopener"
            >查看</a>
            <button type="button" class="a-btn-ghost" :disabled="busyId === row.id" @click="openEditor(row)">编辑</button>
            <button
              v-if="row.status !== 'published'"
              type="button"
              class="a-btn a-btn-main"
              :disabled="busyId === row.id"
              @click="review(row, 'published')"
            >通过</button>
            <button
              v-if="row.status !== 'published'"
              type="button"
              class="a-btn-ghost"
              :disabled="busyId === row.id"
              @click="openReject(row)"
            >驳回</button>
            <button
              type="button"
              class="a-btn-danger"
              :class="{ armed: confirmId === row.id }"
              :disabled="busyId === row.id"
              @click="removeFlow(row)"
            >{{ confirmId === row.id ? '确认删除?' : '删除' }}</button>
          </span>
        </div>
      </div>

      <AdminPager
        :total="total"
        :page="page"
        :pages="pages"
        :size="size"
        @go="goPage"
        @size="setSize"
      />
    </template>

    <!-- 编辑弹层 -->
    <div v-if="editorOpen" class="a-dialog" @click.self="editorOpen = false">
      <div class="a-dialog-card a-dialog-wide">
        <h3>编辑文章</h3>
        <div v-if="editorLoading" class="a-empty a-empty-inline">加载中…</div>
        <template v-else>
          <div class="a-form-grid">
            <label class="a-field">
              <span>标题</span>
              <input v-model="form.title" type="text" maxlength="200" />
            </label>
            <label class="a-field">
              <span>Slug</span>
              <input v-model="form.slug" type="text" maxlength="140" placeholder="留空自动生成" />
            </label>
            <label class="a-field">
              <span>类型</span>
              <select v-model="form.type" class="a-select">
                <option value="article">文章</option>
                <option value="note">随笔</option>
                <option value="log">日志</option>
              </select>
            </label>
            <label class="a-field">
              <span>序号</span>
              <input v-model="form.no" type="number" placeholder="可留空" />
            </label>
            <label class="a-field a-field-wide">
              <span>摘要</span>
              <input v-model="form.description" type="text" maxlength="500" placeholder="留空自动截取正文" />
            </label>
            <label class="a-field a-field-wide">
              <span>标签</span>
              <input v-model="form.tags" type="text" placeholder="用逗号分隔，最多 8 个" />
            </label>
            <label class="a-field a-field-wide">
              <span>封面</span>
              <input v-model="form.cover" type="text" placeholder="图片 URL，可留空" />
            </label>
          </div>
          <label class="a-field a-field-block">
            <span>正文（Markdown）</span>
            <textarea v-model="form.contentMd" rows="14" class="a-textarea"></textarea>
          </label>
          <p v-if="editorError" class="a-dialog-err">{{ editorError }}</p>
          <div class="a-dialog-ops">
            <button type="button" class="a-btn-ghost" :disabled="editorSaving" @click="editorOpen = false">取消</button>
            <button type="button" class="a-btn a-btn-main" :disabled="editorSaving" @click="saveEditor">
              {{ editorSaving ? '保存中…' : '保存' }}
            </button>
          </div>
        </template>
      </div>
    </div>

    <!-- 驳回弹层 -->
    <div v-if="rejectId" class="a-dialog" @click.self="rejectId = ''">
      <div class="a-dialog-card">
        <h3>驳回文章</h3>
        <label class="a-field a-field-block">
          <span>驳回原因</span>
          <textarea v-model="rejectNote" rows="4" class="a-textarea" placeholder="会展示给作者，便于修改后重新投稿"></textarea>
        </label>
        <div class="a-dialog-ops">
          <button type="button" class="a-btn-ghost" :disabled="rejectBusy" @click="rejectId = ''">取消</button>
          <button type="button" class="a-btn a-btn-main" :disabled="rejectBusy" @click="confirmReject">
            {{ rejectBusy ? '提交中…' : '确认驳回' }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>
