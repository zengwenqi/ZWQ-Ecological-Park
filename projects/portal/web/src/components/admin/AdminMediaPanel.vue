<script setup lang="ts">
/**
 * 媒体库：左侧集合、中间网格、右侧详情。
 * 上传队列带进度与分片、集合管理使用站内对话框，不再触发浏览器原生弹窗。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { adminApi, uploadMediaFile } from '../../api/admin';
import type { MediaAsset, MediaCollection, MediaUsage } from '../../api/types';
import { formatBytes, thumbOf } from '../../utils/media';

const PAGE_SIZE = 36;
const SUPPORTED_NAME = /\.(jpe?g|png|webp|gif|mp4|webm|ogv|mov)$/i;
const SUPPORTED_TYPE = /^(image\/(jpeg|png|webp|gif)|video\/(mp4|webm|ogg|quicktime))$/;
/** 内部拖拽素材用的私有类型，用来和从系统拖入文件区分开 */
const CARD_DRAG_TYPE = 'application/x-portal-media';

type StatusFilter = 'active' | 'trashed';
type UploadPhase = 'queued' | 'uploading' | 'processing' | 'done' | 'error';

interface UploadTask {
  id: string;
  file: File;
  percent: number;
  phase: UploadPhase;
  error: string;
  controller: AbortController;
}

interface CollectionDialog {
  open: boolean;
  mode: 'create' | 'rename';
  id: string;
  name: string;
  saving: boolean;
  error: string;
}

interface ConfirmDialog {
  open: boolean;
  title: string;
  message: string;
  confirmText: string;
  danger: boolean;
  busy: boolean;
  action: (() => Promise<void>) | null;
}

const items = ref<MediaAsset[]>([]);
const collections = ref<MediaCollection[]>([]);
const total = ref(0);
const page = ref(1);
const status = ref<StatusFilter>('active');
const kind = ref<'' | 'image' | 'video'>('');
const collectionFilter = ref('');
const query = ref('');
const loading = ref(false);
const error = ref('');
const notice = ref('');

const selected = ref<MediaAsset | null>(null);
const usage = ref<MediaUsage[]>([]);
const usageLoading = ref(false);

const edit = ref({
  title: '',
  alt: '',
  caption: '',
  credit: '',
  license: '',
  tags: '',
  collectionId: null as string | null,
  focalX: 0.5,
  focalY: 0.5
});

const uploadInput = ref<HTMLInputElement | null>(null);
const replaceInput = ref<HTMLInputElement | null>(null);
const collectionNameInput = ref<HTMLInputElement | null>(null);

const uploadTasks = ref<UploadTask[]>([]);
const queueRunning = ref(false);
const dragActive = ref(false);
const draggingId = ref('');
const dropTarget = ref('');
let dragDepth = 0;
let uploadSeq = 0;
let searchTimer: number | undefined;
let noticeTimer: number | undefined;

const collectionDialog = ref<CollectionDialog>({
  open: false,
  mode: 'create',
  id: '',
  name: '',
  saving: false,
  error: ''
});

const confirmDialog = ref<ConfirmDialog>({
  open: false,
  title: '',
  message: '',
  confirmText: '确认',
  danger: false,
  busy: false,
  action: null
});

const hasMore = computed(() => items.value.length < total.value);
const selectedIsVideo = computed(() => selected.value?.kind === 'video');
const selectedFocalStyle = computed(() => ({
  objectPosition: `${Math.round(edit.value.focalX * 100)}% ${Math.round(edit.value.focalY * 100)}%`
}));
const activeUploadCount = computed(
  () => uploadTasks.value.filter((task) => task.phase === 'queued' || task.phase === 'uploading' || task.phase === 'processing').length
);
const queuePercent = computed(() => {
  const totalBytes = uploadTasks.value.reduce((sum, task) => sum + Math.max(1, task.file.size), 0);
  if (!totalBytes) {
    return 0;
  }
  const loaded = uploadTasks.value.reduce(
    (sum, task) => sum + Math.max(1, task.file.size) * (task.percent / 100),
    0
  );
  return Math.round((loaded / totalBytes) * 100);
});
const uploadTargetCollection = computed(() =>
  collectionFilter.value && collectionFilter.value !== 'none' ? collectionFilter.value : null
);
const viewTitle = computed(() => {
  if (status.value === 'trashed') {
    return '回收站';
  }
  if (collectionFilter.value === 'none') {
    return '未归档';
  }
  const found = collections.value.find((item) => item.id === collectionFilter.value);
  return found ? found.name : '全部素材';
});

function showNotice(message: string): void {
  notice.value = message;
  error.value = '';
  window.clearTimeout(noticeTimer);
  noticeTimer = window.setTimeout(() => {
    notice.value = '';
  }, 4000);
}

function showError(message: string): void {
  error.value = message;
  notice.value = '';
}

async function load(reset = true): Promise<void> {
  if (reset) {
    page.value = 1;
  }
  loading.value = true;
  error.value = '';
  try {
    const result = await adminApi.media({
      status: status.value,
      kind: kind.value,
      collection: status.value === 'trashed' ? '' : collectionFilter.value,
      q: query.value.trim(),
      page: page.value,
      size: PAGE_SIZE
    });
    total.value = result.total;
    items.value = reset ? result.items : [...items.value, ...result.items];
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '媒体库加载失败');
  } finally {
    loading.value = false;
  }
}

async function loadCollections(): Promise<void> {
  try {
    collections.value = await adminApi.collections();
  } catch {
    collections.value = [];
  }
}

function syncEdit(asset: MediaAsset): void {
  edit.value = {
    title: asset.meta.title ?? '',
    alt: asset.meta.alt ?? '',
    caption: asset.meta.caption ?? '',
    credit: asset.meta.credit ?? '',
    license: asset.meta.license ?? '',
    tags: (asset.meta.tags ?? []).join(', '),
    collectionId: asset.meta.collectionId,
    focalX: asset.meta.focal?.x ?? 0.5,
    focalY: asset.meta.focal?.y ?? 0.5
  };
}

async function select(asset: MediaAsset): Promise<void> {
  selected.value = asset;
  syncEdit(asset);
  notice.value = '';
  usage.value = [];
  usageLoading.value = true;
  try {
    usage.value = await adminApi.mediaUsage(asset.id);
  } catch {
    usage.value = [];
  } finally {
    usageLoading.value = false;
  }
}

function replaceInList(asset: MediaAsset): void {
  items.value = items.value.map((item) => (item.id === asset.id ? asset : item));
  if (selected.value?.id === asset.id) {
    selected.value = asset;
  }
}

