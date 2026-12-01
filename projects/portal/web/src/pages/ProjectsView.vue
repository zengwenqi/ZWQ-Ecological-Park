<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { apiGet } from '@/api/client';
import type { Project, ProjectsPage } from '@/api/types';
import ProjectCard from '@/components/ProjectCard.vue';
import SkeletonBlock from '@/components/SkeletonBlock.vue';

type StatusFilter = 'all' | 'active' | 'archived' | 'planned';

const STATUS_FILTERS: { value: StatusFilter; label: string }[] = [
  { value: 'all', label: '全部' },
  { value: 'active', label: '进行中' },
  { value: 'archived', label: '归档' },
  { value: 'planned', label: '筹备中' }
];

const route = useRoute();
const router = useRouter();

const projects = ref<Project[]>([]);
const loading = ref(true);
const error = ref<string | null>(null);

function firstQuery(value: unknown): string {
  if (Array.isArray(value)) {
    return typeof value[0] === 'string' ? value[0] : '';
  }
  return typeof value === 'string' ? value : '';
}

function readStatus(value: unknown): StatusFilter {
  const raw = firstQuery(value);
  return raw === 'active' || raw === 'archived' || raw === 'planned' ? raw : 'all';
}

function readYear(value: unknown): number | 'all' {
  const raw = Number(firstQuery(value));
  return Number.isInteger(raw) && raw > 0 ? raw : 'all';
}

const statusFilter = ref<StatusFilter>(readStatus(route.query.status));
const yearFilter = ref<number | 'all'>(readYear(route.query.year));

const years = computed(() => {
  return [...new Set(projects.value.map((project) => project.year))].sort((a, b) => b - a);
});

const filtered = computed(() => {
  return projects.value.filter((project) => {
    const statusOk =
      statusFilter.value === 'all' ||
      (statusFilter.value === 'active'
        ? project.status === 'active' || project.status === 'wip'
        : project.status === statusFilter.value);
    const yearOk = yearFilter.value === 'all' || project.year === yearFilter.value;
    return statusOk && yearOk;
  });
});

const hasFilter = computed(() => statusFilter.value !== 'all' || yearFilter.value !== 'all');

function syncQuery(): void {
  const query: Record<string, string> = {};
  if (statusFilter.value !== 'all') {
    query.status = statusFilter.value;
  }
  if (yearFilter.value !== 'all') {
    query.year = String(yearFilter.value);
  }
  void router.replace({ query });
}

function pickStatus(value: StatusFilter): void {
  statusFilter.value = value;
  syncQuery();
}

function pickYear(value: number | 'all'): void {
  yearFilter.value = value;
  syncQuery();
}

function resetFilters(): void {
  statusFilter.value = 'all';
  yearFilter.value = 'all';
  syncQuery();
}

async function loadProjects(): Promise<void> {
  loading.value = true;
  error.value = null;
  try {
    const page = await apiGet<ProjectsPage>('/projects');
    projects.value = page.items;
    if (yearFilter.value !== 'all' && !years.value.includes(yearFilter.value)) {
      yearFilter.value = 'all';
      syncQuery();
    }
  } catch (err) {
    error.value = err instanceof Error ? err.message : '项目列表加载失败';
  } finally {
    loading.value = false;
  }
}

watch(
  () => `${firstQuery(route.query.status)}|${firstQuery(route.query.year)}`,
  () => {
    statusFilter.value = readStatus(route.query.status);
    yearFilter.value = readYear(route.query.year);
  }
);

onMounted(() => {
  void loadProjects();
});
</script>

