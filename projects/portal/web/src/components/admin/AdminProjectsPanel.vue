<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { adminApi } from '@/api/admin';
import { ApiError } from '@/api/client';
import type {
  GalleryItem,
  MediaRef,
  ProjectLink,
  ProjectManifest,
  ProjectStatus,
  StoryBlock
} from '@/api/types';
import SchemaForm from './SchemaForm.vue';
import { projectSections } from './projectSchema';
import type { Dict } from './schema';

type ProjectDraft = Dict & {
  id: string;
  name: string;
  tagline: string;
  description: string;
  kind: 'work' | 'infra';
  status: ProjectStatus;
  url: string;
  repo: string;
  docs: string;
  year: number | null;
  stack: string[];
  accent: string;
  cover: MediaRef | null;
  featured: boolean;
  order: number | null;
  sso: boolean;
  hidden: boolean;
  links: ProjectLink[];
  gallery: { media: MediaRef | null; caption: string; credit: string }[];
  story: StoryBlock[];
};

const STATUS_LABELS: Record<ProjectStatus, string> = {
  active: '进行中',
  wip: '开发中',
  archived: '已归档',
  planned: '筹备中'
};

const list = ref<ProjectManifest[]>([]);
const selected = ref<string | null>(null);
const draft = ref<ProjectDraft | null>(null);
const baseline = ref('');
const isNew = ref(false);
const loading = ref(true);
const saving = ref(false);
const feedback = ref<{ kind: 'ok' | 'err'; text: string } | null>(null);

const sections = computed(() => projectSections(isNew.value));
const dirty = computed(
  () => Boolean(draft.value) && JSON.stringify(draft.value) !== baseline.value
);
const statusLabel = computed(() => {
  const status = draft.value?.status;
  return status ? STATUS_LABELS[status] ?? status : '进行中';
});
const initial = computed(() => (draft.value?.name || draft.value?.id || '?').slice(0, 1).toUpperCase());
const visualStyle = computed(() => ({ '--proj-accent': draft.value?.accent || '#8ea2ff' }));
const coverUrl = computed(() => draft.value?.cover?.url ?? '');

onMounted(() => {
  void refresh();
  window.addEventListener('keydown', onKeydown);
});

onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown);
});

function onKeydown(event: KeyboardEvent): void {
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 's') {
    event.preventDefault();
    void save();
  }
}

async function refresh(selectId?: string): Promise<void> {
  loading.value = true;
  try {
    list.value = await adminApi.projects();
    if (selectId) {
      select(selectId);
    } else if (selected.value && list.value.some((item) => item.id === selected.value)) {
      select(selected.value);
    } else {
      draft.value = null;
      selected.value = null;
      isNew.value = false;
    }
  } catch (error) {
    feedback.value = { kind: 'err', text: messageOf(error) };
  } finally {
    loading.value = false;
  }
}

function select(id: string): void {
  const manifest = list.value.find((item) => item.id === id);
  if (!manifest) {
    return;
  }
  selected.value = id;
  isNew.value = false;
  apply(toDraft(manifest));
  feedback.value = null;
}

function create(): void {
  selected.value = null;
  isNew.value = true;
  apply(blankDraft());
  feedback.value = null;
}

function apply(next: ProjectDraft): void {
  draft.value = next;
  baseline.value = JSON.stringify(next);
}

async function save(): Promise<void> {
  if (!draft.value || saving.value) {
    return;
  }
  saving.value = true;
  feedback.value = null;
  try {
    const payload = toManifest(draft.value);
    const saved = isNew.value
      ? await adminApi.createProject(payload)
      : await adminApi.updateProject(selected.value ?? payload.id, payload);
    await refresh(saved.id);
    feedback.value = { kind: 'ok', text: '项目已保存，前台立即生效。' };
  } catch (error) {
    feedback.value = { kind: 'err', text: messageOf(error) };
  } finally {
    saving.value = false;
  }
}

async function remove(): Promise<void> {
  if (!selected.value) {
    return;
  }
  const id = selected.value;
  if (!window.confirm(`确定删除项目「${id}」？对应的 JSON 文件会被移除。`)) {
    return;
  }
  try {
    await adminApi.deleteProject(id);
    selected.value = null;
    draft.value = null;
    await refresh();
    feedback.value = { kind: 'ok', text: '项目已删除。' };
  } catch (error) {
    feedback.value = { kind: 'err', text: messageOf(error) };
  }
}

function blankDraft(): ProjectDraft {
  return {
    id: '',
    name: '',
    tagline: '',
    description: '',
    kind: 'work',
    status: 'active',
    url: '',
    repo: '',
    docs: '',
    year: new Date().getFullYear(),
    stack: [],
    accent: '#8ea2ff',
    cover: null,
    featured: false,
    order: 100,
    sso: false,
    hidden: false,
    links: [],
    gallery: [],
    story: []
  };
}