async function saveMeta(): Promise<void> {
  if (!selected.value) {
    return;
  }
  error.value = '';
  notice.value = '';
  try {
    const saved = await adminApi.patchMedia(selected.value.id, {
      title: edit.value.title,
      alt: edit.value.alt,
      caption: edit.value.caption,
      credit: edit.value.credit,
      license: edit.value.license,
      tags: edit.value.tags.split(',').map((tag) => tag.trim()).filter(Boolean),
      collectionId: edit.value.collectionId ?? '',
      focalX: edit.value.focalX,
      focalY: edit.value.focalY
    });
    replaceInList(saved);
    syncEdit(saved);
    showNotice('元数据已保存');
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '保存失败');
  }
}

function setFocal(event: MouseEvent): void {
  const target = event.currentTarget as HTMLElement;
  const rect = target.getBoundingClientRect();
  edit.value.focalX = Number(Math.min(1, Math.max(0, (event.clientX - rect.left) / rect.width)).toFixed(3));
  edit.value.focalY = Number(Math.min(1, Math.max(0, (event.clientY - rect.top) / rect.height)).toFixed(3));
}

function resetFocal(): void {
  edit.value.focalX = 0.5;
  edit.value.focalY = 0.5;
  showNotice('焦点已重置，记得保存元数据');
}

function isSupportedFile(file: File): boolean {
  return SUPPORTED_TYPE.test(file.type) || SUPPORTED_NAME.test(file.name);
}

function enqueueFiles(files: FileList | File[]): void {
  const list = Array.from(files);
  if (!list.length) {
    return;
  }
  const unsupported: string[] = [];
  let added = 0;
  for (const file of list) {
    if (!file.size) {
      continue;
    }
    if (!isSupportedFile(file)) {
      unsupported.push(file.name);
      continue;
    }
    uploadTasks.value.push({
      id: `task-${(uploadSeq += 1)}`,
      file,
      percent: 0,
      phase: 'queued',
      error: '',
      controller: new AbortController()
    });
    added += 1;
  }
  if (unsupported.length) {
    showError(`已忽略 ${unsupported.length} 个不支持的文件：${unsupported.slice(0, 2).join('、')}${unsupported.length > 2 ? ' 等' : ''}`);
  }
  if (added) {
    if (status.value === 'trashed') {
      status.value = 'active';
      collectionFilter.value = '';
      void load(true);
    }
    void runQueue();
  }
}

function uploadFiles(event: Event): void {
  const input = event.target as HTMLInputElement;
  if (input.files?.length) {
    enqueueFiles(input.files);
  }
  input.value = '';
}

async function runQueue(): Promise<void> {
  if (queueRunning.value) {
    return;
  }
  queueRunning.value = true;
  let uploaded = 0;
  let lastAsset: MediaAsset | null = null;
  try {
    for (;;) {
      const task = uploadTasks.value.find((item) => item.phase === 'queued');
      if (!task) {
        break;
      }
      task.phase = 'uploading';
      task.error = '';
      try {
        const asset = await uploadMediaFile(task.file, {
          collectionId: uploadTargetCollection.value,
          signal: task.controller.signal,
          onProgress: (progress) => {
            const current = uploadTasks.value.find((item) => item.id === task.id);
            if (!current) {
              return;
            }
            current.percent = progress.percent;
            if (progress.phase === 'processing') {
              current.phase = 'processing';
            }
          }
        });
        task.phase = 'done';
        task.percent = 100;
        uploaded += 1;
        lastAsset = asset;
        showNotice(`「${task.file.name}」上传完成`);
      } catch (ex) {
        task.phase = 'error';
        task.percent = task.controller.signal.aborted ? task.percent : 0;
        task.error = task.controller.signal.aborted
          ? '已取消'
          : ex instanceof Error
            ? ex.message
            : '上传失败';
      }
    }
  } finally {
    queueRunning.value = false;
    if (uploaded > 0) {
      status.value = 'active';
      await load(true);
      if (lastAsset) {
        await select(lastAsset);
      }
    }
  }
}

function cancelTask(task: UploadTask): void {
  if (task.phase === 'queued') {
    task.phase = 'error';
    task.error = '已取消';
    task.controller.abort();
    return;
  }
  task.controller.abort();
}

function retryTask(task: UploadTask): void {
  if (task.phase !== 'error' && task.phase !== 'done') {
    return;
  }
  task.phase = 'queued';
  task.percent = 0;
  task.error = '';
  task.controller = new AbortController();
  void runQueue();
}

function clearFinished(): void {
  uploadTasks.value = uploadTasks.value.filter((task) => task.phase !== 'done' && task.phase !== 'error');
}

function taskStatusText(task: UploadTask): string {
  switch (task.phase) {
    case 'queued':
      return '排队中';
    case 'uploading':
      return `上传中 ${task.percent}%`;
    case 'processing':
      return '服务端处理中…';
    case 'done':
      return '已完成';
    default:
      return task.error || '上传失败';
  }
}

function hasFiles(event: DragEvent): boolean {
  if (draggingId.value) {
    return false;
  }
  const types = Array.from(event.dataTransfer?.types ?? []);
  if (types.includes(CARD_DRAG_TYPE)) {
    return false;
  }
  return types.includes('Files');
}

function onDragEnter(event: DragEvent): void {
  if (!hasFiles(event)) {
    return;
  }
  dragDepth += 1;
  dragActive.value = true;
}

function onDragOver(event: DragEvent): void {
  if (hasFiles(event)) {
    event.preventDefault();
  }
}

function onDragLeave(): void {
  dragDepth = Math.max(0, dragDepth - 1);
  if (!dragDepth) {
    dragActive.value = false;
  }
}

function onDrop(event: DragEvent): void {
  event.preventDefault();
  dragDepth = 0;
  dragActive.value = false;
  // 内部拖拽中途放回网格时不上传，避免把卡片当成新文件再传一次
  if (draggingId.value) {
    return;
  }
  if (event.dataTransfer?.files?.length) {
    enqueueFiles(event.dataTransfer.files);
  }
}

async function replaceFile(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file || !selected.value) {
    return;
  }
  error.value = '';
  try {
    const saved = await adminApi.replaceMedia(selected.value.id, file);
    replaceInList(saved);
    syncEdit(saved);
    await load(true);
    showNotice('文件已替换，引用地址不变');
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '替换失败');
  }
}

async function trash(): Promise<void> {
  if (!selected.value) {
    return;
  }
  error.value = '';
  try {
    await adminApi.trashMedia(selected.value.id);
    selected.value = null;
    await load(true);
    showNotice('已移入回收站');
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '无法移入回收站');
  }
}

