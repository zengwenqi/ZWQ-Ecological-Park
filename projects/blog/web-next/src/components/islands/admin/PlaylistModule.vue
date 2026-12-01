<script setup lang="ts">
import { computed, inject, onMounted, ref } from 'vue';
import { call, message } from './useAdminAuth';
import { NOTIFY_KEY } from './types';
import type { MusicRow, PlaylistDetail, PlaylistRow } from './types';

const notify = inject(NOTIFY_KEY)!;

const rows = ref<PlaylistRow[]>([]);
const loading = ref(false);
const failed = ref(false);
const kind = ref<'all' | 'system' | 'custom'>('all');
const keyword = ref('');

const KIND_LABEL: Record<string, string> = {
  system: '默认歌单',
  custom: '用户歌单',
  liked: '我喜欢的音乐'
};

const filtered = computed(() => {
  const word = keyword.value.trim().toLowerCase();
  return rows.value.filter((row) => {
    if (kind.value !== 'all' && row.kind !== kind.value) return false;
    if (!word) return true;
    return (
      row.name.toLowerCase().includes(word) ||
      (row.ownerName || '').toLowerCase().includes(word)
    );
  });
});

function when(value: string) {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString('zh-CN', { hour12: false });
}

async function load() {
  loading.value = true;
  failed.value = false;
  try {
    rows.value = (await call('/blog/v1/admin/playlists')) as PlaylistRow[];
  } catch (e) {
    failed.value = true;
    notify('err', message(e, '歌单加载失败'));
  } finally {
    loading.value = false;
  }
}

/* ---------- 新建 / 编辑 ---------- */

const editorOpen = ref(false);
const editorMode = ref<'create' | 'edit'>('create');
const editingId = ref('');
const name = ref('');
const description = ref('');
const visible = ref(true);
const saving = ref(false);
const editorError = ref('');

function openCreate() {
  editorMode.value = 'create';
  editingId.value = '';
  name.value = '';
  description.value = '';
  visible.value = true;
  editorError.value = '';
  editorOpen.value = true;
}

function openEdit(row: PlaylistRow) {
  editorMode.value = 'edit';
  editingId.value = row.id;
  name.value = row.name;
  description.value = row.description || '';
  visible.value = row.visibility === 1;
  editorError.value = '';
  editorOpen.value = true;
}

async function savePlaylist() {
  if (!name.value.trim()) {
    editorError.value = '请填写歌单名';
    return;
  }
  saving.value = true;
  editorError.value = '';
  const payload = {
    name: name.value.trim(),
    description: description.value.trim(),
    visibility: visible.value
  };
  try {
    if (editorMode.value === 'create') {
      await call('/blog/v1/admin/playlists', { method: 'POST', body: JSON.stringify(payload) });
      notify('ok', '已新建默认歌单');
    } else {
      await call(`/blog/v1/admin/playlists/${editingId.value}`, {
        method: 'PATCH',
        body: JSON.stringify(payload)
      });
      notify('ok', '歌单已更新');
    }
    editorOpen.value = false;
    await load();
  } catch (e) {
    editorError.value = message(e, '保存失败');
  } finally {
    saving.value = false;
  }
}

/* ---------- 删除 ---------- */

const confirmId = ref('');
let confirmTimer: ReturnType<typeof setTimeout> | null = null;

function removeFlow(row: PlaylistRow) {
  if (confirmId.value === row.id) {
    if (confirmTimer) clearTimeout(confirmTimer);
    confirmId.value = '';
    void removePlaylist(row);
    return;
  }
  confirmId.value = row.id;
  if (confirmTimer) clearTimeout(confirmTimer);
  confirmTimer = setTimeout(() => {
    confirmId.value = '';
  }, 3000);
}

async function removePlaylist(row: PlaylistRow) {
  try {
    await call(`/blog/v1/admin/playlists/${row.id}`, { method: 'DELETE' });
    notify('ok', '歌单已删除');
    await load();
  } catch (e) {
    notify('err', message(e, '删除失败'));
  }
}

/* ---------- 曲目管理 ---------- */

const detailId = ref('');
const detail = ref<PlaylistDetail | null>(null);
const detailLoading = ref(false);
const library = ref<MusicRow[]>([]);
const libraryLoaded = ref(false);
const trackQuery = ref('');
const trackBusy = ref('');
const trackToRemove = ref('');

