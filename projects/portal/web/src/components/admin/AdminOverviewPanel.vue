<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { adminApi } from '@/api/admin';
import { ApiError } from '@/api/client';
import type { AdminOverview, ProjectManifest } from '@/api/types';
import { statusLabel } from '@/utils/format';

type TabKey = 'overview' | 'site' | 'story' | 'projects' | 'media';

const emit = defineEmits<{
  (e: 'navigate', tab: TabKey): void;
}>();

const overview = ref<AdminOverview | null>(null);
const projects = ref<ProjectManifest[]>([]);
const mediaTotal = ref(0);
const imageTotal = ref(0);
const videoTotal = ref(0);
const loading = ref(true);
const error = ref('');
const copied = ref('');

const recentProjects = computed(() => projects.value.slice(0, 5));

const stats = computed(() => [
  {
    label: '项目',
    value: overview.value?.projectCount ?? projects.value.length,
    sub: (overview.value?.hiddenCount ?? 0) > 0 ? `${overview.value?.hiddenCount} 个前台隐藏` : '全部对外展示',
    tab: 'projects' as TabKey
  },
  {
    label: '图库媒体',
    value: overview.value?.galleryCount ?? 0,
    sub: '项目详情页的图片与视频',
    tab: 'projects' as TabKey
  },
  {
    label: '素材',
    value: mediaTotal.value,
    sub: `${imageTotal.value} 图片 · ${videoTotal.value} 视频`,
    tab: 'media' as TabKey
  },
  {
    label: '叙事编排',
    value: '→',
    sub: '首页、关于页与项目案例的长篇叙述',
    tab: 'story' as TabKey
  }
]);

onMounted(load);

async function load(): Promise<void> {
  loading.value = true;
  error.value = '';
  try {
    const [overviewData, projectList, allMedia, imageMedia, videoMedia] = await Promise.all([
      adminApi.overview(),
      adminApi.projects(),
      adminApi.media({ status: 'active', size: 1 }),
      adminApi.media({ status: 'active', kind: 'image', size: 1 }),
      adminApi.media({ status: 'active', kind: 'video', size: 1 })
    ]);
    overview.value = overviewData;
    projects.value = projectList;
    mediaTotal.value = allMedia.total;
    imageTotal.value = imageMedia.total;
    videoTotal.value = videoMedia.total;
  } catch (err) {
    error.value = err instanceof ApiError ? err.message : '概览加载失败';
  } finally {
    loading.value = false;
  }
}

async function copy(text: string, key: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text);
    copied.value = key;
    window.setTimeout(() => {
      if (copied.value === key) {
        copied.value = '';
      }
    }, 1500);
  } catch {
    copied.value = '';
  }
}
</script>

<template>
  <div class="overview">
    <header class="panel-head">
      <div>
        <p class="mono panel-eyebrow">DASHBOARD</p>
        <h1>后台概览</h1>
        <p class="admin-hint">主存储是 MinIO，本地目录只保留灾备镜像；保存后前台立即生效。</p>
      </div>
      <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" :disabled="loading" @click="load">
        {{ loading ? '刷新中…' : '刷新数据' }}
      </button>
    </header>

    <p v-if="error" class="admin-feedback err">{{ error }}</p>

    <div class="stat-grid">
      <button
        v-for="stat in stats"
        :key="stat.label"
        type="button"
        class="stat-card"
        @click="emit('navigate', stat.tab)"
      >
        <span class="mono stat-label">{{ stat.label }}</span>
        <strong class="stat-value">{{ loading && !overview ? '—' : stat.value }}</strong>
        <span class="stat-sub">{{ stat.sub }}</span>
      </button>
    </div>

    <div class="overview-columns">
      <section class="admin-panel">
        <div class="admin-panel-head">
          <div>
            <h2>数据落点</h2>
            <p>官网内容存 MinIO 对象存储，本地目录仅作灾备镜像。</p>
          </div>
        </div>
        <div class="path-list">
          <div v-for="path in [
            { key: 'storage', label: '主存储', value: overview?.storage },
            { key: 'site', label: '站点内容', value: overview?.siteFile },
            { key: 'projects', label: '项目清单', value: overview?.projectsDir },
            { key: 'data', label: '本地镜像', value: overview?.dataDir }
          ]" :key="path.key" class="path-row">
            <span class="path-label mono">{{ path.label }}</span>
            <code class="path-value">{{ path.value ?? '加载中…' }}</code>
            <button
              type="button"
              class="admin-btn admin-btn-ghost admin-btn-sm"
              :disabled="!path.value"
              @click="copy(path.value ?? '', path.key)"
            >
              {{ copied === path.key ? '已复制' : '复制' }}
            </button>
          </div>
        </div>

        <div v-if="overview?.warnings.length" class="warning-list">
          <p class="mono warning-title">加载告警</p>
          <p v-for="warning in overview.warnings" :key="warning" class="warning-item">{{ warning }}</p>
        </div>
      </section>

      <section class="admin-panel">
        <div class="admin-panel-head">
          <div>
            <h2>快捷入口</h2>
            <p>常用动作放在第一屏。</p>
          </div>
        </div>
        <div class="quick-list">
          <button type="button" class="quick-item" @click="emit('navigate', 'site')">
            <span>
              <strong>编辑站点内容</strong>
              <small>Hero、近况、技术栈、关于正文</small>
            </span>
            <span class="quick-arrow">→</span>
          </button>
          <button type="button" class="quick-item" @click="emit('navigate', 'projects')">
            <span>
              <strong>维护项目清单</strong>
              <small>新增、排序、封面与图库</small>
            </span>
            <span class="quick-arrow">→</span>
          </button>
          <button type="button" class="quick-item" @click="emit('navigate', 'media')">
            <span>
              <strong>上传图片 / 视频</strong>
              <small>存入 MinIO，站内代理播放</small>
            </span>
            <span class="quick-arrow">→</span>
          </button>
        </div>
      </section>
    </div>

    <section class="admin-panel">
      <div class="admin-panel-head">
        <div>
          <h2>项目速览</h2>
          <p>按精选与排序展示前 5 个。</p>
        </div>
        <button type="button" class="admin-btn admin-btn-ghost admin-btn-sm" @click="emit('navigate', 'projects')">
          全部项目
        </button>
      </div>
      <div v-if="loading" class="admin-hint">正在加载…</div>
      <div v-else-if="!recentProjects.length" class="admin-empty">还没有项目。</div>
      <div v-else class="recent-list">
        <div v-for="project in recentProjects" :key="project.id" class="recent-row">
          <span class="recent-accent" :style="{ background: project.accent }" aria-hidden="true"></span>
          <span class="recent-main">
            <strong>{{ project.name }}</strong>
            <small class="mono">{{ project.id }} · {{ project.year }}</small>
          </span>
          <span class="recent-tags">
            <span v-if="project.featured" class="recent-tag">精选</span>
            <span v-if="project.hidden" class="recent-tag">隐藏</span>
            <span class="recent-tag tone">{{ statusLabel(project.status ?? 'active') }}</span>
          </span>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.overview {
  display: flex;
  flex-direction: column;
  gap: 16px;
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
  font-size: clamp(24px, 3vw, 32px);
  letter-spacing: -0.02em;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.stat-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 18px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  text-align: left;
  transition: transform 320ms var(--ease-pop), border-color 180ms ease, background 180ms ease;
}

