<script setup lang="ts">
import { computed, inject, onMounted, ref } from 'vue';
import {
  ElButton,
  ElDialog,
  ElInput,
  ElMessage,
  ElMessageBox,
  ElOption,
  ElSelect,
  ElTag,
  ElTooltip
} from 'element-plus';

import { API_BASE, access, call, clearAuth, message, refreshSession } from './useAdminAuth';
import { NOTIFY_KEY } from './types';
import type { WallpaperEdition, WallpaperRow } from './types';
import {
  SCENES,
  invalidateWallpaper,
  normalizeScene,
  sceneLabel,
  type WallpaperScene,
  type WallpaperTone
} from '@/lib/wallpaper';

/**
 * 风格与背景管理：期数（栏目）→ 场景 两级组织。
 * - 一期 = 一批背景的快照分组，可一键应用到全部场景，也可一键回到站点原始版本。
 * - 每个场景独立生效，未配置时回退全站默认；视频强制静音循环。
 */
const notify = inject(NOTIFY_KEY)!;

const rows = ref<WallpaperRow[]>([]);
const editions = ref<WallpaperEdition[]>([]);
const loading = ref(false);
const failed = ref(false);
const busyId = ref('');

const scene = ref<WallpaperScene>('global');
const edition = ref('默认');

const sceneInfo = computed(() => SCENES.find((item) => item.key === scene.value)!);
const editionInfo = computed(() => editions.value.find((item) => item.name === edition.value) ?? null);

/** 上传弹窗的期数候选项：直接用后端返回的期数，去重并保证至少有一个「默认」 */
const editionOptions = computed(() => {
  const names = editions.value.map((item) => item.name);
  if (!names.includes('默认')) names.push('默认');
  return [...new Set(names)];
});

const filteredRows = computed(() =>
  rows.value.filter(
    (row) =>
      (row.edition || '默认') === edition.value &&
      normalizeScene(row.scene) === scene.value
  )
);
const activeRow = computed(() =>
  rows.value.find(
    (row) => normalizeScene(row.scene) === scene.value && row.active
  ) ?? null
);
const editionCountMap = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {};
  rows.value.forEach((row) => {
    const key = row.edition || '默认';
    map[key] = (map[key] ?? 0) + 1;
  });
  return map;
});

const sceneCountMap = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {};
  SCENES.forEach((item) => { map[item.key] = 0; });
  rows.value
    .filter((row) => (row.edition || '默认') === edition.value)
    .forEach((row) => {
      const key = normalizeScene(row.scene);
      map[key] = (map[key] ?? 0) + 1;
    });
  return map;
});

// ---------- 上传弹窗 ----------
const dialogOpen = ref(false);
const name = ref('');
const file = ref<File | null>(null);
const fileName = ref('');
const fileInput = ref<HTMLInputElement | null>(null);
const cover = ref<File | null>(null);
const coverName = ref('');
const coverInput = ref<HTMLInputElement | null>(null);
const filePreview = ref('');
const uploading = ref(false);
const uploadError = ref('');
const fileKind = ref<'image' | 'video' | ''>('');
const uploadScene = ref<WallpaperScene>('global');
const uploadTone = ref<WallpaperTone>('color');
const uploadEdition = ref('默认');

const VIDEO_MAX = 50 * 1024 * 1024;
const IMAGE_MAX = 5 * 1024 * 1024;

async function load() {
  loading.value = true;
  failed.value = false;
  try {
    const [list, ed] = await Promise.all([
      call('/blog/v1/admin/wallpapers') as Promise<WallpaperRow[]>,
      call('/blog/v1/admin/wallpapers/editions') as Promise<WallpaperEdition[]>
    ]);
    rows.value = list;
    editions.value = ed;
    if (!editions.value.some((item) => item.name === edition.value)) {
      edition.value = editions.value[0]?.name ?? '默认';
    }
  } catch (e) {
    failed.value = true;
    notify('err', message(e, '背景列表加载失败'));
  } finally {
    loading.value = false;
  }
}

function selectScene(next: WallpaperScene) {
  scene.value = next;
}

function selectEdition(next: string) {
  edition.value = next;
}

function pickFile(event: Event) {
  const el = event.target as HTMLInputElement;
  file.value = el.files?.[0] ?? null;
  fileName.value = file.value?.name ?? '';
  fileKind.value = '';
  filePreview.value = '';
  if (!file.value) return;
  const type = file.value.type || '';
  if (type.startsWith('image/')) {
    fileKind.value = 'image';
    filePreview.value = URL.createObjectURL(file.value);
  } else if (type.startsWith('video/')) {
    fileKind.value = 'video';
  }
}

