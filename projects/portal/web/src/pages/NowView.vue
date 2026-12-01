<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { motion } from 'motion-v';
import { apiGet } from '@/api/client';
import type { Project, ProjectsPage } from '@/api/types';
import { loadSite, siteState } from '@/stores/site';
import { formatDate } from '@/utils/format';
import PortalImage from '@/components/PortalImage.vue';
import StatusPill from '@/components/StatusPill.vue';
import SkeletonBlock from '@/components/SkeletonBlock.vue';
import { applySeo } from '@/utils/seo';

const projects = ref<Project[]>([]);
const now = computed(() => siteState.data?.now ?? null);
const timeline = computed(() => siteState.data?.timeline ?? []);
const activeProjects = computed(() =>
  projects.value.filter((project) => project.status === 'active' || project.status === 'wip')
);
const loading = computed(() => siteState.loading && !siteState.data);

onMounted(async () => {
  applySeo('动态 · AgentHub', '正在做的事、最近的进展与完整时间线。');
  void loadSite();
  try {
    const page = await apiGet<ProjectsPage>('/projects?status=active');
    projects.value = page.items;
  } catch {
    projects.value = [];
  }
});
</script>

<template>
  <div class="now">
    <div class="container">
      <header class="page-head">
        <p class="mono eyebrow">NOW / {{ now ? formatDate(now.updatedAt) : '—' }}</p>
        <h1>
          <span class="now-word">Now</span>
          <span v-if="now" class="status">{{ now.status }}</span>
        </h1>
        <p class="lede">
          这里记的是“正在发生”而不是“已经完成”。项目状态、最近改动和下一步都按时间摊开，
          过一段时间回来，会看到它确实在往前走。
        </p>
      </header>

      <PortalImage
        v-if="now?.image"
        class="now-banner"
        :media="now.image"
        :alt="now.status"
        ratio="21:9"
        sizes="100vw"
        priority
      />

      <div v-if="loading" class="loading">
        <SkeletonBlock width="100%" height="190px" radius="var(--radius-lg)" />
        <SkeletonBlock width="100%" height="120px" radius="var(--radius-md)" />
      </div>

      <template v-else>
        <div v-if="now" class="focus-grid">
          <motion.article
            class="focus-card primary"
            :initial="{ opacity: 0, y: 18 }"
            :animate="{ opacity: 1, y: 0 }"
            :transition="{ duration: 0.55, ease: [0.22, 1, 0.36, 1] }"
          >
            <p class="mono label">主线条</p>
            <p class="focus-text">{{ now.main }}</p>
          </motion.article>
          <motion.article
            class="focus-card"
            :initial="{ opacity: 0, y: 18 }"
            :animate="{ opacity: 1, y: 0 }"
            :transition="{ delay: 0.08, duration: 0.55, ease: [0.22, 1, 0.36, 1] }"
          >
            <p class="mono label">最近</p>
            <p class="focus-text">{{ now.recent }}</p>
          </motion.article>
          <motion.article
            class="focus-card"
            :initial="{ opacity: 0, y: 18 }"
            :animate="{ opacity: 1, y: 0 }"
            :transition="{ delay: 0.16, duration: 0.55, ease: [0.22, 1, 0.36, 1] }"
          >
            <p class="mono label">下一步</p>
            <p class="focus-text">{{ now.next }}</p>
          </motion.article>
        </div>

        <section v-if="activeProjects.length" class="block">
          <header class="block-head">
            <h2>正在推进的项目</h2>
            <RouterLink to="/projects" class="mono more">全部项目 →</RouterLink>
          </header>
          <div class="project-list">
            <RouterLink
              v-for="project in activeProjects"
              :key="project.id"
              :to="`/projects/${project.id}`"
              class="project-row"
              :style="{ '--accent': project.accent }"
            >
              <span class="project-dot" aria-hidden="true"></span>
              <span class="project-name">{{ project.name }}</span>
              <span class="project-tagline">{{ project.tagline }}</span>
              <StatusPill :status="project.status" />
              <span class="project-arrow" aria-hidden="true">→</span>
            </RouterLink>
          </div>
        </section>

        <section class="block">
          <header class="block-head">
            <h2>时间线</h2>
            <span class="mono muted">{{ timeline.length }} 个节点</span>
          </header>

          <ol v-if="timeline.length" class="timeline">
            <motion.li
              v-for="(item, index) in timeline"
              :key="`${item.date}-${item.title}`"
              class="timeline-item"
              :initial="{ opacity: 0, x: 14 }"
              :while-in-view="{ opacity: 1, x: 0 }"
              :in-view-options="{ once: true, amount: 0.35 }"
              :transition="{ delay: Math.min(index, 6) * 0.05, duration: 0.45, ease: [0.22, 1, 0.36, 1] }"
            >
              <span class="mono date">{{ formatDate(item.date) }}</span>
              <span class="marker" aria-hidden="true"></span>
              <div class="body">
                <h3>{{ item.title }}</h3>
                <p v-if="item.description">{{ item.description }}</p>
                <span v-if="item.type" class="mono kind">{{ item.type }}</span>
              </div>
            </motion.li>
          </ol>
          <p v-else class="muted">时间线暂时为空，等下一次更新。</p>
        </section>
      </template>
    </div>
  </div>