function toDraft(manifest: ProjectManifest): ProjectDraft {
  return {
    id: manifest.id,
    name: manifest.name ?? '',
    tagline: manifest.tagline ?? '',
    description: manifest.description ?? '',
    kind: manifest.kind ?? 'work',
    status: manifest.status ?? 'active',
    url: manifest.url ?? '',
    repo: manifest.repo ?? '',
    docs: manifest.docs ?? '',
    year: manifest.year ?? new Date().getFullYear(),
    stack: [...(manifest.stack ?? [])],
    accent: manifest.accent ?? '#8ea2ff',
    cover: manifest.cover ?? null,
    featured: manifest.featured === true,
    order: manifest.order ?? 100,
    sso: manifest.sso === true,
    hidden: manifest.hidden === true,
    links: (manifest.links ?? []).map((link) => ({ label: link.label, url: link.url })),
    gallery: (manifest.gallery ?? []).map((item) => ({
      media: item.media ?? null,
      caption: item.caption ?? '',
      credit: item.credit ?? ''
    })),
    story: structuredClone(manifest.story ?? [])
  };
}

function toManifest(value: ProjectDraft): ProjectManifest {
  const stack = value.stack.map((item) => item.trim()).filter(Boolean);
  const links: ProjectLink[] = value.links
    .filter((link) => link.label.trim() || link.url.trim())
    .map((link) => ({ label: link.label.trim(), url: link.url.trim() }));
  const gallery: GalleryItem[] = value.gallery
    .filter((item) => item.media && (item.media.asset || item.media.url))
    .map((item) => ({
      media: item.media,
      caption: nullIfBlank(item.caption),
      credit: nullIfBlank(item.credit)
    }));
  return {
    id: value.id.trim(),
    name: value.name.trim(),
    tagline: value.tagline.trim(),
    description: nullIfBlank(value.description),
    kind: value.kind,
    status: value.status,
    url: value.url.trim(),
    repo: nullIfBlank(value.repo),
    docs: nullIfBlank(value.docs),
    year: Number(value.year) || null,
    stack,
    accent: value.accent.trim(),
    cover: value.cover,
    featured: value.featured,
    order: Number(value.order) || 100,
    sso: value.sso,
    hidden: value.hidden,
    links,
    gallery,
    story: value.story
  };
}

function nullIfBlank(value: string): string | null {
  const text = value.trim();
  return text === '' ? null : text;
}

function messageOf(error: unknown): string {
  return error instanceof ApiError ? error.message : '操作失败，请稍后重试';
}
</script>