function pickCover(event: Event) {
  const el = event.target as HTMLInputElement;
  cover.value = el.files?.[0] ?? null;
  coverName.value = cover.value?.name ?? '';
}

function size(bytes: number) {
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

function openDialog(createNew = false) {
  uploadError.value = '';
  name.value = '';
  file.value = null;
  fileName.value = '';
  fileKind.value = '';
  cover.value = null;
  coverName.value = '';
  if (filePreview.value) URL.revokeObjectURL(filePreview.value);
  filePreview.value = '';
  if (fileInput.value) fileInput.value.value = '';
  if (coverInput.value) coverInput.value.value = '';
  uploadScene.value = scene.value;
  uploadTone.value = 'color';
  // 点「新建一期」时期名留空，让用户直接输入第一期/第二期；否则沿用当前选中的期
  uploadEdition.value = createNew ? '' : edition.value || '默认';
  dialogOpen.value = true;
}

async function sendWallpaper(form: FormData) {
  return fetch(`${API_BASE}/blog/v1/admin/wallpapers`, {
    method: 'POST',
    headers: access.value ? { Authorization: `Bearer ${access.value}` } : {},
    body: form
  });
}

async function upload() {
  const target = file.value;
  if (!target) {
    uploadError.value = '请选择图片或视频文件';
    return;
  }
  const isVideo = fileKind.value === 'video';
  if (!isVideo && !fileKind.value) {
    uploadError.value = '仅支持 JPG / PNG / WebP / GIF 图片或 MP4 / WebM 视频';
    return;
  }
  if (target.size > (isVideo ? VIDEO_MAX : IMAGE_MAX)) {
    uploadError.value = isVideo ? '视频不能超过 50MB' : '图片不能超过 5MB';
    return;
  }
  uploading.value = true;
  uploadError.value = '';
  const form = new FormData();
  form.append('file', target);
  form.append('name', name.value.trim());
  form.append('scene', uploadScene.value);
  form.append('tone', uploadTone.value);
  form.append('edition', uploadEdition.value.trim() || '默认');
  if (isVideo && cover.value) form.append('cover', cover.value);
  try {
    let res = await sendWallpaper(form);
    if (res.status === 401 && refreshSession) {
      await refreshSession();
      res = await sendWallpaper(form);
    }
    const body = await res.json().catch(() => ({}));
    if (res.status === 401) {
      clearAuth();
      throw new Error(body.message || '登录已过期，请重新登录');
    }
    if (!res.ok || body.code !== 0) throw new Error(body.message || '上传失败');
    const created = body.data as WallpaperRow;
    edition.value = created.edition || '默认';
    scene.value = normalizeScene(created.scene);
    invalidateWallpaper();
    await load();
    dialogOpen.value = false;
    ElMessage.success(
      created.active
        ? `已上传并设为「${sceneLabel(created.scene)}」背景`
        : `已存入「${edition.value}」，点「启用」后生效`
    );
  } catch (e) {
    uploadError.value = message(e, '上传失败');
  } finally {
    uploading.value = false;
  }
}

async function activate(row: WallpaperRow) {
  if (row.active) return;
  busyId.value = row.id;
  try {
    await call(`/blog/v1/admin/wallpapers/${row.id}/activate`, { method: 'POST' });
    const targetScene = normalizeScene(row.scene);
    rows.value.forEach((item) => {
      if (normalizeScene(item.scene) === targetScene) item.active = item.id === row.id;
    });
    editions.value = await call('/blog/v1/admin/wallpapers/editions') as WallpaperEdition[];
    invalidateWallpaper();
    ElMessage.success(`已切换「${sceneLabel(targetScene)}」背景`);
  } catch (e) {
    notify('err', message(e, '切换失败'));
  } finally {
    busyId.value = '';
  }
}

async function applyEdition() {
  const target = edition.value;
  if (!target) return;
  try {
    await ElMessageBox.confirm(
      `将「${target}」里各场景的背景一次性应用？当前生效的配置会被替换。`,
      '应用整期',
      { confirmButtonText: '应用', cancelButtonText: '取消', type: 'warning' }
    );
  } catch {
    return;
  }
  busyId.value = `edition:${target}`;
  try {
    const count = await call(
      `/blog/v1/admin/wallpapers/editions/${encodeURIComponent(target)}/apply`,
      { method: 'POST' }
    ) as unknown as number;
    await load();
    invalidateWallpaper();
    ElMessage.success(`已应用「${target}」，${count} 个场景完成切换`);
  } catch (e) {
    notify('err', message(e, '应用失败'));
  } finally {
    busyId.value = '';
  }
}

async function resetScene() {
  const target = scene.value;
  try {
    await ElMessageBox.confirm(
      `「${sceneLabel(target)}」将恢复使用全站默认背景？`,
      '恢复默认',
      { confirmButtonText: '恢复', cancelButtonText: '取消', type: 'warning' }
    );
  } catch {
    return;
  }
  busyId.value = `scene:${target}`;
  try {
    await call(`/blog/v1/admin/wallpapers/scenes/${target}/reset`, { method: 'POST' });
    rows.value.forEach((item) => {
      if (normalizeScene(item.scene) === target) item.active = false;
    });
    invalidateWallpaper();
    ElMessage.success(`「${sceneLabel(target)}」已恢复全站默认背景`);
  } catch (e) {
    notify('err', message(e, '恢复默认失败'));
  } finally {
    busyId.value = '';
  }
}

async function resetAll() {
  try {
    await ElMessageBox.confirm(
      '清空所有场景的生效背景，整站回到最初内置的默认壁纸？已上传的背景会保留，随时可以再启用。',
      '一键回到原始版本',
      { confirmButtonText: '回到原始版本', cancelButtonText: '取消', type: 'warning' }
    );
  } catch {
    return;
  }
  busyId.value = 'reset-all';
  try {
    await call('/blog/v1/admin/wallpapers/reset-all', { method: 'POST' });
    rows.value.forEach((item) => { item.active = false; });
    await load();
    invalidateWallpaper();
    ElMessage.success('已回到原始版本，全站使用内置壁纸');
  } catch (e) {
    notify('err', message(e, '恢复失败'));
  } finally {
    busyId.value = '';
  }
}

async function renameEdition() {
  const current = edition.value;
  if (!current || current === '默认') return;
  try {
    const { value } = await ElMessageBox.prompt('给这一期换个名字', '重命名期数', {
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputValue: current,
      inputValidator: (v: string) => (v && v.trim() ? true : '名称不能为空')
    });
    const next = value.trim();
    if (!next || next === current) return;
    await call(
      `/blog/v1/admin/wallpapers/editions/${encodeURIComponent(current)}?name=${encodeURIComponent(next)}`,
      { method: 'PATCH' }
    );
    rows.value.forEach((row) => {
      if ((row.edition || '默认') === current) row.edition = next;
    });
    edition.value = next;
    await load();
    ElMessage.success('期数已重命名');
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') notify('err', message(e, '重命名失败'));
  }
}

async function deleteEdition() {
  const current = edition.value;
  if (!current || current === '默认') return;
  try {
    await ElMessageBox.confirm(
      `删除「${current}」及其中全部背景文件？此操作不可恢复。`,
      '删除期数',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'error' }
    );
  } catch {
    return;
  }
  busyId.value = `del-edition:${current}`;
  try {
    await call(`/blog/v1/admin/wallpapers/editions/${encodeURIComponent(current)}`, {
      method: 'DELETE'
    });
    rows.value = rows.value.filter((row) => (row.edition || '默认') !== current);
    edition.value = '默认';
    invalidateWallpaper();
    await load();
    ElMessage.success('期数已删除');
  } catch (e) {
    notify('err', message(e, '删除失败'));
  } finally {
    busyId.value = '';
  }
}