.stat-card:hover {
  transform: translateY(-3px);
  border-color: color-mix(in srgb, var(--accent) 40%, var(--line));
  background: var(--bg-elevated);
}

.stat-label {
  color: var(--ink-3);
  font-size: 10px;
  letter-spacing: 0.1em;
}

.stat-value {
  font-family: var(--font-display);
  font-size: 32px;
  font-weight: 700;
  letter-spacing: -0.03em;
  line-height: 1.1;
}

.stat-sub {
  color: var(--ink-3);
  font-size: 11px;
  line-height: 1.5;
}

.overview-columns {
  display: grid;
  grid-template-columns: minmax(0, 1.15fr) minmax(0, 1fr);
  gap: 16px;
}

.path-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.path-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--bg-elevated);
}

.path-label {
  flex: 0 0 68px;
  color: var(--ink-3);
  font-size: 10px;
  letter-spacing: 0.08em;
}

.path-value {
  flex: 1 1 200px;
  overflow-wrap: anywhere;
  color: var(--ink-2);
  font-family: var(--font-mono);
  font-size: 11px;
}

.warning-list {
  margin-top: 16px;
  padding: 12px;
  border: 1px dashed color-mix(in srgb, var(--danger) 35%, transparent);
  border-radius: var(--radius-sm);
  background: color-mix(in srgb, var(--danger) 6%, transparent);
}

.warning-title {
  margin-bottom: 6px;
  color: var(--danger);
  font-size: 10px;
  letter-spacing: 0.08em;
}

.warning-item {
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.6;
}

.quick-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.quick-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--bg-elevated);
  text-align: left;
  transition: transform 300ms var(--ease-pop), border-color 180ms ease, background 180ms ease;
}

.quick-item:hover {
  transform: translateX(3px);
  border-color: color-mix(in srgb, var(--accent) 40%, var(--line));
}

.quick-item strong {
  display: block;
  font-size: 13px;
}

.quick-item small {
  display: block;
  margin-top: 3px;
  color: var(--ink-3);
  font-size: 11px;
}

.quick-arrow {
  color: var(--ink-3);
  transition: translate 200ms var(--ease-out), color 160ms ease;
}

.quick-item:hover .quick-arrow {
  translate: 3px 0;
  color: var(--ink);
}

.recent-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.recent-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--bg-elevated);
}

.recent-accent {
  width: 4px;
  height: 28px;
  border-radius: 2px;
}

.recent-main {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.recent-main strong {
  font-size: 13px;
}

.recent-main small {
  color: var(--ink-3);
  font-size: 10px;
}

.recent-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.recent-tag {
  padding: 2px 8px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-size: 10px;
}

.recent-tag.tone {
  color: var(--ink-3);
}

@media (max-width: 1000px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .overview-columns {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 560px) {
  .stat-grid {
    grid-template-columns: 1fr;
  }
}
</style>
