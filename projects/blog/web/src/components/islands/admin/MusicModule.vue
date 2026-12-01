<script setup lang="ts">
import { computed, inject, onMounted, ref } from 'vue';
import { API_BASE, access, call, clearAuth, message, refreshSession } from './useAdminAuth';
import { NOTIFY_KEY } from './types';
import type { MusicRow } from './types';

const props = defineProps<{ presetStatus: number | null }>();

const notify = inject(NOTIFY_KEY)!;

const rows = ref<MusicRow[]>([]);
const loading = ref(false);
const failed = ref(false);
const filter = ref('');
const status = ref<number | null>(props.presetStatus);
const busyId = ref('');

const STATUS_LABEL: Record<number, string> = {
  0: '待审核',
  1: '已发布',
  2: '已驳回',
  3: '已下架'
};

const STATUS_FILTERS = [
  { key: null, label: '全部' },
  { key: 0, label: '待审核' },
  { key: 1, label: '已发布' },
  { key: 2, label: '已驳回' },
  { key: 3, label: '已下架' }
] as const;

const dialogOpen = ref(false);
const title = ref('');
const artist = ref('');
const file = ref<File | null>(null);
const fileName = ref('');
const input = ref<HTMLInputElement | null>(null);
const cover = ref<File | null>(null);
const coverName = ref('');
const coverPreview = ref('');
const coverInput = ref<HTMLInputElement | null>(null);
const uploading = ref(false);
const uploadError = ref('');

const confirmId = ref('');
let confirmTimer: ReturnType<typeof setTimeout> | null = null;

const filtered = computed(() => {
  const word = filter.value.trim();
  return rows.value.filter((row) => {
    if (status.value !== null && row.status !== status.value) return false;
    if (!word) return true;
    return row.title.includes(word) || row.artist.includes(word);
  });
});

async function load() {
  loading.value = true;
  failed.value = false;
  try {
    rows.value = (await call('/blog/v1/admin/music')) as MusicRow[];
  } catch (e) {
    failed.value = true;
    notify('err', message(e, '曲库加载失败'));
  } finally {
    loading.value = false;
  }
}

function setStatus(next: number | null) {
  status.value = next;
}

function pickMusic(event: Event) {
  const el = event.target as HTMLInputElement;
  file.value = el.files?.[0] ?? null;
  fileName.value = file.value?.name ?? '';
}

function pickCover(event: Event) {
  const el = event.target as HTMLInputElement;
  cover.value = el.files?.[0] ?? null;
  coverName.value = cover.value?.name ?? '';
  if (coverPreview.value) URL.revokeObjectURL(coverPreview.value);
  coverPreview.value = cover.value ? URL.createObjectURL(cover.value) : '';
}