async function restore(): Promise<void> {
  if (!selected.value) {
    return;
  }
  error.value = '';
  try {
    await adminApi.restoreMedia(selected.value.id);
    selected.value = null;
    await load(true);
    showNotice('已恢复');
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '恢复失败');
  }
}

function purge(): void {
  if (!selected.value) {
    return;
  }
  const asset = selected.value;
  askConfirm({
    title: '彻底删除素材',
    message: '删除后文件和元数据都无法恢复，确认继续？',
    confirmText: '彻底删除',
    danger: true,
    action: async () => {
      await adminApi.purgeMedia(asset.id);
      selected.value = null;
      await load(true);
      showNotice('已彻底删除');
    }
  });
}

async function quickTrash(asset: MediaAsset): Promise<void> {
  try {
    await adminApi.trashMedia(asset.id);
    if (selected.value?.id === asset.id) {
      selected.value = null;
    }
    await load(true);
    showNotice(`「${asset.meta.title || asset.original.filename}」已移入回收站`);
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '无法移入回收站');
  }
}

async function quickRestore(asset: MediaAsset): Promise<void> {
  try {
    await adminApi.restoreMedia(asset.id);
    await load(true);
    showNotice(`「${asset.meta.title || asset.original.filename}」已恢复`);
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '恢复失败');
  }
}

function emptyTrash(): void {
  askConfirm({
    title: '清空回收站',
    message: '回收站中的素材会被彻底删除且无法恢复；仍被内容引用的素材会自动跳过。',
    confirmText: '清空回收站',
    danger: true,
    action: async () => {
      const result = await adminApi.emptyTrash();
      selected.value = null;
      await load(true);
      showNotice(result.skipped
        ? `已删除 ${result.deleted} 个，${result.skipped} 个仍被引用已保留`
        : `已清空 ${result.deleted} 个素材`);
    }
  });
}

function onCardDragStart(event: DragEvent, asset: MediaAsset): void {
  draggingId.value = asset.id;
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData(CARD_DRAG_TYPE, asset.id);
    event.dataTransfer.setData('text/plain', asset.id);
  }
}

function onCardDragEnd(): void {
  draggingId.value = '';
  dropTarget.value = '';
}

function onTargetDragOver(event: DragEvent, target: string): void {
  if (!draggingId.value) {
    return;
  }
  event.preventDefault();
  if (event.dataTransfer) {
    event.dataTransfer.dropEffect = 'move';
  }
  dropTarget.value = target;
}

function onTargetDragLeave(target: string): void {
  if (dropTarget.value === target) {
    dropTarget.value = '';
  }
}

async function onTargetDrop(event: DragEvent, target: string): Promise<void> {
  event.preventDefault();
  const assetId = draggingId.value || event.dataTransfer?.getData('text/plain') || '';
  draggingId.value = '';
  dropTarget.value = '';
  if (!assetId) {
    return;
  }
  const collectionId = target === 'all' || target === 'none' ? null : target;
  const asset = items.value.find((item) => item.id === assetId);
  if (asset && (asset.meta.collectionId ?? null) === collectionId) {
    return;
  }
  const label = collections.value.find((item) => item.id === collectionId)?.name ?? '';
  try {
    const saved = await adminApi.patchMedia(assetId, { collectionId: collectionId ?? '' });
    replaceInList(saved);
    if (selected.value?.id === assetId) {
      syncEdit(saved);
    }
    await load(true);
    showNotice(collectionId ? `已归入「${label}」` : '已移出集合');
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '移动素材失败');
  }
}

function openCreateCollection(): void {
  collectionDialog.value = { open: true, mode: 'create', id: '', name: '', saving: false, error: '' };
  nextTick(() => collectionNameInput.value?.focus());
}

function openRenameCollection(item: MediaCollection): void {
  collectionDialog.value = { open: true, mode: 'rename', id: item.id, name: item.name, saving: false, error: '' };
  nextTick(() => {
    collectionNameInput.value?.focus();
    collectionNameInput.value?.select();
  });
}

function closeCollectionDialog(): void {
  if (collectionDialog.value.saving) {
    return;
  }
  collectionDialog.value.open = false;
}

async function submitCollection(): Promise<void> {
  const dialog = collectionDialog.value;
  const name = dialog.name.trim();
  if (!name) {
    dialog.error = '请输入集合名称';
    return;
  }
  if (name.length > 30) {
    dialog.error = '集合名称最多 30 个字符';
    return;
  }
  dialog.saving = true;
  dialog.error = '';
  try {
    if (dialog.mode === 'create') {
      await adminApi.createCollection(name);
      await loadCollections();
      showNotice(`集合「${name}」已创建`);
    } else {
      await adminApi.renameCollection(dialog.id, name);
      await loadCollections();
      showNotice('集合已重命名');
    }
    dialog.open = false;
  } catch (ex) {
    dialog.error = ex instanceof Error ? ex.message : '保存集合失败';
  } finally {
    dialog.saving = false;
  }
}

function removeCollection(item: MediaCollection): void {
  askConfirm({
    title: '删除集合',
    message: `删除「${item.name}」后，集合内素材会保留并变为未归档。`,
    confirmText: '删除集合',
    danger: true,
    action: async () => {
      await adminApi.deleteCollection(item.id);
      if (collectionFilter.value === item.id) {
        collectionFilter.value = '';
      }
      await Promise.all([loadCollections(), load(true)]);
      showNotice('集合已删除');
    }
  });
}

function askConfirm(options: {
  title: string;
  message: string;
  confirmText: string;
  danger: boolean;
  action: () => Promise<void>;
}): void {
  confirmDialog.value = {
    open: true,
    title: options.title,
    message: options.message,
    confirmText: options.confirmText,
    danger: options.danger,
    busy: false,
    action: options.action
  };
}

function closeConfirm(): void {
  if (confirmDialog.value.busy) {
    return;
  }
  confirmDialog.value.open = false;
}

async function runConfirm(): Promise<void> {
  const dialog = confirmDialog.value;
  if (!dialog.action) {
    return;
  }
  dialog.busy = true;
  try {
    await dialog.action();
    dialog.open = false;
  } catch (ex) {
    showError(ex instanceof Error ? ex.message : '操作失败');
    dialog.open = false;
  } finally {
    dialog.busy = false;
  }
}

function chooseCollection(id: string): void {
  collectionFilter.value = id;
  status.value = 'active';
  selected.value = null;
  void load(true);
}