<template>
  <div class="proj-layout">
    <aside class="admin-panel proj-side">
      <div class="admin-panel-head">
        <div>
          <h2>项目清单</h2>
          <p>共 {{ list.length }} 个 · 文件即数据</p>
        </div>
        <button type="button" class="admin-btn admin-btn-primary admin-btn-sm" @click="create">
          新建
        </button>
      </div>

      <p v-if="loading" class="admin-hint">正在加载…</p>
      <div v-else class="proj-list">
        <button
          v-for="item in list"
          :key="item.id"
          type="button"
          class="proj-item"
          :class="{ active: selected === item.id && !isNew }"
          @click="select(item.id)"
        >
          <span class="proj-name">{{ item.name }}</span>
          <span class="proj-meta">
            {{ item.id }} · {{ item.year }}
            <span v-if="item.hidden" class="proj-badge">隐藏</span>
            <span v-else-if="item.featured" class="proj-badge">精选</span>
          </span>
        </button>
        <p v-if="!list.length" class="admin-empty">还没有项目，点“新建”开始。</p>
      </div>
    </aside>

    <section v-if="draft" class="proj-editor">
      <header class="panel-head">
        <div>
          <p class="mono panel-eyebrow">PROJECT MANIFEST</p>
          <h1>{{ isNew ? '新建项目' : draft.name || draft.id }}</h1>
          <p class="admin-hint">
            写入 MinIO · meta/projects/{{ draft.id || 'id' }}.json · {{ statusLabel }}
          </p>
        </div>
        <span class="dirty-pill" :class="{ on: dirty }">
          <span class="dot" aria-hidden="true"></span>
          {{ dirty ? '有未保存修改' : '已同步' }}
        </span>
      </header>

      <div class="proj-preview" :style="visualStyle">
        <div class="proj-preview-cover">
          <img v-if="coverUrl" :src="coverUrl" alt="" />
          <span v-else class="proj-preview-fallback">{{ initial }}</span>
        </div>
        <div class="proj-preview-copy">
          <span class="mono proj-preview-meta">
            {{ draft.id || 'new-project' }} · {{ draft.year || '—' }} · {{ statusLabel }}
          </span>
          <h2>{{ draft.name || '未命名项目' }}</h2>
          <p>{{ draft.tagline || '一句话简介会显示在这里。' }}</p>
          <div v-if="draft.stack.length" class="proj-preview-tags">
            <span v-for="item in draft.stack" :key="item">{{ item }}</span>
          </div>
        </div>
        <span v-if="draft.featured" class="proj-preview-flag">精选</span>
      </div>

      <SchemaForm :model="draft" :sections="sections" />

      <div class="admin-actions">
        <button
          type="button"
          class="admin-btn admin-btn-primary"
          :disabled="saving || (!dirty && !isNew)"
          @click="save"
        >
          {{ saving ? '保存中…' : isNew ? '创建项目' : '保存项目' }}
        </button>
        <button
          v-if="!isNew"
          type="button"
          class="admin-btn admin-btn-danger"
          :disabled="saving"
          @click="remove"
        >
          删除项目
        </button>
        <span class="spacer"></span>
        <span v-if="feedback" class="admin-feedback" :class="feedback.kind">{{ feedback.text }}</span>
        <span v-else class="admin-hint">Ctrl / ⌘ + S 保存 · 主存储 MinIO，本地留镜像。</span>
      </div>
    </section>

    <section v-else class="admin-panel proj-placeholder">
      <p class="admin-hint">
        从左侧选择项目，或点击“新建”。项目数据保存在后端数据目录的 projects/*.json。
      </p>
      <p v-if="feedback" class="admin-feedback" :class="feedback.kind">{{ feedback.text }}</p>
    </section>
  </div>
</template>

<style scoped>
.proj-layout {
  display: grid;
  grid-template-columns: 280px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

.proj-side {
  position: sticky;
  top: 88px;
  max-height: calc(100vh - 110px);
  overflow: auto;
}

.proj-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.proj-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border: 1px solid transparent;
  border-radius: 10px;
  text-align: left;
  transition: background 180ms ease, border-color 180ms ease, transform 260ms var(--ease-pop);
}

.proj-item:hover {
  background: var(--hover);
  transform: translateX(2px);
}

.proj-item.active {
  border-color: color-mix(in srgb, var(--accent) 40%, transparent);
  background: var(--accent-weak);
}

.proj-name {
  font-size: 14px;
  font-weight: 600;
}

.proj-meta {
  font-family: var(--font-mono);
  font-size: 10px;
  color: var(--ink-3);
}

.proj-badge {
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-2);
}

.proj-editor {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.proj-editor .admin-panel + .admin-panel {
  margin-top: 0;
}

.proj-placeholder {
  min-height: 200px;
}

.panel-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
}

.panel-eyebrow {
  color: var(--accent);
  font-size: 10px;
}

.panel-head h1 {
  margin: 4px 0 6px;
  font-size: clamp(22px, 3vw, 30px);
  letter-spacing: -0.02em;
}

.dirty-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 5px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-3);
  font-size: 12px;
}

.dirty-pill .dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--ink-3);
}

.dirty-pill.on {
  border-color: color-mix(in srgb, var(--warn, #e6b566) 40%, transparent);
  color: color-mix(in srgb, var(--warn, #e6b566) 70%, var(--ink));
}

.dirty-pill.on .dot {
  background: var(--warn, #e6b566);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--warn, #e6b566) 18%, transparent);
}

.proj-preview {
  position: relative;
  display: flex;
  flex-wrap: wrap;
  gap: 18px;
  padding: 18px;
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background:
    radial-gradient(70% 120% at 100% 0%, color-mix(in srgb, var(--proj-accent) 16%, transparent), transparent 60%),
    var(--surface);
}

.proj-preview::before {
  content: '';
  position: absolute;
  inset: 0 auto 0 0;
  width: 3px;
  background: var(--proj-accent);
}

.proj-preview-cover {
  display: grid;
  place-items: center;
  flex: 0 0 220px;
  width: 220px;
  aspect-ratio: 16 / 9;
  overflow: hidden;
  border: 1px solid var(--line-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-elevated);
}

.proj-preview-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.proj-preview-fallback {
  color: color-mix(in srgb, var(--proj-accent) 70%, var(--ink));
  font-family: var(--font-display);
  font-size: 42px;
  font-weight: 700;
}

.proj-preview-copy {
  display: flex;
  flex: 1 1 260px;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}

.proj-preview-meta {
  color: var(--ink-3);
  font-size: 10px;
  letter-spacing: 0.08em;
}

.proj-preview-copy h2 {
  font-size: 22px;
  letter-spacing: -0.02em;
}

.proj-preview-copy p {
  color: var(--ink-2);
  font-size: 13px;
  line-height: 1.6;
}

.proj-preview-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 4px;
}

.proj-preview-tags span {
  padding: 2px 8px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-size: 11px;
}

.proj-preview-flag {
  position: absolute;
  top: 14px;
  right: 14px;
  padding: 3px 9px;
  border-radius: var(--radius-full);
  background: color-mix(in srgb, var(--proj-accent) 20%, transparent);
  color: color-mix(in srgb, var(--proj-accent) 65%, var(--ink));
  font-size: 11px;
}

@media (max-width: 1000px) {
  .proj-layout {
    grid-template-columns: 1fr;
  }

  .proj-side {
    position: static;
    max-height: none;
  }
}
</style>