const candidates = computed(() => {
  const word = trackQuery.value.trim().toLowerCase();
  const picked = new Set((detail.value?.tracks ?? []).map((track) => track.id));
  return library.value
    .filter((track) => !picked.has(track.id))
    .filter((track) => {
      if (!word) return true;
      return track.title.toLowerCase().includes(word) || (track.artist || '').toLowerCase().includes(word);
    })
    .slice(0, 30);
});

async function loadLibrary() {
  if (libraryLoaded.value) return;
  try {
    library.value = (await call('/blog/v1/music')) as MusicRow[];
    libraryLoaded.value = true;
  } catch {
    // 曲库加载失败不阻塞歌单查看
  }
}

async function openDetail(row: PlaylistRow) {
  detailId.value = row.id;
  detail.value = null;
  trackQuery.value = '';
  trackToRemove.value = '';
  detailLoading.value = true;
  void loadLibrary();
  await loadDetail();
}

async function loadDetail() {
  if (!detailId.value) return;
  detailLoading.value = true;
  try {
    detail.value = (await call(`/blog/v1/admin/playlists/${detailId.value}`)) as PlaylistDetail;
  } catch (e) {
    notify('err', message(e, '歌单详情加载失败'));
    detailId.value = '';
  } finally {
    detailLoading.value = false;
  }
}

async function addTrack(track: MusicRow) {
  if (!detailId.value) return;
  trackBusy.value = track.id;
  try {
    await call(`/blog/v1/admin/playlists/${detailId.value}/tracks`, {
      method: 'POST',
      body: JSON.stringify({ trackId: track.id })
    });
    notify('ok', `已加入「${track.title}」`);
    await loadDetail();
    await load();
  } catch (e) {
    notify('err', message(e, '加入歌单失败'));
  } finally {
    trackBusy.value = '';
  }
}

async function removeTrack(track: MusicRow) {
  if (!detailId.value) return;
  if (trackToRemove.value !== track.id) {
    trackToRemove.value = track.id;
    return;
  }
  trackToRemove.value = '';
  trackBusy.value = track.id;
  try {
    await call(`/blog/v1/admin/playlists/${detailId.value}/tracks/${track.id}`, { method: 'DELETE' });
    notify('ok', `已移除「${track.title}」`);
    await loadDetail();
    await load();
  } catch (e) {
    notify('err', message(e, '移除失败'));
  } finally {
    trackBusy.value = '';
  }
}

onMounted(load);
</script>