async function rename(row: WallpaperRow) {
  try {
    const { value } = await ElMessageBox.prompt('给这套背景起个名字', '重命名背景', {
      confirmButtonText: '保存',
      cancelButtonText: '取消',
      inputValue: row.name || ''
    });
    const next = value.trim();
    await call(`/blog/v1/admin/wallpapers/${row.id}?name=${encodeURIComponent(next)}`, {
      method: 'PATCH'
    });
    row.name = next;
    ElMessage.success('已重命名');
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') notify('err', message(e, '重命名失败'));
  }
}

async function remove(row: WallpaperRow) {
  try {
    await ElMessageBox.confirm(`删除背景「${row.name || '未命名'}」？`, '删除背景', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'error'
    });
  } catch {
    return;
  }
  busyId.value = row.id;
  try {
    await call(`/blog/v1/admin/wallpapers/${row.id}`, { method: 'DELETE' });
    rows.value = rows.value.filter((item) => item.id !== row.id);
    invalidateWallpaper();
    await load();
    ElMessage.success('已删除');
  } catch (e) {
    notify('err', message(e, '删除失败'));
  } finally {
    busyId.value = '';
  }
}

onMounted(load);
</script>

<template>
  <section class="a-module wp-studio">
    <div class="a-toolbar">
      <div class="a-chips">
        <el-tag type="primary" round effect="dark" size="small">风格工作室 · 期数 / 场景</el-tag>
        <el-tag round size="small" type="info">图片 / 视频</el-tag>
      </div>
      <div class="a-toolbar-actions">
        <el-button size="small" :loading="loading" @click="load">刷新</el-button>
        <el-tooltip content="清空所有场景的生效背景，整站回到内置默认壁纸" placement="bottom">
          <el-button size="small" :loading="busyId === 'reset-all'" @click="resetAll">回到原始版本</el-button>
        </el-tooltip>
        <el-button type="primary" size="small" @click="openDialog()">添加背景</el-button>
      </div>
    </div>

    <!-- 期数：一期 = 一批背景，可一键应用整期 -->
    <div class="a-edition-bar">
      <button
        type="button"
        class="a-edition-card is-original"
        :class="{ active: false }"
        @click="resetAll"
      >
        <span class="a-edition-cover">◇</span>
        <span class="a-edition-name">原始版本</span>
        <span class="a-edition-meta">内置壁纸</span>
      </button>
      <div
        v-for="item in editions"
        :key="item.name"
        class="a-edition-card"
        :class="{ active: edition === item.name }"
        role="button"
        tabindex="0"
        @click="selectEdition(item.name)"
        @keydown.enter="selectEdition(item.name)"
      >
        <span class="a-edition-cover">
          <img v-if="item.coverUrl" :src="item.coverUrl" alt="" loading="lazy" />
          <span v-else>✦</span>
          <i v-if="item.activeCount > 0" class="a-edition-live">{{ item.activeCount }} 处生效</i>
        </span>
        <span class="a-edition-name">{{ item.name }}</span>
        <span class="a-edition-meta">{{ item.total }} 套背景</span>
        <span class="a-edition-ops" @click.stop>
          <el-tooltip content="应用整期到所有场景" placement="top">
            <el-button
              link
              size="small"
              type="primary"
              :loading="busyId === `edition:${item.name}`"
              @click="applyEdition"
            >应用</el-button>
          </el-tooltip>
          <template v-if="item.name !== '默认'">
            <el-button link size="small" @click="renameEdition">改名</el-button>
            <el-button link size="small" type="danger" @click="deleteEdition">删除</el-button>
          </template>
        </span>
      </div>
      <button type="button" class="a-edition-card is-add" @click="openDialog(true)">
        <span class="a-edition-cover">＋</span>
        <span class="a-edition-name">新建一期</span>
        <span class="a-edition-meta">输入期名并上传</span>
      </button>
    </div>

    <!-- 场景：在当前期下按页面筛选 -->
    <div class="a-scene-tabs">
      <button
        v-for="item in SCENES"
        :key="item.key"
        type="button"
        :class="{ active: scene === item.key }"
        @click="selectScene(item.key)"
      >
        {{ item.label }}<em>{{ sceneCountMap[item.key] ?? 0 }}</em>
      </button>
    </div>

    <div class="a-scene-summary">
      <div>
        <strong>{{ edition }} / {{ sceneInfo.label }}</strong>
        <span>{{ sceneInfo.hint }}</span>
      </div>
      <div class="a-scene-state">
        <template v-if="activeRow">
          当前生效：<b>{{ activeRow.name || '未命名背景' }}</b>
        </template>
        <template v-else>未单独配置，跟随全站默认</template>
        <el-button size="small" :loading="busyId === `scene:${scene}`" @click="resetScene">恢复默认</el-button>
      </div>
    </div>

    <p class="a-module-hint">
      按「期数」批量换风格：上传时归入同一期，点「应用」即可整站切换；不想用后台图就点「回到原始版本」。
      视频自动静音循环，不会干扰音乐播放器。
    </p>

    <div v-if="loading" class="a-empty">加载中…</div>
    <div v-else-if="failed" class="a-empty">
      背景列表加载失败，<button type="button" class="a-link" @click="load">重试</button>
    </div>
    <div v-else-if="!filteredRows.length" class="a-empty">
      这一期的「{{ sceneInfo.label }}」还没有背景，点右上角「添加背景」上传第一套。
    </div>

    <div v-else class="a-grid-appearance">
      <article
        v-for="row in filteredRows"
        :key="row.id"
        class="a-wp-card"
        :class="{ 'is-active': row.active }"
      >
        <div class="a-wp-thumb">
          <video
            v-if="row.type === 'video'"
            :src="row.url"
            :poster="row.coverUrl"
            muted
            loop
            autoplay
            playsinline
          ></video>
          <img v-else :src="row.url" alt="" loading="lazy" />
          <span v-if="row.active" class="a-wp-flag">当前生效</span>
          <span class="a-wp-type">{{ row.type === 'video' ? '视频 · 静音' : '图片' }}</span>
          <span class="a-wp-tone">{{ row.tone === 'mono' ? '灰阶' : '彩色' }}</span>
        </div>
        <div class="a-wp-body">
          <div class="a-wp-name">{{ row.name || '未命名背景' }}</div>
          <div class="a-wp-meta">{{ size(row.sizeBytes) }} · {{ when(row.createdAt) }}</div>
          <div class="a-wp-ops">
            <el-button
              type="primary"
              size="small"
              :disabled="row.active"
              :loading="busyId === row.id"
              @click="activate(row)"
            >{{ row.active ? '使用中' : '启用' }}</el-button>
            <el-button size="small" @click="rename(row)">重命名</el-button>
            <el-button type="danger" size="small" :loading="busyId === row.id" @click="remove(row)">删除</el-button>
          </div>
        </div>
      </article>
    </div>

    <el-dialog v-model="dialogOpen" title="添加背景" width="min(520px, 92vw)" align-center>
      <div class="a-upload-form">
        <label class="a-field a-field-block">
          <span>归入期数</span>
          <el-input
            v-model="uploadEdition"
            clearable
            maxlength="40"
            placeholder="输入期名即可创建，如：第一期 / 第二期"
          />
          <span class="a-edition-quick" v-if="editionOptions.length">
            <em>已有期：</em>
            <button
              v-for="name in editionOptions"
              :key="name"
              type="button"
              :class="{ active: uploadEdition === name }"
              @click="uploadEdition = name"
            >{{ name }}</button>
          </span>
        </label>
        <label class="a-field a-field-block">
          <span>使用场景</span>
          <el-select v-model="uploadScene" style="width: 100%">
            <el-option v-for="item in SCENES" :key="item.key" :label="`${item.label} · ${item.hint}`" :value="item.key" />
          </el-select>
        </label>
        <label class="a-field a-field-block">
          <span>画面色调</span>
          <el-select v-model="uploadTone" style="width: 100%">
            <el-option label="原图彩色（留言墙推荐）" value="color" />
            <el-option label="灰阶氛围（更适合长文）" value="mono" />
          </el-select>
        </label>
        <label class="a-field">
          <span>名称</span>
          <el-input v-model="name" maxlength="80" placeholder="可留空，便于辨识，如「樱花湖畔」" />
        </label>
        <div class="a-field a-file-pick">
          <span>背景文件</span>
          <input ref="fileInput" type="file" accept="image/*,video/mp4,video/webm,video/ogg" hidden @change="pickFile" />
          <el-button size="small" @click="fileInput?.click()">选择图片 / 视频</el-button>
          <span class="a-file-name">{{ fileName || '未选择文件' }}</span>
        </div>
        <img v-if="fileKind === 'image' && filePreview" :src="filePreview" class="a-cover-preview" alt="预览" />
        <div v-if="fileKind === 'video'" class="a-field a-file-pick">
          <span>视频封面</span>
          <input ref="coverInput" type="file" accept="image/*" hidden @change="pickCover" />
          <el-button size="small" @click="coverInput?.click()">选择封面（可选）</el-button>
          <span class="a-file-name">{{ coverName || '留空则显示视频首帧' }}</span>
        </div>
        <p class="a-dialog-tip">
          图片支持 JPG / PNG / WebP / GIF（≤5MB）；视频支持 MP4 / WebM / OGV / MOV（≤50MB）。
          同一场景的第一套上传后自动启用，之后可按需切换。
        </p>
        <p v-if="uploadError" class="a-dialog-err">{{ uploadError }}</p>
      </div>
      <template #footer>
        <el-button :disabled="uploading" @click="dialogOpen = false">取消</el-button>
        <el-button type="primary" :loading="uploading" @click="upload">确认上传</el-button>
      </template>
    </el-dialog>
  </section>
</template>
