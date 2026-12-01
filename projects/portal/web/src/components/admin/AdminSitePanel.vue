<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue';
import { adminApi } from '@/api/admin';
import { ApiError } from '@/api/client';
import type { SiteData } from '@/api/types';
import { loadSite } from '@/stores/site';
import SchemaForm from './SchemaForm.vue';
import { siteSections } from './siteSchema';
import type { Dict } from './schema';

/** 本地编辑态：now 必填，避免模板里到处判空 */
type SiteDraft = Omit<SiteData, 'now'> & {
  now: NonNullable<SiteData['now']>;
} & Dict;

const draft = ref<SiteDraft>(emptySite());
const baseline = ref('');
const ready = ref(false);
const saving = ref(false);
const savedAt = ref('');
const feedback = ref<{ kind: 'ok' | 'err'; text: string } | null>(null);

const dirty = computed(
  () => ready.value && JSON.stringify(draft.value) !== baseline.value
);

onMounted(() => {
  void load();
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

function emptySite(): SiteDraft {
  return {
    site: {
      name: '',
      owner: '',
      title: '',
      description: '',
      logo: null,
      ogImage: null,
      favicon: null
    },
    hero: {
      eyebrow: '',
      title: '',
      subtitle: '',
      primaryCta: null,
      secondaryCta: null,
      image: null,
      portrait: null,
      imageLayout: 'split'
    },
    now: { status: '', main: '', recent: '', next: '', updatedAt: '', image: null },
    stack: [],
    timeline: [],
    contact: [],
    aboutMarkdown: '',
    story: []
  };
}

function apply(data: SiteData): void {
  draft.value = {
    ...data,
    now: data.now ?? { status: '', main: '', recent: '', next: '', updatedAt: '', image: null },
    story: data.story ?? []
  };
  baseline.value = JSON.stringify(draft.value);
  ready.value = true;
}

async function load(): Promise<void> {
  feedback.value = null;
  try {
    apply(structuredClone(await adminApi.site()));
  } catch (error) {
    feedback.value = { kind: 'err', text: messageOf(error) };
  }
}

async function save(): Promise<void> {
  if (saving.value || !ready.value) {
    return;
  }
  saving.value = true;
  feedback.value = null;
  try {
    const saved = await adminApi.saveSite(draft.value);
    apply(saved);
    await loadSite(true);
    savedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false });
    feedback.value = { kind: 'ok', text: '已保存并热加载，前台立即生效。' };
  } catch (error) {
    feedback.value = { kind: 'err', text: messageOf(error) };
  } finally {
    saving.value = false;
  }
}

function messageOf(error: unknown): string {
  return error instanceof ApiError ? error.message : '操作失败，请稍后重试';
}
</script>

<template>
  <div v-if="!ready" class="admin-panel">
    <p v-if="feedback" class="admin-feedback err">{{ feedback.text }}</p>
    <p v-else class="admin-hint">正在加载站点内容…</p>
    <button type="button" class="admin-btn admin-btn-ghost" @click="load">重试</button>
  </div>

  <template v-else>
    <header class="panel-head">
      <div>
        <p class="mono panel-eyebrow">SITE CONTENT</p>
        <h1>站点内容</h1>
        <p class="admin-hint">
          {{ siteSections.length }} 个章节 · 写入 MinIO 的 meta/site.yml · {{ savedAt ? `上次保存 ${savedAt}` : '保存后无需重启' }}
        </p>
      </div>
      <div class="panel-head-side">
        <span class="dirty-pill" :class="{ on: dirty }">
          <span class="dot" aria-hidden="true"></span>
          {{ dirty ? '有未保存修改' : '已同步' }}
        </span>
        <span class="mono shortcut-hint">Ctrl / ⌘ + S 保存</span>
      </div>
    </header>

    <SchemaForm :model="draft" :sections="siteSections" />

    <div class="admin-actions">
      <button
        type="button"
        class="admin-btn admin-btn-primary"
        :disabled="saving || !dirty"
        @click="save"
      >
        {{ saving ? '保存中…' : '保存站点内容' }}
      </button>
      <button type="button" class="admin-btn admin-btn-ghost" :disabled="saving || !dirty" @click="load">
        放弃修改
      </button>
      <span class="spacer"></span>
      <span v-if="feedback" class="admin-feedback" :class="feedback.kind">{{ feedback.text }}</span>
      <span v-else class="admin-hint">主存储为 MinIO，本地自动留一份镜像。</span>
    </div>
  </template>
</template>

<style scoped>
.panel-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
}

.panel-eyebrow {
  color: var(--accent);
  font-size: 10px;
}

.panel-head h1 {
  margin: 4px 0 6px;
  font-size: clamp(24px, 3vw, 32px);
  letter-spacing: -0.02em;
}

.panel-head-side {
  display: flex;
  align-items: center;
  gap: 12px;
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

.shortcut-hint {
  color: var(--ink-3);
  font-size: 10px;
}

@media (max-width: 620px) {
  .shortcut-hint {
    display: none;
  }
}
</style>
