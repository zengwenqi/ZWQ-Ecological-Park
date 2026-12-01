<script setup lang="ts">
import { computed, inject, onMounted, ref } from 'vue';
import { ElTable, ElTableColumn } from 'element-plus';
import { call, message } from './useAdminAuth';
import { NOTIFY_KEY } from './types';
import type { AdminPage, FoodRow } from './types';

/**
 * 食记管理：公共与私有打卡统一查看，
 * 支持关键词/可见性筛选、阅读量/点赞量维护与删除。
 */
const notify = inject(NOTIFY_KEY)!;

const rows = ref<FoodRow[]>([]);
const total = ref(0);
const page = ref(1);
const size = 20;
const loading = ref(false);
const failed = ref(false);
const keyword = ref('');
const visibility = ref<string | null>(null);
const busyId = ref('');

const VISIBILITY_FILTERS = [
  { key: null, label: '全部' },
  { key: 'public', label: '公开' },
  { key: 'private', label: '私有' }
] as const;

/* 数值编辑对话框 */
const editOpen = ref(false);
const editRow = ref<FoodRow | null>(null);
const editViews = ref(0);
const editLikes = ref(0);
const saving = ref(false);

/* 删除确认 */
const confirmId = ref('');
let confirmTimer: ReturnType<typeof setTimeout> | null = null;

const pages = computed(() => Math.max(1, Math.ceil(total.value / size)));

async function load() {
  loading.value = true;
  failed.value = false;
  try {
    const query = new URLSearchParams({ page: String(page.value), size: String(size) });
    if (keyword.value.trim()) query.set('keyword', keyword.value.trim());
    if (visibility.value) query.set('visibility', visibility.value);
    const data = (await call(`/blog/v1/admin/food?${query.toString()}`)) as AdminPage<FoodRow>;
    rows.value = data.items;
    total.value = data.total;
  } catch (e) {
    failed.value = true;
    notify('err', message(e, '食记加载失败'));
  } finally {
    loading.value = false;
  }
}

function setVisibility(next: string | null) {
  visibility.value = next;
  page.value = 1;
  void load();
}

function search() {
  page.value = 1;
  void load();
}

function flip(next: number) {
  page.value = Math.min(Math.max(1, next), pages.value);
  void load();
}

function verdictLabel(verdict: string) {
  return verdict === 'good' ? '值得再来' : '踩雷';
}

function when(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('zh-CN', { hour12: false });
}

function openEdit(row: FoodRow) {
  editRow.value = row;
  editViews.value = row.viewCount;
  editLikes.value = row.likeCount;
  editOpen.value = true;
}

async function saveEdit() {
  const row = editRow.value;
  if (!row) return;
  const views = Math.max(0, Math.floor(Number(editViews.value) || 0));
  const likes = Math.max(0, Math.floor(Number(editLikes.value) || 0));
  saving.value = true;
  try {
    await call(`/blog/v1/admin/food/${row.id}/metrics`, {
      method: 'PATCH',
      body: JSON.stringify({ viewCount: views, likeCount: likes })
    });
    row.viewCount = views;
    row.likeCount = likes;
    editOpen.value = false;
    notify('ok', '数值已更新');
  } catch (e) {
    notify('err', message(e, '保存失败'));
  } finally {
    saving.value = false;
  }
}

function askRemove(row: FoodRow) {
  confirmId.value = row.id;
  if (confirmTimer) clearTimeout(confirmTimer);
  confirmTimer = setTimeout(() => (confirmId.value = ''), 3000);
}

async function remove(row: FoodRow) {
  busyId.value = row.id;
  try {
    await call(`/blog/v1/admin/food/${row.id}`, { method: 'DELETE' });
    rows.value = rows.value.filter((item) => item.id !== row.id);
    total.value = Math.max(0, total.value - 1);
    notify('ok', '已删除该打卡');
  } catch (e) {
    notify('err', message(e, '删除失败'));
  } finally {
    busyId.value = '';
    confirmId.value = '';
  }
}

onMounted(load);
</script>

