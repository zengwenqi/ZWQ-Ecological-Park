<script setup lang="ts">
/**
 * 叙事编排：独立编辑站点关于页的叙事块，右侧实时预览，保存后立即生效。
 */
import { computed, onMounted, ref } from 'vue';
import { adminApi } from '../../api/admin';
import type { SiteData, StoryBlock } from '../../api/types';
import StoryEditor from './StoryEditor.vue';

const site = ref<SiteData | null>(null);
const story = ref<StoryBlock[]>([]);
const loading = ref(true);
const saving = ref(false);
const dirty = ref(false);
const error = ref('');
const notice = ref('');

const storyCount = computed(() => story.value.length);

async function load(): Promise<void> {
  loading.value = true;
  error.value = '';
  try {
    const data = await adminApi.site();
    site.value = data;
    story.value = structuredClone(data.story ?? []);
    dirty.value = false;
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '站点内容加载失败';
  } finally {
    loading.value = false;
  }
}

function onChange(next: StoryBlock[]): void {
  story.value = next;
  dirty.value = true;
  notice.value = '';
}

async function save(): Promise<void> {
  if (!site.value || saving.value) {
    return;
  }
  saving.value = true;
  error.value = '';
  notice.value = '';
  try {
    const payload: SiteData = { ...site.value, story: story.value };
    const saved = await adminApi.saveSite(payload);
    site.value = saved;
    story.value = structuredClone(saved.story ?? []);
    dirty.value = false;
    notice.value = '叙事已保存，关于页已更新';
  } catch (ex) {
    error.value = ex instanceof Error ? ex.message : '保存失败';
  } finally {
    saving.value = false;
  }
}

onMounted(load);
</script>

<template>
  <section class="admin-panel story-panel">
    <header class="admin-panel-head">
      <div>
        <h2>叙事编排</h2>
        <p>用图文、图库、引言与数据块讲述关于页；叙事非空时优先于下方的 Markdown 正文。</p>
      </div>
      <div class="story-actions">
        <span v-if="dirty" class="story-badge">未保存</span>
        <span v-else-if="notice" class="story-notice">{{ notice }}</span>
        <span class="story-count mono">{{ storyCount }} 块</span>
        <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" :disabled="loading || saving" @click="load">
          重新载入
        </button>
        <button type="button" class="admin-btn admin-btn-sm" :disabled="!dirty || saving || loading" @click="save">
          {{ saving ? '保存中…' : '保存叙事' }}
        </button>
      </div>
    </header>

    <p v-if="error" class="admin-error">{{ error }}</p>
    <p v-if="loading" class="admin-hint">正在载入站点内容…</p>

    <template v-else-if="site">
      <div class="story-hint">
        <span class="mono">提示</span>
        <p>
          首屏主视觉、近况配图等单图字段在「站点内容」里编辑；这里负责长叙事的顺序与组合。
          图片会用资产的多尺寸变体渲染，前台不拉原图。
        </p>
      </div>
      <StoryEditor :model-value="story" preview @update:model-value="onChange" />
    </template>
  </section>
</template>

<style scoped>
.story-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.story-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.story-badge {
  padding: 2px 8px;
  border-radius: var(--radius-full);
  background: color-mix(in srgb, var(--warning, #e0a44a) 20%, transparent);
  color: var(--warning, #e0a44a);
  font-size: 11px;
}

.story-notice {
  color: var(--ok, #5fbf8a);
  font-size: 11px;
}

.story-count {
  color: var(--ink-3);
  font-size: 10px;
}

.story-hint {
  display: flex;
  gap: 12px;
  padding: 10px 14px;
  border: 1px dashed var(--line-strong);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
}

.story-hint .mono {
  color: var(--ink-3);
  font-size: 10px;
}

.story-hint p {
  margin: 0;
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.7;
}
</style>