</template>

<style scoped>
.now {
  padding-block: clamp(36px, 5vw, 64px) clamp(56px, 7vw, 96px);
}

.page-head {
  max-width: 780px;
  margin-bottom: clamp(32px, 4vw, 50px);
}

.eyebrow {
  color: var(--ink-3);
  margin-bottom: 14px;
}

h1 {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 18px;
  font-size: var(--fs-display);
  letter-spacing: -0.04em;
}

.now-word {
  font-family: var(--font-serif);
  font-style: italic;
  font-weight: 400;
}

.status {
  font-size: clamp(18px, 2vw, 26px);
  font-weight: 400;
  color: var(--ink-2);
  letter-spacing: -0.01em;
}

.lede {
  max-width: 62ch;
  margin-top: 18px;
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.85;
}

.loading {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.now-banner {
  margin-bottom: clamp(24px, 4vw, 40px);
  border-radius: var(--radius-lg);
  border: 1px solid var(--line);
}

.focus-grid {
  display: grid;
  grid-template-columns: 1.2fr 1fr 1fr;
  gap: 16px;
}

.focus-card {
  padding: 22px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.focus-card.primary {
  border-color: color-mix(in srgb, var(--accent) 32%, transparent);
  background:
    radial-gradient(
      320px 160px at 10% 0%,
      color-mix(in srgb, var(--accent) 14%, transparent),
      transparent 70%
    ),
    var(--surface);
}

.label {
  color: var(--ink-3);
  font-size: 10px;
}

.focus-text {
  margin-top: 12px;
  font-size: var(--fs-small);
  line-height: 1.75;
}

.block {
  margin-top: clamp(40px, 5vw, 64px);
}

.block-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
}

.block-head h2 {
  font-size: var(--fs-h3);
}

.more {
  font-size: 10px;
  color: var(--ink-3);
}

.more:hover {
  color: var(--ink);
}

.project-list {
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  overflow: hidden;
}

.project-row {
  display: grid;
  grid-template-columns: auto minmax(120px, 0.5fr) minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 16px;
  padding: 15px 20px;
  transition: background 180ms ease;
}

.project-row + .project-row {
  border-top: 1px solid var(--line);
}

.project-row:hover {
  background: var(--bg-elevated);
}

.project-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--accent);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--accent) 12%, transparent);
}

.project-name {
  font-weight: 700;
  font-size: 14px;
}

.project-tagline {
  color: var(--ink-3);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.project-arrow {
  color: var(--ink-3);
  transition: transform 180ms ease, color 180ms ease;
}

.project-row:hover .project-arrow {
  color: var(--ink);
  transform: translateX(3px);
}

.timeline {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding-left: 8px;
}

.timeline::before {
  content: '';
  position: absolute;
  top: 6px;
  bottom: 12px;
  left: 92px;
  width: 1px;
  background: var(--line);
}

.timeline-item {
  display: grid;
  grid-template-columns: 74px 16px minmax(0, 1fr);
  gap: 14px;
  padding: 14px 0;
}

.date {
  color: var(--ink-3);
  font-size: 10px;
  padding-top: 4px;
}

.marker {
  position: relative;
  width: 9px;
  height: 9px;
  margin-top: 7px;
  margin-left: 3px;
  border: 1px solid var(--line-strong);
  border-radius: 50%;
  background: var(--bg);
  z-index: 1;
}

.timeline-item:hover .marker {
  border-color: var(--focus);
  background: var(--focus);
  box-shadow: 0 0 0 5px rgba(201, 194, 255, 0.12);
}

.body h3 {
  font-size: 15px;
}

.body p {
  margin-top: 6px;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.7;
}

.kind {
  display: inline-block;
  margin-top: 8px;
  padding: 2px 7px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-3);
  font-size: 9px;
}

@media (max-width: 900px) {
  .focus-grid {
    grid-template-columns: 1fr;
  }

  .project-row {
    grid-template-columns: auto minmax(0, 1fr) auto auto;
  }

  .project-tagline {
    display: none;
  }

  .timeline::before {
    left: 78px;
  }

  .timeline-item {
    grid-template-columns: 60px 16px minmax(0, 1fr);
  }
}
</style>