function startTrashView(): void {
  status.value = 'trashed';
  collectionFilter.value = '';
  selected.value = null;
  void load(true);
}

function setKind(next: '' | 'image' | 'video'): void {
  if (kind.value === next) {
    return;
  }
  kind.value = next;
  void load(true);
}

function runSearch(): void {
  window.clearTimeout(searchTimer);
  void load(true);
}

async function copyUrl(): Promise<void> {
  if (!selected.value) {
    return;
  }
  try {
    await navigator.clipboard.writeText(`/portal/v1/media/${selected.value.original.key}`);
    showNotice('地址已复制');
  } catch {
    showError('浏览器阻止了剪贴板访问，请手动复制');
  }
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key !== 'Escape') {
    return;
  }
  if (collectionDialog.value.open) {
    closeCollectionDialog();
    return;
  }
  if (confirmDialog.value.open) {
    closeConfirm();
    return;
  }
  if (selected.value) {
    selected.value = null;
  }
}

function loadMore(): void {
  page.value += 1;
  void load(false);
}

watch(query, () => {
  window.clearTimeout(searchTimer);
  searchTimer = window.setTimeout(() => {
    void load(true);
  }, 350);
});

onMounted(async () => {
  window.addEventListener('keydown', onKeydown);
  await Promise.all([load(true), loadCollections()]);
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown);
  window.clearTimeout(searchTimer);
  window.clearTimeout(noticeTimer);
  for (const task of uploadTasks.value) {
    if (task.phase === 'queued' || task.phase === 'uploading' || task.phase === 'processing') {
      task.controller.abort();
    }
  }
});
</script>

