<script setup lang="ts">
import { computed, inject, onMounted, ref } from 'vue';
import { ElTable, ElTableColumn } from 'element-plus';
import { call, message } from './useAdminAuth';
import AdminPager from './AdminPager.vue';
import MarkdownEditor from './MarkdownEditor.vue';
import { NOTIFY_KEY } from './types';
import type { ArticleDetail, ArticlePage, ArticleRow } from './types';

const notify = inject(NOTIFY_KEY, () => {});

/* ---------- 列表与筛选 ---------- */

const rows = ref<ArticleRow[]>([]);
const page = ref(1);
const size = ref(10);
const total = ref(0);
const loading = ref(true);
const status = ref<string | null>(null);
const word = ref('');

const props = defineProps<{ presetStatus?: string | null }>();

const statusOptions = [
  { value: null, label: '全部状态' },
  { value: 'review', label: '待审核' },
  { value: 'published', label: '已发布' },
  { value: 'hidden', label: '已隐藏' },
  { value: 'draft', label: '草稿' }
];

const pageLabel = computed(() => `${page.value} / ${Math.max(1, Math.ceil(total.value / size.value))}`);

async function load() {
  loading.value = true;
  try {
    const query = new URLSearchParams({ page: String(page.value), size: String(size.value) });
    if (status.value) query.set('status', status.value);
    if (word.value.trim()) query.set('word', word.value.trim());
    const data = (await call(`/blog/v1/admin/articles?${query.toString()}`)) as ArticlePage;
    rows.value = data.items ?? [];
    total.value = data.total ?? 0;
  } catch (e) {
    notify('err', message(e, '文章列表加载失败'));
  } finally {
    loading.value = false;
  }
}

function search() {
  page.value = 1;
  void load();
}

function setPage(next: number) {
  page.value = next;
  void load();
}

function typeText(type: string) {
  if (type === 'note') return '随笔';
  if (type === 'log') return '日志';
  return '文章';
}

function statusText(status: string) {
  if (status === 'review') return '待审核';
  if (status === 'published') return '已发布';
  if (status === 'hidden') return '已隐藏';
  if (status === 'draft') return '草稿';
  return status;
}

async function review(row: ArticleRow, pass: boolean) {
  try {
    await call(`/blog/v1/admin/articles/${row.id}/review`, {
      method: 'POST',
      body: JSON.stringify({ pass, reason: '' })
    });
    notify('ok', pass ? '已通过并发布' : '已驳回');
    await load();
  } catch (e) {
    notify('err', message(e, '操作失败'));
  }
}

async function publish(row: ArticleRow) {
  try {
    await call(`/blog/v1/admin/articles/${row.id}/review`, {
      method: 'POST',
      body: JSON.stringify({ pass: true, reason: '' })
    });
    notify('ok', '已发布');
    await load();
  } catch (e) {
    notify('err', message(e, '发布失败'));
  }
}

async function hide(row: ArticleRow) {
  try {
    await call(`/blog/v1/admin/articles/${row.id}/review`, {
      method: 'POST',
      body: JSON.stringify({ pass: false, reason: '管理员下架' })
    });
    notify('ok', '已下架');
    await load();
  } catch (e) {
    notify('err', message(e, '下架失败'));
  }
}

/* ---------- 删除 ---------- */

const confirmId = ref('');
const confirmTimer = ref<ReturnType<typeof setTimeout> | null>(null);
const deleting = ref('');

function del(row: ArticleRow) {
  if (confirmId.value !== row.id) {
    confirmId.value = row.id;
    if (confirmTimer.value) clearTimeout(confirmTimer.value);
    confirmTimer.value = setTimeout(() => {
      confirmId.value = '';
    }, 3000);
    return;
  }
  void doDelete(row);
}

async function doDelete(row: ArticleRow) {
  if (confirmTimer.value) clearTimeout(confirmTimer.value);
  confirmId.value = '';
  deleting.value = row.id;
  try {
    await call(`/blog/v1/admin/articles/${row.id}`, { method: 'DELETE' });
    notify('ok', '已删除');
    await load();
  } catch (e) {
    notify('err', message(e, '删除失败'));
  } finally {
    deleting.value = '';
  }
}

/* ---------- 编辑（富文本：MarkdownEditor 复用组件） ---------- */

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