function musicSize(bytes: number) {
  if (!bytes) return '—';
  return bytes >= 1024 * 1024
    ? `${(bytes / 1024 / 1024).toFixed(1)} MB`
    : `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

function when(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('zh-CN', { hour12: false });
}

/* ---------- 审核 ---------- */

async function review(row: MusicRow, next: number) {
  busyId.value = row.id;
  try {
    await call(`/blog/v1/admin/music/${row.id}/review`, {
      method: 'POST',
      body: JSON.stringify({ status: next })
    });
    row.status = next;
    notify('ok', `已设为「${STATUS_LABEL[next]}」`);
  } catch (e) {
    notify('err', message(e, '审核失败'));
  } finally {
    busyId.value = '';
  }
}

/* ---------- 上传 ---------- */

/** multipart 不走 call()（不能强加 Content-Type），401 时手动续期重试一次 */
async function sendTrack(form: FormData) {
  return fetch(`${API_BASE}/blog/v1/admin/music`, {
    method: 'POST',
    headers: access.value ? { Authorization: `Bearer ${access.value}` } : {},
    body: form
  });
}

function openDialog() {
  uploadError.value = '';
  dialogOpen.value = true;
}

async function uploadMusic() {
  const target = file.value;
  if (!target) {
    uploadError.value = '请选择音频文件';
    return;
  }
  if (!cover.value) {
    uploadError.value = '请选择封面图片（必填）';
    return;
  }
  if (!title.value.trim()) {
    uploadError.value = '请填写曲名';
    return;
  }
  if (target.size > 20 * 1024 * 1024) {
    uploadError.value = '音频不能超过 20MB';
    return;
  }
  if ((cover.value.size ?? 0) > 5 * 1024 * 1024) {
    uploadError.value = '封面不能超过 5MB';
    return;
  }
  uploading.value = true;
  uploadError.value = '';
  const form = new FormData();
  form.append('file', target);
  form.append('cover', cover.value);
  form.append('title', title.value.trim());
  form.append('artist', artist.value.trim());
  try {
    let res = await sendTrack(form);
    if (res.status === 401 && refreshSession) {
      await refreshSession();
      res = await sendTrack(form);
    }
    const body = await res.json().catch(() => ({}));
    if (res.status === 401) {
      clearAuth();
      throw new Error(body.message || '登录已过期，请重新登录');
    }
    if (!res.ok || body.code !== 0) {
      throw new Error(body.message || '上传失败');
    }
    rows.value.unshift(body.data as MusicRow);
    title.value = '';
    artist.value = '';
    file.value = null;
    fileName.value = '';
    cover.value = null;
    coverName.value = '';
    if (coverPreview.value) URL.revokeObjectURL(coverPreview.value);
    coverPreview.value = '';
    if (input.value) input.value.value = '';
    if (coverInput.value) coverInput.value.value = '';
    dialogOpen.value = false;
    notify('ok', '已上传 1 首曲目');
  } catch (e) {
    uploadError.value = message(e, '上传失败');
  } finally {
    uploading.value = false;
  }
}

function removeFlow(row: MusicRow) {
  if (confirmId.value === row.id) {
    if (confirmTimer) clearTimeout(confirmTimer);
    confirmId.value = '';
    void removeMusic(row);
    return;
  }
  confirmId.value = row.id;
  if (confirmTimer) clearTimeout(confirmTimer);
  confirmTimer = setTimeout(() => {
    confirmId.value = '';
  }, 3000);
}

async function removeMusic(row: MusicRow) {
  busyId.value = row.id;
  try {
    await call(`/blog/v1/admin/music/${row.id}`, { method: 'DELETE' });
    rows.value = rows.value.filter((item) => item.id !== row.id);
    notify('ok', '已删除 1 首曲目');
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
      <div class="a-search">
        <input v-model="filter" type="search" placeholder="按曲名 / 艺人过滤" />
      </div>
      <button type="button" class="a-btn-ghost" @click="load">刷新</button>
      <button type="button" class="a-btn a-btn-main" @click="openDialog">上传曲目</button>
    </div>

    <p class="a-module-hint">
      用户上传的曲目默认为「待审核」，通过后才会出现在全站曲库与歌单中；站长上传的曲目直接发布。
    </p>

    <div v-if="loading" class="a-empty">加载中…</div>
    <div v-else-if="failed" class="a-empty">
      曲库加载失败，<button type="button" class="a-link" @click="load">重试</button>
    </div>
    <div v-else-if="!filtered.length" class="a-empty">
      {{ filter.trim() || status !== null ? '该筛选下没有曲目' : '曲库还没有曲目，点击右上角「上传曲目」添加' }}
    </div>

    <div v-else class="a-table a-grid-music">
      <div class="a-row a-row-head">
        <span class="a-cell">封面</span>
        <span class="a-cell">曲名</span>
        <span class="a-cell">艺人</span>
        <span class="a-cell">大小</span>
        <span class="a-cell">状态</span>
        <span class="a-cell">时间</span>
        <span class="a-cell">试听</span>
        <span class="a-cell a-cell-ops">操作</span>
      </div>
      <div v-for="row in filtered" :key="row.id" class="a-row">
        <span class="a-cell">
          <img v-if="row.coverUrl" :src="row.coverUrl" class="a-cover-thumb" alt="" />
          <span v-else class="a-cover-thumb a-cover-empty">♪</span>
        </span>
        <span class="a-cell a-cell-content">
          <span class="a-cell-nick">{{ row.title }}</span>
          <span v-if="row.ownerUserId && row.ownerUserId > 0" class="a-cell-dim">用户上传 · {{ row.ownerUserId }}</span>
        </span>
        <span class="a-cell a-cell-dim">{{ row.artist }}</span>
        <span class="a-cell">{{ musicSize(row.sizeBytes) }}</span>
        <span class="a-cell">
          <span class="a-status" :class="`st-music-${row.status}`">{{ STATUS_LABEL[row.status] || row.status }}</span>
        </span>
        <span class="a-cell a-cell-time">{{ when(row.createdAt) }}</span>
        <span class="a-cell"><audio :src="row.url" controls preload="none" class="a-audio"></audio></span>
        <span class="a-cell a-cell-ops">
          <button
            v-if="row.status === 0 || row.status === 2 || row.status === 3"
            type="button"
            class="a-btn a-btn-main"
            :disabled="busyId === row.id"
            @click="review(row, 1)"
          >{{ row.status === 3 ? '上架' : '通过' }}</button>
          <button
            v-if="row.status === 0"
            type="button"
            class="a-btn-ghost"
            :disabled="busyId === row.id"
            @click="review(row, 2)"
          >驳回</button>
          <button
            v-if="row.status === 1"
            type="button"
            class="a-btn-ghost"
            :disabled="busyId === row.id"
            @click="review(row, 3)"
          >下架</button>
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

    <div v-if="dialogOpen" class="a-dialog" @click.self="dialogOpen = false">
      <div class="a-dialog-card">
        <h3>上传曲目</h3>
        <label class="a-field">
          <span>曲名</span>
          <input v-model="title" type="text" maxlength="64" placeholder="必填" />
        </label>
        <label class="a-field">
          <span>艺人</span>
          <input v-model="artist" type="text" maxlength="64" placeholder="可留空，默认「未知」" />
        </label>
        <div class="a-field a-file-pick">
          <span>封面</span>
          <input ref="coverInput" type="file" accept="image/*" hidden @change="pickCover" />
          <button type="button" class="a-btn-ghost" @click="coverInput?.click()">选择图片</button>
          <img v-if="coverPreview" :src="coverPreview" class="a-cover-preview" alt="封面预览" />
          <span v-else class="a-file-name">{{ coverName || '必填，建议正方形' }}</span>
        </div>
        <div class="a-field a-file-pick">
          <span>音频</span>
          <input ref="input" type="file" accept="audio/*" hidden @change="pickMusic" />
          <button type="button" class="a-btn-ghost" @click="input?.click()">选择文件</button>
          <span class="a-file-name">{{ fileName || '未选择文件' }}</span>
        </div>
        <p class="a-dialog-tip">封面必填（JPG / PNG / WebP / GIF，≤5MB）；音频支持 MP3 / M4A / AAC / OGG / WAV / FLAC，单个不超过 20MB；站长上传后立即出现在全站播放器。</p>
        <p v-if="uploadError" class="a-dialog-err">{{ uploadError }}</p>
        <div class="a-dialog-ops">
          <button type="button" class="a-btn-ghost" :disabled="uploading" @click="dialogOpen = false">取消</button>
          <button type="button" class="a-btn a-btn-main" :disabled="uploading" @click="uploadMusic">
            {{ uploading ? '上传中…' : '确认上传' }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>