<template>
  <div class="media-admin" :class="{ 'has-detail': !!selected }">
    <aside class="admin-panel media-side">
      <header class="media-side-top">
        <div>
          <h2>媒体库</h2>
          <p class="admin-hint">{{ collections.length }} 个集合 · {{ total }} 个素材</p>
        </div>
        <button type="button" class="admin-btn admin-btn-sm" @click="uploadInput?.click()">上传</button>
      </header>

      <nav class="media-nav">
        <button
          type="button"
          :class="{ active: status === 'active' && !collectionFilter, 'drop-target': dropTarget === 'all' }"
          @click="chooseCollection('')"
          @dragover="onTargetDragOver($event, 'all')"
          @dragleave="onTargetDragLeave('all')"
          @drop="onTargetDrop($event, 'all')"
        >
          <span>全部素材</span>
          <em v-if="status === 'active' && !collectionFilter" class="mono">{{ total }}</em>
        </button>
        <button
          type="button"
          :class="{ active: collectionFilter === 'none' && status === 'active', 'drop-target': dropTarget === 'none' }"
          @click="chooseCollection('none')"
          @dragover="onTargetDragOver($event, 'none')"
          @dragleave="onTargetDragLeave('none')"
          @drop="onTargetDrop($event, 'none')"
        >
          <span>未归档</span>
        </button>
        <button type="button" :class="{ active: status === 'trashed' }" @click="startTrashView">
          <span>回收站</span>
        </button>
      </nav>

      <div class="media-side-head">
        <span>集合</span>
        <button type="button" class="media-link" @click="openCreateCollection">+ 新建集合</button>
      </div>
      <div class="media-collections">
        <div
          v-for="item in collections"
          :key="item.id"
          class="media-collection"
          :class="{ active: collectionFilter === item.id && status === 'active', 'drop-target': dropTarget === item.id }"
          @dragover="onTargetDragOver($event, item.id)"
          @dragleave="onTargetDragLeave(item.id)"
          @drop="onTargetDrop($event, item.id)"
        >
          <button type="button" class="media-collection-main" @click="chooseCollection(item.id)">
            {{ item.name }}
          </button>
          <span class="media-collection-tools">
            <button type="button" title="重命名" @click.stop="openRenameCollection(item)">✎</button>
            <button type="button" title="删除" @click.stop="removeCollection(item)">×</button>
          </span>
        </div>
        <p v-if="!collections.length" class="admin-hint media-collection-empty">
          还没有集合，按项目或主题归档会更清晰。
        </p>
      </div>

      <div class="media-side-tip">
        <span class="media-side-tip-icon">↥</span>
        <p>把素材拖到集合即可归档，拖到「全部素材」或「未归档」即移出集合；拖入文件可直接上传。</p>
      </div>
    </aside>

    <section
      class="media-main"
      @dragenter="onDragEnter"
      @dragover="onDragOver"
      @dragleave="onDragLeave"
      @drop="onDrop"
    >
      <div class="media-toolbar">
        <label class="media-search">
          <span aria-hidden="true">⌕</span>
          <input
            v-model="query"
            class="admin-input"
            type="search"
            placeholder="搜索标题、替代文本、标签或文件名"
            @keyup.enter="runSearch"
          />
        </label>
        <div class="media-seg" role="group" aria-label="素材类型">
          <button type="button" :class="{ active: kind === '' }" @click="setKind('')">全部</button>
          <button type="button" :class="{ active: kind === 'image' }" @click="setKind('image')">图片</button>
          <button type="button" :class="{ active: kind === 'video' }" @click="setKind('video')">视频</button>
        </div>
        <div class="media-toolbar-actions">
          <button
            v-if="status === 'trashed'"
            type="button"
            class="admin-btn admin-btn-danger admin-btn-sm"
            :disabled="loading || !items.length"
            @click="emptyTrash"
          >
            清空回收站
          </button>
          <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" :disabled="loading" @click="load(true)">
            刷新
          </button>
          <button type="button" class="admin-btn admin-btn-sm" @click="uploadInput?.click()">
            {{ activeUploadCount ? `上传中 ${queuePercent}%` : '上传素材' }}
          </button>
        </div>
        <input
          ref="uploadInput"
          class="media-file"
          type="file"
          accept="image/*,video/*"
          multiple
          @change="uploadFiles"
        />
      </div>

      <div class="media-summary">
        <div>
          <strong>{{ viewTitle }}</strong>
          <span class="mono">{{ items.length }} / {{ total }}</span>
        </div>
        <span class="admin-hint">
          {{ status === 'trashed' ? '回收站素材保留 1 天，超时自动彻底删除' : '支持拖拽上传，超过 8MB 自动分片' }}
        </span>
      </div>

      <p v-if="error" class="admin-feedback err">{{ error }}</p>
      <p v-else-if="notice" class="admin-feedback ok">{{ notice }}</p>

      <div v-if="loading && !items.length" class="media-grid">
        <div v-for="index in 8" :key="index" class="media-card media-skeleton">
          <span class="media-card-thumb"></span>
          <span class="media-skeleton-line"></span>
          <span class="media-skeleton-line short"></span>
        </div>
      </div>

      <div v-else class="media-grid">
        <article
          v-for="asset in items"
          :key="asset.id"
          class="media-card"
          :class="{ selected: selected?.id === asset.id, trashed: asset.status === 'trashed', dragging: draggingId === asset.id }"
          role="button"
          tabindex="0"
          draggable="true"
          title="拖动到左侧集合可归档"
          @click="select(asset)"
          @keydown.enter.prevent="select(asset)"
          @keydown.space.prevent="select(asset)"
          @dragstart="onCardDragStart($event, asset)"
          @dragend="onCardDragEnd"
        >
          <span class="media-card-thumb" :style="{ background: asset.meta.dominant || undefined }">
            <video
              v-if="asset.kind === 'video'"
              :src="thumbOf(asset)"
              muted
              playsinline
              preload="metadata"
              draggable="false"
            ></video>
            <img v-else :src="thumbOf(asset)" alt="" loading="lazy" draggable="false" />
            <span class="media-card-kind">{{ asset.kind === 'video' ? '视频' : '图片' }}</span>
            <span v-if="asset.status === 'trashed'" class="media-card-badge">回收站</span>
            <span class="media-card-hover">查看详情</span>
            <span class="media-card-actions">
              <button
                v-if="asset.status !== 'trashed'"
                type="button"
                title="移入回收站"
                @click.stop="quickTrash(asset)"
                @keydown.stop
              >
                删除
              </button>
              <button
                v-else
                type="button"
                title="恢复素材"
                @click.stop="quickRestore(asset)"
                @keydown.stop
              >
                恢复
              </button>
            </span>
          </span>
          <span class="media-card-title">{{ asset.meta.title || asset.original.filename }}</span>
          <span class="media-card-meta mono">
            {{ asset.original.width && asset.original.height ? `${asset.original.width}×${asset.original.height}` : asset.kind }}
            · {{ formatBytes(asset.original.bytes) }}
          </span>
        </article>
      </div>

      <p v-if="!items.length && !loading" class="media-empty">
        {{ status === 'trashed' ? '回收站是空的。' : '没有匹配的素材，换个筛选或拖入文件上传。' }}
      </p>

      <div v-if="hasMore" class="media-more">
        <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" :disabled="loading" @click="loadMore">
          {{ loading ? '加载中…' : `加载更多（${items.length}/${total}）` }}
        </button>
      </div>

      <div v-if="dragActive" class="media-drop">
        <strong>松开即可上传</strong>
        <span>支持 JPG / PNG / WebP / GIF 与 MP4 / WebM / MOV</span>
      </div>
    </section>

    <aside v-if="selected" class="admin-panel media-detail" data-lenis-prevent>
      <header class="media-detail-head">
        <div>
          <h2>{{ selected.meta.title || selected.original.filename }}</h2>
          <p class="mono">{{ selected.id }}</p>
        </div>
        <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" @click="selected = null">
          收起
        </button>
      </header>

      <div class="media-detail-preview" @click="!selectedIsVideo && setFocal($event)">
        <video
          v-if="selectedIsVideo"
          :src="`/portal/v1/media/${selected.original.key}`"
          controls
          playsinline
          preload="metadata"
        ></video>
        <img
          v-else
          :src="`/portal/v1/media/${selected.original.key}`"
          alt=""
          :style="selectedFocalStyle"
        />
        <span
          v-if="!selectedIsVideo"
          class="media-detail-pin"
          :style="{ left: `${edit.focalX * 100}%`, top: `${edit.focalY * 100}%` }"
        ></span>
      </div>
      <div class="media-focal-row">
        <span class="admin-hint">
          {{ selectedIsVideo
            ? '视频直接播放原文件，不参与焦点裁切。'
            : '点击画面设置焦点，列表缩略图与前台裁切都会使用它。' }}
        </span>
        <button v-if="!selectedIsVideo" type="button" class="media-link" @click="resetFocal">重置</button>
      </div>

      <dl class="media-facts">
        <div>
          <dt>尺寸</dt>
          <dd>{{ selected.original.width && selected.original.height ? `${selected.original.width} × ${selected.original.height}` : '—' }}</dd>
        </div>
        <div>
          <dt>大小</dt>
          <dd>{{ formatBytes(selected.original.bytes) }}</dd>
        </div>
        <div>
          <dt>变体</dt>
          <dd>{{ (selected.variants ?? []).length }} 档</dd>
        </div>
        <div>
          <dt>状态</dt>
          <dd>{{ selected.status === 'trashed' ? '回收站' : '在用' }}</dd>
        </div>
      </dl>

      <section class="media-detail-section">
        <h3>元数据</h3>
        <div class="media-detail-fields">
          <label class="media-control">
            <span>标题</span>
            <input v-model="edit.title" class="admin-input" maxlength="120" />
          </label>
          <label class="media-control">
            <span>替代文本</span>
            <input v-model="edit.alt" class="admin-input" maxlength="300" placeholder="描述画面，供无障碍与分享" />
          </label>
          <label class="media-control">
            <span>图片说明</span>
            <input v-model="edit.caption" class="admin-input" maxlength="300" />
          </label>
          <div class="media-control-row">
            <label class="media-control">
              <span>版权 / 摄影</span>
              <input v-model="edit.credit" class="admin-input" maxlength="120" />
            </label>
            <label class="media-control">
              <span>授权</span>
              <input v-model="edit.license" class="admin-input" maxlength="60" placeholder="own / cc-by" />
            </label>
          </div>
        </div>
      </section>

      <section class="media-detail-section">
        <h3>归档</h3>
        <div class="media-detail-fields">
          <label class="media-control">
            <span>集合</span>
            <select v-model="edit.collectionId" class="admin-select">
              <option :value="null">未归档</option>
              <option v-for="item in collections" :key="item.id" :value="item.id">{{ item.name }}</option>
            </select>
          </label>
          <label class="media-control">
            <span>标签（逗号分隔）</span>
            <input v-model="edit.tags" class="admin-input" placeholder="工作台, 2026" />
          </label>
          <button type="button" class="admin-btn admin-btn-sm media-save" @click="saveMeta">
            保存元数据
          </button>
        </div>
      </section>

      <section class="media-detail-section">
        <div class="media-section-head">
          <h3>使用位置</h3>
          <span v-if="usageLoading" class="admin-hint">查询中…</span>
        </div>
        <ul v-if="usage.length" class="media-usage">
          <li v-for="(entry, index) in usage" :key="index">
            <span class="media-usage-scope">{{ entry.scope === 'site' ? '站点' : '项目' }}</span>
            <span>{{ entry.label }} · {{ entry.path }}</span>
          </li>
        </ul>
        <p v-else-if="!usageLoading" class="admin-hint">尚未被任何内容引用。</p>
      </section>

      <div class="media-detail-actions">
        <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" @click="copyUrl">复制地址</button>
        <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" @click="replaceInput?.click()">
          替换文件
        </button>
        <input ref="replaceInput" class="media-file" type="file" accept="image/*,video/*" @change="replaceFile" />
        <template v-if="selected.status === 'trashed'">
          <button type="button" class="admin-btn admin-btn-sm" @click="restore">恢复</button>
          <button type="button" class="admin-btn admin-btn-danger admin-btn-sm" @click="purge">彻底删除</button>
        </template>
        <button v-else type="button" class="admin-btn admin-btn-danger admin-btn-sm" @click="trash">
          移入回收站
        </button>
      </div>

      <p v-if="selected.warnings?.length" class="media-warnings">
        生成提示：{{ selected.warnings.join('；') }}
      </p>
    </aside>

    <section v-if="uploadTasks.length" class="upload-queue" aria-label="上传队列" data-lenis-prevent>
      <header class="upload-queue-head">
        <div>
          <strong>上传队列</strong>
          <span class="mono">{{ activeUploadCount ? `${activeUploadCount} 个进行中` : '全部完成' }} · {{ queuePercent }}%</span>
        </div>
        <button type="button" class="media-link" @click="clearFinished">清空记录</button>
      </header>
      <div class="upload-queue-bar"><span :style="{ width: `${queuePercent}%` }"></span></div>
      <ul class="upload-tasks">
        <li v-for="task in uploadTasks" :key="task.id" class="upload-task" :class="task.phase">
          <div class="upload-task-head">
            <span class="upload-task-name" :title="task.file.name">{{ task.file.name }}</span>
            <button
              v-if="task.phase === 'queued' || task.phase === 'uploading' || task.phase === 'processing'"
              type="button"
              class="upload-task-action"
              @click="cancelTask(task)"
            >
              取消
            </button>
            <button
              v-else-if="task.phase === 'error'"
              type="button"
              class="upload-task-action"
              @click="retryTask(task)"
            >
              重试
            </button>
          </div>
          <div class="upload-task-bar">
            <span :style="{ width: `${task.percent}%` }"></span>
          </div>
          <div class="upload-task-foot">
            <span>{{ taskStatusText(task) }}</span>
            <span class="mono">{{ formatBytes(task.file.size) }} · {{ task.percent }}%</span>
          </div>
        </li>
      </ul>
    </section>

    <Teleport to="body">
      <div v-if="collectionDialog.open" class="media-modal-mask" @click.self="closeCollectionDialog">
        <form class="media-modal" @submit.prevent="submitCollection">
          <header>
            <h3>{{ collectionDialog.mode === 'create' ? '新建集合' : '重命名集合' }}</h3>
            <button type="button" class="media-modal-close" @click="closeCollectionDialog">×</button>
          </header>
          <p class="admin-hint">用项目或主题命名，方便批量筛选与归档素材。</p>
          <input
            ref="collectionNameInput"
            v-model="collectionDialog.name"
            class="admin-input"
            maxlength="30"
            placeholder="例如：2026 作品集"
          />
          <p v-if="collectionDialog.error" class="media-modal-error">{{ collectionDialog.error }}</p>
          <footer>
            <button type="button" class="admin-btn admin-btn-ghost" @click="closeCollectionDialog">取消</button>
            <button type="submit" class="admin-btn admin-btn-primary" :disabled="collectionDialog.saving">
              {{ collectionDialog.saving ? '保存中…' : '保存' }}
            </button>
          </footer>
        </form>
      </div>

      <div v-if="confirmDialog.open" class="media-modal-mask" @click.self="closeConfirm">
        <div class="media-modal" role="alertdialog" aria-modal="true">
          <header>
            <h3>{{ confirmDialog.title }}</h3>
            <button type="button" class="media-modal-close" @click="closeConfirm">×</button>
          </header>
          <p class="media-confirm-text">{{ confirmDialog.message }}</p>
          <footer>
            <button type="button" class="admin-btn admin-btn-ghost" @click="closeConfirm">取消</button>
            <button
              type="button"
              class="admin-btn"
              :class="confirmDialog.danger ? 'admin-btn-danger' : 'admin-btn-primary'"
              :disabled="confirmDialog.busy"
              @click="runConfirm"
            >
              {{ confirmDialog.busy ? '处理中…' : confirmDialog.confirmText }}
            </button>
          </footer>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.media-admin {
  display: grid;
  grid-template-columns: 224px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.media-admin.has-detail {
  grid-template-columns: 224px minmax(0, 1fr) 356px;
}

.media-side {
  position: sticky;
  top: 84px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 18px;
}

.media-side-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.media-side-top h2 {
  font-size: 15px;
}

.media-side-top .admin-hint {
  margin-top: 3px;
  font-size: 10px;
}

.media-nav {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.media-nav button {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  color: var(--ink-2);
  font-size: 12px;
  text-align: left;
  transition: background 160ms ease, color 160ms ease;
}

.media-nav button:hover {
  background: var(--hover);
}

.media-nav button.active {
  background: color-mix(in srgb, var(--accent) 14%, transparent);
  color: var(--ink);
  font-weight: 600;
}

.media-nav em {
  color: var(--ink-3);
  font-size: 10px;
  font-style: normal;
}

.media-side-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 2px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
  color: var(--ink-3);
  font-size: 10px;
  letter-spacing: 0.06em;
  text-transform: uppercase;
}

.media-link {
  color: var(--accent);
  font-size: 11px;
  white-space: nowrap;
}

.media-link:hover {
  text-decoration: underline;
}

.media-collections {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: 320px;
  overflow-y: auto;
}

.media-collection {
  display: flex;
  align-items: center;
  border-radius: 8px;
}

.media-collection:hover,
.media-collection.active {
  background: var(--hover);
}

.media-collection.active .media-collection-main {
  color: var(--ink);
  font-weight: 600;
}

.media-collection-main {
  flex: 1;
  padding: 7px 10px;
  overflow: hidden;
  color: var(--ink-2);
  font-size: 12px;
  text-align: left;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.media-collection-tools {
  display: none;
  gap: 2px;
  padding-right: 4px;
}

.media-collection:hover .media-collection-tools,
.media-collection.active .media-collection-tools {
  display: flex;
}

.media-collection-tools button {
  width: 20px;
  height: 20px;
  border-radius: 5px;
  color: var(--ink-3);
  font-size: 11px;
}

.media-collection-tools button:hover {
  background: var(--surface-2);
  color: var(--ink);
}

.media-collection-empty {
  padding: 4px 2px;
  font-size: 11px;
}

.media-side-tip {
  display: flex;
  gap: 8px;
  margin-top: auto;
  padding: 10px;
  border: 1px dashed var(--line-strong);
  border-radius: 10px;
  background: var(--surface-2);
}

.media-side-tip-icon {
  color: var(--accent);
  font-size: 14px;
  line-height: 1;
}

.media-side-tip p {
  color: var(--ink-3);
  font-size: 10px;
  line-height: 1.6;
}

.media-main {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  min-height: 360px;
}

.media-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--panel);
}