const coverFileEl = ref<HTMLInputElement | null>(null);
const coverUploading = ref(false);

/** 管理员即登录用户，复用 /me/article-media 上传封面（MinIO） */
async function pickEditorCover(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) return;
  coverUploading.value = true;
  editorError.value = '';
  try {
    const payload = new FormData();
    payload.append('file', file);
    const data = await call<{ url: string }>('/blog/v1/me/article-media', {
      method: 'POST',
      body: payload
    });
    form.value.cover = data.url;
  } catch (e) {
    editorError.value = message(e, '封面上传失败');
  } finally {
    coverUploading.value = false;
  }
}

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

onMounted(() => {
  if (props.presetStatus) status.value = props.presetStatus;
  void load();
});
</script>

<template>
  <div class="a-module">
    <div class="a-toolbar">
      <select v-model="status" class="a-select" @change="search">
        <option v-for="option in statusOptions" :key="String(option.value)" :value="option.value">{{ option.label }}</option>
      </select>
      <form class="a-search" @submit.prevent="search">
        <input v-model="word" type="search" placeholder="搜索标题或 slug" />
        <button type="submit">搜索</button>
      </form>
      <button type="button" class="a-btn-ghost" @click="load">刷新</button>
    </div>

    <div class="a-card">
      <ElTable v-loading="loading" :data="rows" class="a-table" size="small">
        <ElTableColumn prop="title" label="标题" min-width="200" show-overflow-tooltip />
        <ElTableColumn prop="authorName" label="作者" width="110" />
        <ElTableColumn label="类型" width="72">
          <template #default="{ row }">{{ typeText(row.type) }}</template>
        </ElTableColumn>
        <ElTableColumn label="状态" width="88">
          <template #default="{ row }">
            <span class="a-tag" :class="'a-tag-' + row.status">{{ statusText(row.status) }}</span>
          </template>
        </ElTableColumn>
        <ElTableColumn prop="viewCount" label="阅读" width="70" />
        <ElTableColumn prop="likeCount" label="点赞" width="64" />
        <ElTableColumn prop="publishedAt" label="发布时间" width="150" />
        <ElTableColumn label="操作" width="150" fixed="right">
          <template #default="{ row }">
            <div class="a-row-ops">
              <button v-if="row.status === 'review'" type="button" class="a-btn-ghost" @click="review(row, true)">通过</button>
              <button v-if="row.status === 'review'" type="button" class="a-btn-ghost" @click="review(row, false)">驳回</button>
              <button v-if="row.status === 'hidden' || row.status === 'draft'" type="button" class="a-btn-ghost" @click="publish(row)">发布</button>
              <button v-if="row.status === 'published'" type="button" class="a-btn-ghost" @click="hide(row)">下架</button>
              <button type="button" class="a-btn-ghost" @click="openEditor(row)">编辑</button>
              <button
                type="button"
                class="a-btn-ghost a-row-del"
                :class="{ confirming: confirmId === row.id }"
                :disabled="deleting === row.id"
                @click="del(row)"
              >{{ confirmId === row.id ? '确认删除?' : '删除' }}</button>
            </div>
          </template>
        </ElTableColumn>
      </ElTable>
      <AdminPager :page="page" :size="size" :total="total" :label="pageLabel" @change="setPage" />
    </div>

    <!-- 编辑弹层 -->
    <div v-if="editorOpen" class="a-dialog" @click.self="editorOpen = false">
      <div class="a-dialog-card a-dialog-wide a-dialog-editor">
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
              <div class="a-cover-row">
                <input v-model="form.cover" type="text" placeholder="图片 URL，可留空（无封面时前台自动生成文字封面）" />
                <button
                  type="button"
                  class="a-btn-ghost a-cover-upload"
                  :disabled="coverUploading"
                  @click="coverFileEl?.click()"
                >{{ coverUploading ? '上传中…' : '上传图片' }}</button>
                <img v-if="form.cover" :src="form.cover" alt="" class="a-cover-thumb" />
              </div>
            </label>
          </div>

          <label class="a-field-label">正文（支持图片、视频、emoji）</label>
          <MarkdownEditor v-model="form.contentMd" />

          <input ref="coverFileEl" type="file" accept="image/*" hidden @change="pickEditorCover" />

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
  </div>
</template>