<template>
  <section class="a-module">
    <div class="a-toolbar">
      <div class="a-chips">
        <button type="button" :class="{ active: kind === 'all' }" @click="kind = 'all'">全部</button>
        <button type="button" :class="{ active: kind === 'system' }" @click="kind = 'system'">默认歌单</button>
        <button type="button" :class="{ active: kind === 'custom' }" @click="kind = 'custom'">用户歌单</button>
      </div>
      <div class="a-search">
        <input v-model="keyword" type="search" placeholder="按歌单名 / 归属人过滤" />
      </div>
      <button type="button" class="a-btn-ghost" @click="load">刷新</button>
      <button type="button" class="a-btn a-btn-main" @click="openCreate">新建歌单</button>
    </div>

    <p class="a-module-hint">
      默认歌单面向所有访客展示；用户歌单由登录用户自建，「我喜欢的音乐」属于个人偏好，不在此列表显示。
    </p>

    <div v-if="loading" class="a-empty">加载中…</div>
    <div v-else-if="failed" class="a-empty">
      加载失败，<button type="button" class="a-link" @click="load">重试</button>
    </div>
    <div v-else-if="!filtered.length" class="a-empty">
      {{ keyword.trim() || kind !== 'all' ? '该筛选下没有歌单' : '还没有歌单，点击右上角「新建歌单」创建默认歌单' }}
    </div>

    <div v-else class="a-table a-grid-playlists">
      <div class="a-row a-row-head">
        <span class="a-cell">歌单</span>
        <span class="a-cell">归属</span>
        <span class="a-cell">曲目</span>
        <span class="a-cell">可见性</span>
        <span class="a-cell">创建时间</span>
        <span class="a-cell a-cell-ops">操作</span>
      </div>
      <div v-for="row in filtered" :key="row.id" class="a-row">
        <span class="a-cell a-cell-content">
          <span class="a-cell-nick">{{ row.name }}</span>
          <span v-if="row.description" class="a-cell-dim a-clamp">{{ row.description }}</span>
        </span>
        <span class="a-cell a-cell-dim">{{ KIND_LABEL[row.kind] || row.kind }} · {{ row.ownerName || '—' }}</span>
        <span class="a-cell">{{ row.trackCount }}</span>
        <span class="a-cell">
          <span class="a-status" :class="row.visibility === 1 ? 'st-published' : 'st-draft'">
            {{ row.visibility === 1 ? '公开' : '私密' }}
          </span>
        </span>
        <span class="a-cell a-cell-time">{{ when(row.createdAt) }}</span>
        <span class="a-cell a-cell-ops">
          <button type="button" class="a-btn-ghost" @click="openDetail(row)">曲目</button>
          <button type="button" class="a-btn-ghost" @click="openEdit(row)">编辑</button>
          <button
            type="button"
            class="a-btn-danger"
            :class="{ armed: confirmId === row.id }"
            @click="removeFlow(row)"
          >{{ confirmId === row.id ? '确认删除?' : '删除' }}</button>
        </span>
      </div>
    </div>

    <!-- 新建 / 编辑弹层 -->
    <div v-if="editorOpen" class="a-dialog" @click.self="editorOpen = false">
      <div class="a-dialog-card">
        <h3>{{ editorMode === 'create' ? '新建默认歌单' : '编辑歌单' }}</h3>
        <label class="a-field">
          <span>名称</span>
          <input v-model="name" type="text" maxlength="80" placeholder="必填" />
        </label>
        <label class="a-field">
          <span>简介</span>
          <input v-model="description" type="text" maxlength="255" placeholder="可留空" />
        </label>
        <label class="a-field a-check">
          <input v-model="visible" type="checkbox" />
          <span>对访客公开（访客可在 /music 直接收听）</span>
        </label>
        <p v-if="editorError" class="a-dialog-err">{{ editorError }}</p>
        <div class="a-dialog-ops">
          <button type="button" class="a-btn-ghost" :disabled="saving" @click="editorOpen = false">取消</button>
          <button type="button" class="a-btn a-btn-main" :disabled="saving" @click="savePlaylist">
            {{ saving ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 曲目管理弹层 -->
    <div v-if="detailId" class="a-dialog" @click.self="detailId = ''">
      <div class="a-dialog-card a-dialog-wide">
        <h3>曲目管理 · {{ detail?.playlist.name || '加载中…' }}</h3>

        <div v-if="detailLoading" class="a-empty a-empty-inline">加载中…</div>
        <template v-else-if="detail">
          <div v-if="!detail.tracks.length" class="a-empty a-empty-inline">歌单还没有曲目，从下方曲库添加</div>
          <ul v-else class="a-track-list">
            <li v-for="track in detail.tracks" :key="track.id" class="a-track-item">
              <img v-if="track.coverUrl" :src="track.coverUrl" class="a-cover-thumb" alt="" />
              <span v-else class="a-cover-thumb a-cover-empty">♪</span>
              <span class="a-track-info">
                <span class="a-track-title">{{ track.title }}</span>
                <span class="a-cell-dim">{{ track.artist || '未知艺人' }}</span>
              </span>
              <button
                type="button"
                class="a-btn-danger"
                :class="{ armed: trackToRemove === track.id }"
                :disabled="trackBusy === track.id"
                @click="removeTrack(track)"
              >{{ trackToRemove === track.id ? '确认移除?' : '移除' }}</button>
            </li>
          </ul>

          <div class="a-track-picker">
            <input v-model="trackQuery" type="search" placeholder="搜索已发布曲目，点击加入歌单" />
            <div v-if="candidates.length" class="a-track-candidates">
              <button
                v-for="track in candidates"
                :key="track.id"
                type="button"
                class="a-track-candidate"
                :disabled="trackBusy === track.id"
                @click="addTrack(track)"
              >
                <img v-if="track.coverUrl" :src="track.coverUrl" class="a-cover-thumb" alt="" />
                <span class="a-track-info">
                  <span class="a-track-title">{{ track.title }}</span>
                  <span class="a-cell-dim">{{ track.artist || '未知艺人' }}</span>
                </span>
                <span class="a-track-add">＋</span>
              </button>
            </div>
            <p v-else class="a-cell-dim a-track-empty">
              {{ libraryLoaded ? '没有可加入的曲目，先去曲库上传或审核通过' : '曲库加载中…' }}
            </p>
          </div>
        </template>

        <div class="a-dialog-ops">
          <button type="button" class="a-btn-ghost" @click="detailId = ''">关闭</button>
        </div>
      </div>
    </div>
  </section>
</template>