.media-search {
  position: relative;
  flex: 1 1 240px;
  min-width: 180px;
}

.media-search span {
  position: absolute;
  left: 11px;
  top: 50%;
  color: var(--ink-3);
  font-size: 14px;
  transform: translateY(-50%);
  pointer-events: none;
}

.media-search .admin-input {
  padding-left: 30px;
}

.media-seg {
  display: inline-flex;
  gap: 2px;
  padding: 3px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--bg-elevated);
}

.media-seg button {
  padding: 5px 13px;
  border-radius: var(--radius-full);
  color: var(--ink-3);
  font-size: 12px;
  transition: background 160ms ease, color 160ms ease;
}

.media-seg button:hover {
  color: var(--ink);
}

.media-seg button.active {
  background: var(--ink);
  color: var(--bg);
}

.media-toolbar-actions {
  display: flex;
  gap: 6px;
  margin-left: auto;
}

.media-file {
  display: none;
}

.media-summary {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  padding-inline: 2px;
  color: var(--ink-3);
  font-size: 11px;
}

.media-summary strong {
  margin-right: 8px;
  color: var(--ink-2);
  font-size: 13px;
}

.media-summary .mono {
  font-size: 10px;
}

.media-feedback {
  margin: 0;
}

.media-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(158px, 1fr));
  gap: 12px;
}