<template>
  <section class="a-module">
    <header class="food-head">
      <div>
        <h2>食记管理</h2>
        <p class="a-module-hint">大家的美食打卡在这里维护：筛选、调整热度数值，或删除不当内容。</p>
      </div>
      <button type="button" class="a-btn-ghost" @click="load">刷新</button>
    </header>

    <div class="a-toolbar">
      <div class="a-chips">
        <button
          v-for="item in VISIBILITY_FILTERS"
          :key="item.label"
          type="button"
          :class="{ active: visibility === item.key }"
          @click="setVisibility(item.key)"
        >{{ item.label }}</button>
      </div>
      <form class="a-search" @submit.prevent="search">
        <input v-model="keyword" type="search" placeholder="搜店铺 / 城市 / 内容…" aria-label="搜索食记" />
        <button type="submit">搜索</button>
      </form>
    </div>

    <div v-if="loading" class="a-empty">正在翻找食记…</div>
    <div v-else-if="failed" class="a-empty">
      加载失败，<button type="button" class="a-link" @click="load">重试</button>
    </div>
    <div v-else-if="!rows.length" class="a-empty">还没有食记打卡。</div>

    <ElTable v-else :data="rows" class="a-ink-table">
      <ElTableColumn label="店铺" min-width="150" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="a-cell-nick">{{ row.spotName }}</span>
        </template>
      </ElTableColumn>
      <ElTableColumn label="城市" min-width="88" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="a-cell-dim">{{ row.city || '—' }}</span>
        </template>
      </ElTableColumn>
      <ElTableColumn label="结论" width="96">
        <template #default="{ row }">
          <span class="a-status" :class="row.verdict === 'good' ? 'st-published' : 'st-rejected'">
            {{ verdictLabel(row.verdict) }}
          </span>
        </template>
      </ElTableColumn>
      <ElTableColumn prop="authorName" label="作者" min-width="96" show-overflow-tooltip />
      <ElTableColumn label="可见性" width="84">
        <template #default="{ row }">
          <span class="a-status" :class="row.visibility === 'public' ? 'st-review' : 'st-draft'">
            {{ row.visibility === 'public' ? '公开' : '私有' }}
          </span>
        </template>
      </ElTableColumn>
      <ElTableColumn label="阅读" width="72" align="right">
        <template #default="{ row }">
          <span class="food-num">{{ row.viewCount }}</span>
        </template>
      </ElTableColumn>
      <ElTableColumn label="点赞" width="72" align="right">
        <template #default="{ row }">
          <span class="food-num">{{ row.likeCount }}</span>
        </template>
      </ElTableColumn>
      <ElTableColumn label="发布时间" width="152">
        <template #default="{ row }">
          <span class="a-cell-time">{{ when(row.createdAt) }}</span>
        </template>
      </ElTableColumn>
      <ElTableColumn label="操作" width="168" fixed="right">
        <template #default="{ row }">
          <div class="food-ops">
            <button type="button" class="a-btn-ghost" @click="openEdit(row as FoodRow)">数值</button>
            <button
              type="button"
              class="a-btn-danger"
              :class="{ armed: confirmId === row.id }"
              :disabled="busyId === row.id"
              @click="confirmId === row.id ? remove(row as FoodRow) : askRemove(row as FoodRow)"
            >{{ confirmId === row.id ? '确认删除？' : '删除' }}</button>
          </div>
        </template>
      </ElTableColumn>
    </ElTable>

    <div v-if="pages > 1" class="a-pager">
      <span class="a-pager-sum mono">共 {{ total }} 条 · 第 {{ page }} / {{ pages }} 页</span>
      <div class="a-pager-pages">
        <button type="button" class="a-page-btn" :disabled="page <= 1" @click="flip(page - 1)">‹ 上一页</button>
        <button type="button" class="a-page-btn" :disabled="page >= pages" @click="flip(page + 1)">下一页 ›</button>
      </div>
    </div>

    <!-- 数值维护对话框 -->
    <div v-if="editOpen" class="a-dialog" @click.self="editOpen = false">
      <div class="a-dialog-card">
        <h3>维护热度数值</h3>
        <p class="a-dialog-tip">{{ editRow?.spotName }} · {{ editRow?.authorName }}</p>
        <label class="a-field">
          <span>阅读量</span>
          <input v-model.number="editViews" type="number" min="0" step="1" />
        </label>
        <label class="a-field">
          <span>点赞量</span>
          <input v-model.number="editLikes" type="number" min="0" step="1" />
        </label>
        <div class="a-dialog-ops">
          <button type="button" class="a-btn-ghost" @click="editOpen = false">取消</button>
          <button type="button" class="a-btn-main" :disabled="saving" @click="saveEdit">
            {{ saving ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.food-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
}
.food-head h2 {
  margin: 0 0 6px;
  font-size: 20px;
  letter-spacing: 1px;
}
.food-num {
  font-family: var(--font-mono);
  font-size: 12.5px;
  color: var(--ink-2);
}
.food-ops {
  display: flex;
  gap: 8px;
}
.food-ops .a-btn-ghost,
.food-ops .a-btn-danger {
  padding: 4px 10px;
  font-size: 12px;
}
</style>
