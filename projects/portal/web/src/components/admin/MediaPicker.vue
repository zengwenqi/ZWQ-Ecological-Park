<script setup lang="ts">
/**
 * 素材选择弹窗：搜索、按集合筛选、直接上传，点选后回传资产。
 * 所有需要放图的入口都复用它，避免各写一套列表。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { adminApi } from '../../api/admin';
import type { MediaAsset, MediaCollection } from '../../api/types';
import { formatBytes, thumbOf } from '../../utils/media';

const props = withDefaults(
  defineProps<{
    kind?: 'image' | 'any';
    collectionId?: string | null;
    title?: string;
  }>(),
  { kind: 'any', collectionId: null, title: '选择素材' }
);

const emit = defineEmits<{
  (event: 'close'): void;
  (event: 'select', asset: MediaAsset): void;
}>();

const items = ref<MediaAsset[]>([]);
const collections = ref<MediaCollection[]>([]);
const query = ref('');
const collection = ref(props.collectionId ?? '');
const page = ref(1);
const total = ref(0);
const loading = ref(false);
const uploading = ref(false);
const error = ref('');
const fileInput = ref<HTMLInputElement | null>(null);

const hasMore = computed(() => items.value.length < total.value);

async function load(reset = false): Promise<void> {
  if (reset) {
    page.value = 1;
    items.value = [];
  }
  loading.value = true;
  error.value = '';
  try {
    const result = await adminApi.media({
      status: 'active',
      kind: props.kind === 'image' ? 'image' : '',
      collection: collection.value,
      q: query.value.trim(),
      page: page.value,
      size: 36
    });
    total.value = result.total;
    items.value = reset ? result.items : [...items.value, ...result.items];
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '素材加载失败';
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

async function pickFile(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  input.value = '';
  if (!file) {
    return;
  }
  uploading.value = true;
  error.value = '';
  try {
    const asset = await adminApi.uploadMedia(file, collection.value || null);
    emit('select', asset);
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '上传失败';
  } finally {
    uploading.value = false;
  }
}

async function search(): Promise<void> {
  await load(true);
}

function pick(asset: MediaAsset): void {
  emit('select', asset);
}

watch(collection, () => {
  void load(true);
});

onMounted(async () => {
  await Promise.all([load(true), loadCollections()]);
});
</script>

<template>
  <div class="picker-mask" @click.self="emit('close')">
    <div class="picker-dialog" role="dialog" aria-modal="true">
      <header class="picker-head">
        <div>
          <h2>{{ title }}</h2>
          <p class="admin-hint">上传后可直接选用；同一素材可被多处引用。</p>
        </div>
        <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" @click="emit('close')">
          关闭
        </button>
      </header>

      <div class="picker-toolbar">
        <input
          v-model="query"
          class="admin-input"
          type="search"
          placeholder="搜索标题、说明、标签或文件名"
          @keyup.enter="search"
        />
        <select v-model="collection" class="admin-select">
          <option value="">全部集合</option>
          <option value="none">未归档</option>
          <option v-for="item in collections" :key="item.id" :value="item.id">{{ item.name }}</option>
        </select>
        <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" :disabled="loading" @click="search">
          搜索
        </button>
        <button
          type="button"
          class="admin-btn admin-btn-sm"
          :disabled="uploading"
          @click="fileInput?.click()"
        >
          {{ uploading ? '上传中…' : '上传新素材' }}
        </button>
        <input ref="fileInput" class="picker-file" type="file" accept="image/*,video/*" @change="pickFile" />
      </div>

      <p v-if="error" class="admin-error">{{ error }}</p>

      <div class="picker-grid">
        <button
          v-for="asset in items"
          :key="asset.id"
          type="button"
          class="picker-card"
          @click="pick(asset)"
        >
          <span class="picker-thumb">
            <video v-if="asset.kind === 'video'" :src="thumbOf(asset)" muted playsinline preload="metadata"></video>
            <img v-else :src="thumbOf(asset)" alt="" loading="lazy" />
          </span>
          <span class="picker-name">{{ asset.meta.title || asset.original.filename }}</span>
          <span class="picker-meta mono">
            {{ asset.original.width && asset.original.height ? `${asset.original.width}×${asset.original.height}` : '' }}
            {{ formatBytes(asset.original.bytes) }}
          </span>
        </button>
      </div>

      <p v-if="!items.length && !loading" class="admin-hint picker-empty">
        还没有素材，点右上角上传第一张。
      </p>
      <div v-if="hasMore" class="picker-more">
        <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" :disabled="loading" @click="page += 1; load()">
          {{ loading ? '加载中…' : '加载更多' }}
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.picker-mask {
  position: fixed;
  inset: 0;
  z-index: 80;
  display: grid;
  place-items: center;
  padding: 24px;
  background: rgba(6, 7, 10, 0.62);
  backdrop-filter: blur(6px);
}

.picker-dialog {
  display: flex;
  flex-direction: column;
  width: min(1080px, 100%);
  max-height: min(84vh, 860px);
  overflow: hidden;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-lg);
  background: var(--panel);
  box-shadow: var(--shadow-lg);
}

.picker-head {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  padding: 18px 20px 12px;
  border-bottom: 1px solid var(--line);
}

.picker-head h2 {
  margin: 0;
  font-size: 16px;
}

.picker-toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 14px 20px;
  border-bottom: 1px solid var(--line);
}

.picker-toolbar .admin-input {
  flex: 1 1 240px;
}

.picker-toolbar .admin-select {
  flex: 0 1 170px;
}

.picker-file {
  display: none;
}

.picker-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(148px, 1fr));
  gap: 12px;
  padding: 16px 20px;
  overflow-y: auto;
}

.picker-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 6px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--bg-elevated);
  text-align: left;
  transition: border-color 160ms ease, transform 220ms var(--ease-pop);
}

.picker-card:hover {
  border-color: color-mix(in srgb, var(--accent) 48%, var(--line));
  transform: translateY(-2px);
}

.picker-thumb {
  display: block;
  overflow: hidden;
  aspect-ratio: 4 / 3;
  border-radius: 6px;
  background: var(--surface-2);
}

.picker-thumb img,
.picker-thumb video {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.picker-name {
  overflow: hidden;
  color: var(--ink-2);
  font-size: 12px;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.picker-meta {
  display: flex;
  justify-content: space-between;
  gap: 6px;
  color: var(--ink-3);
  font-size: 10px;
}

.picker-empty {
  padding: 40px 20px;
  text-align: center;
}

.picker-more {
  padding: 0 20px 16px;
  text-align: center;
}

@media (max-width: 700px) {
  .picker-dialog {
    max-height: 92vh;
  }
}
</style>