.media-card {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 6px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--bg-elevated);
  cursor: pointer;
  outline: none;
  transition: border-color 160ms ease, transform 220ms var(--ease-pop), box-shadow 160ms ease;
}

.media-card:hover,
.media-card:focus-visible {
  border-color: color-mix(in srgb, var(--accent) 45%, var(--line));
  transform: translateY(-2px);
}

.media-card.selected {
  border-color: var(--accent);
  box-shadow: 0 0 0 1px var(--accent);
}

.media-card.trashed {
  opacity: 0.62;
}

.media-card-thumb {
  position: relative;
  display: block;
  overflow: hidden;
  aspect-ratio: 4 / 3;
  border-radius: 6px;
  background: var(--surface-2);
}

.media-card-thumb img,
.media-card-thumb video {
  width: 100%;
  height: 100%;
  object-fit: cover;
  transition: transform 320ms var(--ease-pop);
}

.media-card:hover .media-card-thumb img,
.media-card:hover .media-card-thumb video {
  transform: scale(1.04);
}

.media-card-kind {
  position: absolute;
  right: 6px;
  top: 6px;
  padding: 1px 6px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  font-size: 9px;
  letter-spacing: 0.04em;
}

.media-card-badge {
  position: absolute;
  left: 6px;
  top: 6px;
  padding: 1px 6px;
  border-radius: var(--radius-full);
  background: rgba(0, 0, 0, 0.62);
  color: #fff;
  font-size: 9px;
}

.media-card-hover {
  position: absolute;
  inset: auto 0 0 0;
  padding: 6px 8px;
  background: linear-gradient(transparent, rgba(0, 0, 0, 0.6));
  color: #fff;
  font-size: 10px;
  opacity: 0;
  transform: translateY(4px);
  transition: opacity 160ms ease, transform 160ms ease;
}

.media-card:hover .media-card-hover {
  opacity: 1;
  transform: translateY(0);
}

.media-card-actions {
  position: absolute;
  right: 6px;
  bottom: 6px;
  z-index: 2;
  display: flex;
  gap: 4px;
  opacity: 0;
  transition: opacity 160ms ease;
}

.media-card:hover .media-card-actions,
.media-card:focus-within .media-card-actions {
  opacity: 1;
}

.media-card-actions button {
  padding: 3px 9px;
  border-radius: 999px;
  background: rgba(0, 0, 0, 0.66);
  color: #fff;
  font-size: 10px;
  backdrop-filter: blur(4px);
}

.media-card-actions button:hover {
  background: var(--danger);
}

.media-card.dragging {
  opacity: 0.42;
  transform: scale(0.98);
}

.media-nav button.drop-target,
.media-collection.drop-target {
  background: color-mix(in srgb, var(--accent) 22%, transparent);
  box-shadow: inset 0 0 0 1px var(--accent);
  color: var(--ink);
}

.media-card-title {
  overflow: hidden;
  color: var(--ink-2);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.media-card-meta {
  color: var(--ink-3);
  font-size: 9px;
}

.media-skeleton {
  pointer-events: none;
}

.media-skeleton .media-card-thumb,
.media-skeleton-line {
  position: relative;
  overflow: hidden;
  border-radius: 6px;
  background: var(--surface-2);
}

.media-skeleton .media-card-thumb::after,
.media-skeleton-line::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(90deg, transparent, color-mix(in srgb, var(--ink) 6%, transparent), transparent);
  animation: media-shimmer 1.3s infinite;
}

.media-skeleton-line {
  height: 10px;
  margin-top: 3px;
}

.media-skeleton-line.short {
  width: 55%;
}

@keyframes media-shimmer {
  from {
    transform: translateX(-100%);
  }
  to {
    transform: translateX(100%);
  }
}

.media-empty {
  padding: 56px 20px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--radius-md);
  color: var(--ink-3);
  font-size: 12px;
  text-align: center;
}

.media-more {
  text-align: center;
}

.media-drop {
  position: absolute;
  inset: 0;
  z-index: 4;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 2px dashed var(--accent);
  border-radius: var(--radius-md);
  background: color-mix(in srgb, var(--accent) 10%, var(--bg) 86%);
  color: var(--ink);
  font-size: 12px;
  pointer-events: none;
}

.media-drop strong {
  font-size: 15px;
}

.media-drop span {
  color: var(--ink-3);
  font-size: 11px;
}