<template>
  <div class="projects-page">
    <header class="container page-head">
      <p class="mono eyebrow">PROJECTS</p>
      <h1 class="heading">项目</h1>
      <p class="lead">
        生态里长期维护的作品与基础设施。按状态或年份筛选，每个项目都指向它自己的站点。
      </p>
    </header>

    <section class="container">
      <div class="filters">
        <div class="filter-row">
          <span class="mono filter-label">状态</span>
          <div class="chips" role="group" aria-label="按状态筛选">
            <button
              v-for="item in STATUS_FILTERS"
              :key="item.value"
              type="button"
              class="chip"
              :class="{ active: statusFilter === item.value }"
              :aria-pressed="statusFilter === item.value"
              @click="pickStatus(item.value)"
            >
              {{ item.label }}
            </button>
          </div>
        </div>

        <div v-if="years.length" class="filter-row">
          <span class="mono filter-label">年份</span>
          <div class="chips" role="group" aria-label="按年份筛选">
            <button
              type="button"
              class="chip"
              :class="{ active: yearFilter === 'all' }"
              :aria-pressed="yearFilter === 'all'"
              @click="pickYear('all')"
            >
              全部
            </button>
            <button
              v-for="year in years"
              :key="year"
              type="button"
              class="chip"
              :class="{ active: yearFilter === year }"
              :aria-pressed="yearFilter === year"
              @click="pickYear(year)"
            >
              {{ year }}
            </button>
          </div>
        </div>

        <p v-if="!loading && !error" class="mono count">
          {{ filtered.length }} / {{ projects.length }} 个项目
        </p>
      </div>

      <div v-if="loading" class="project-grid">
        <div v-for="n in 6" :key="n" class="project-skeleton">
          <SkeletonBlock width="45%" height="18px" />
          <div class="skeleton-gap">
            <SkeletonBlock width="90%" height="13px" />
            <SkeletonBlock width="70%" height="13px" />
          </div>
          <div class="skeleton-gap">
            <SkeletonBlock width="100%" height="120px" radius="var(--radius-md)" />
          </div>
        </div>
      </div>

      <div v-else-if="error" class="notice notice-error">
        <span>项目列表暂时取不到：{{ error }}</span>
        <button type="button" class="retry" @click="loadProjects">重试</button>
      </div>

      <div v-else-if="!filtered.length" class="empty">
        <p>这个筛选下还没有项目。</p>
        <button v-if="hasFilter" type="button" class="btn btn-ghost reset" @click="resetFilters">
          查看全部
        </button>
      </div>

      <div v-else class="project-grid">
        <ProjectCard
          v-for="(project, index) in filtered"
          :key="project.id"
          :project="project"
          class="reveal"
          :class="`reveal-${Math.min(index + 1, 4)}`"
        />
      </div>
    </section>
  </div>
</template>

<style scoped>
.page-head {
  padding-block: clamp(56px, 7vw, 88px) 32px;
}

.eyebrow {
  font-size: 11px;
  margin-bottom: 14px;
}

.heading {
  font-size: var(--fs-h1);
  letter-spacing: -0.03em;
}

.lead {
  max-width: 58ch;
  margin-top: 16px;
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.8;
}

.filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px 28px;
  padding: 18px 0;
  border-top: 1px solid var(--line);
  border-bottom: 1px solid var(--line);
  margin-bottom: 28px;
}

.filter-row {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.filter-label {
  flex: none;
  font-size: 10px;
}

.chips {
  display: flex;
  gap: 8px;
  overflow-x: auto;
  padding-bottom: 2px;
  scrollbar-width: none;
}

.chips::-webkit-scrollbar {
  display: none;
}

.chip {
  flex: none;
  padding: 5px 14px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-size: 13px;
  white-space: nowrap;
  transition: color 160ms ease, border-color 160ms ease, background 160ms ease;
}

.chip:hover {
  color: var(--ink);
  border-color: var(--line-strong);
}

.chip.active {
  color: var(--bg);
  background: var(--ink);
  border-color: var(--ink);
}

.count {
  margin-left: auto;
  font-size: 10px;
  color: var(--ink-3);
}

.project-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 24px;
  padding-bottom: clamp(48px, 7vw, 88px);
}

.project-skeleton {
  padding: 20px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.skeleton-gap {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 10px;
}

.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16px;
  margin-bottom: 64px;
}

.reset {
  height: 36px;
}

.retry {
  color: inherit;
  font-size: 12px;
  text-decoration: underline;
  text-underline-offset: 3px;
}

@media (max-width: 900px) {
  .project-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .count {
    margin-left: 0;
  }
}

@media (max-width: 640px) {
  .project-grid {
    grid-template-columns: 1fr;
  }

  .filters {
    align-items: flex-start;
    flex-direction: column;
    gap: 14px;
  }
}
</style>