.media-detail {
  position: sticky;
  top: 84px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  max-height: calc(100vh - 120px);
  /* 独立滚动：阻止滚轮链到整页，滚动到底不会带着页面一起跑 */
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
  scrollbar-color: var(--line-strong) transparent;
  padding: 18px;
}

.media-detail::-webkit-scrollbar {
  width: 8px;
}

.media-detail::-webkit-scrollbar-thumb {
  border: 2px solid transparent;
  border-radius: 999px;
  background: var(--line-strong);
  background-clip: content-box;
}

/* 面板滚动时禁止子项被 flex 压缩，否则预览图会塌成 0 高度 */
.media-detail > * {
  flex: 0 0 auto;
}

.media-detail-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.media-detail-head h2 {
  overflow: hidden;
  font-size: 14px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.media-detail-head .mono {
  color: var(--ink-3);
  font-size: 9px;
}

.media-detail-preview {
  position: relative;
  overflow: hidden;
  min-height: 160px;
  aspect-ratio: 4 / 3;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
  cursor: crosshair;
}

.media-detail-preview img,
.media-detail-preview video {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.media-detail-pin {
  position: absolute;
  width: 12px;
  height: 12px;
  margin: -6px 0 0 -6px;
  border: 2px solid #fff;
  border-radius: 50%;
  background: var(--accent);
  box-shadow: 0 0 0 2px rgba(0, 0, 0, 0.35);
  pointer-events: none;
}

.media-focal-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.media-focal-row .admin-hint {
  font-size: 10px;
}

.media-facts {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin: 0;
  padding: 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
}

.media-facts dt {
  color: var(--ink-3);
  font-size: 9px;
  letter-spacing: 0.06em;
  text-transform: uppercase;
}

.media-facts dd {
  margin: 2px 0 0;
  color: var(--ink-2);
  font-family: var(--font-mono);
  font-size: 11px;
}

.media-detail-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}

.media-detail-section h3 {
  color: var(--ink-3);
  font-size: 9px;
  font-weight: 600;
  letter-spacing: 0.08em;
  text-transform: uppercase;
}

.media-detail-fields {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.media-control {
  display: flex;
  flex-direction: column;
  gap: 4px;
  color: var(--ink-3);
  font-size: 10px;
}

.media-control-row {
  display: flex;
  gap: 8px;
}

.media-control-row > .media-control {
  flex: 1;
}

.media-save {
  align-self: flex-start;
}

.media-section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.media-usage {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
  list-style: none;
  color: var(--ink-2);
  font-size: 11px;
}

.media-usage li {
  display: flex;
  gap: 6px;
  align-items: baseline;
}

.media-usage-scope {
  flex: 0 0 auto;
  padding: 0 5px;
  border-radius: 4px;
  background: var(--bg-elevated);
  color: var(--ink-3);
  font-size: 9px;
}

.media-detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  padding-top: 10px;
  border-top: 1px solid var(--line);
}

.media-warnings {
  margin: 0;
  color: var(--ink-3);
  font-size: 10px;
  line-height: 1.6;
}

.upload-queue {
  position: fixed;
  right: 22px;
  bottom: 22px;
  z-index: 60;
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: min(340px, calc(100vw - 32px));
  max-height: min(420px, 60vh);
  padding: 14px;
  overflow: hidden;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-md);
  background: var(--panel);
  box-shadow: var(--shadow-md);
  backdrop-filter: blur(12px);
}

.upload-queue-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}

.upload-queue-head strong {
  display: block;
  font-size: 12px;
}

.upload-queue-head .mono {
  color: var(--ink-3);
  font-size: 9px;
}

.upload-queue-bar {
  overflow: hidden;
  height: 3px;
  border-radius: 999px;
  background: var(--surface-2);
}

.upload-queue-bar span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transition: width 200ms ease;
}

.upload-tasks {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: 0;
  padding: 0 2px 0 0;
  overflow-y: auto;
  list-style: none;
}

.upload-task {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.upload-task-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.upload-task-name {
  overflow: hidden;
  color: var(--ink-2);
  font-size: 11px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.upload-task-action {
  flex: 0 0 auto;
  color: var(--accent);
  font-size: 10px;
}

.upload-task-bar {
  overflow: hidden;
  height: 4px;
  border-radius: 999px;
  background: var(--surface-2);
}

.upload-task-bar span {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--accent);
  transition: width 180ms ease;
}

.upload-task.processing .upload-task-bar span {
  background: color-mix(in srgb, var(--accent) 60%, var(--ink));
}

.upload-task.done .upload-task-bar span {
  background: var(--ok);
}

.upload-task.error .upload-task-bar span {
  background: var(--danger);
}

.upload-task-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  color: var(--ink-3);
  font-size: 9px;
}

.upload-task.error .upload-task-foot span:first-child {
  color: var(--danger);
}

.media-modal-mask {
  position: fixed;
  inset: 0;
  z-index: 120;
  display: grid;
  place-items: center;
  padding: 20px;
  background: rgba(12, 14, 18, 0.52);
  backdrop-filter: blur(4px);
  animation: media-mask-in 140ms ease;
}

.media-modal {
  display: flex;
  flex-direction: column;
  gap: 12px;
  width: min(420px, calc(100vw - 32px));
  padding: 20px;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-md);
  background: var(--panel);
  box-shadow: var(--shadow-md);
  animation: media-modal-in 180ms var(--ease-pop);
}

.media-modal header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.media-modal h3 {
  font-size: 14px;
}

.media-modal-close {
  width: 24px;
  height: 24px;
  border-radius: 6px;
  color: var(--ink-3);
  font-size: 15px;
}

.media-modal-close:hover {
  background: var(--hover);
  color: var(--ink);
}

.media-modal footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  padding-top: 4px;
}

.media-modal-error {
  color: var(--danger);
  font-size: 11px;
}

.media-confirm-text {
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.7;
}

@keyframes media-mask-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes media-modal-in {
  from {
    opacity: 0;
    transform: translateY(8px) scale(0.98);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@media (max-width: 1280px) {
  .media-admin,
  .media-admin.has-detail {
    grid-template-columns: 200px minmax(0, 1fr);
  }

  .media-detail {
    position: static;
    grid-column: 1 / -1;
    max-height: none;
  }
}

@media (max-width: 820px) {
  .media-admin,
  .media-admin.has-detail {
    grid-template-columns: 1fr;
  }

  .media-side {
    position: static;
  }

  .media-toolbar-actions {
    margin-left: 0;
  }

  .upload-queue {
    right: 12px;
    bottom: 12px;
  }
}
</style>
