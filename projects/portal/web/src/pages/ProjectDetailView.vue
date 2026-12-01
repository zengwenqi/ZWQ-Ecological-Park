<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { motion } from 'motion-v';
import { apiGet, ApiError } from '@/api/client';
import type { Project } from '@/api/types';
import PortalImage from '@/components/PortalImage.vue';
import StatusPill from '@/components/StatusPill.vue';
import SkeletonBlock from '@/components/SkeletonBlock.vue';
import StoryRenderer from '@/components/StoryRenderer.vue';
import { isVideoRef, mediaSrc } from '@/utils/media';
import { applySeo } from '@/utils/seo';

const STATUS_LABEL: Record<string, string> = {
  active: '进行中',
  wip: '开发中',
  archived: '已归档',
  planned: '筹备中'
};

const route = useRoute();
const project = ref<Project | null>(null);
const state = ref<'loading' | 'ready' | 'missing' | 'error'>('loading');

const accentStyle = computed(() => ({ '--accent': project.value?.accent ?? 'var(--accent)' }));
const yearLabel = computed(() => (project.value ? String(project.value.year) : ''));
const kindLabel = computed(() => (project.value?.kind === 'infra' ? '基础设施' : '作品'));

async function load(id: string): Promise<void> {
  state.value = 'loading';
  try {
    project.value = await apiGet<Project>(`/projects/${encodeURIComponent(id)}`);
    state.value = 'ready';
    applySeo(
      `${project.value.name} · AgentHub`,
      project.value.description ?? project.value.tagline,
      mediaSrc(project.value.cover)
    );
  } catch (error) {
    project.value = null;
    state.value = error instanceof ApiError && error.status === 404 ? 'missing' : 'error';
  }
}

watch(
  () => String(route.params.id ?? ''),
  (id) => {
    if (id) {
      void load(id);
    }
  },
  { immediate: true }
);
</script>

<template>
  <div class="detail">
    <div class="container">
      <nav class="crumbs" aria-label="面包屑">
        <RouterLink to="/projects">项目</RouterLink>
        <span aria-hidden="true">/</span>
        <span class="mono">{{ route.params.id }}</span>
      </nav>

      <div v-if="state === 'loading'" class="loading">
        <SkeletonBlock width="120px" height="12px" />
        <div class="skeleton-gap">
          <SkeletonBlock width="60%" height="56px" />
          <SkeletonBlock width="44%" height="18px" />
        </div>
        <div class="skeleton-gap">
          <SkeletonBlock width="100%" height="220px" radius="var(--radius-lg)" />
        </div>
      </div>

      <div v-else-if="state === 'missing'" class="empty-wrap">
        <p class="mono">404 / PROJECT</p>
        <h1>没有找到这个项目</h1>
        <p class="muted">它可能还没登记，或者已经从清单里移除。</p>
        <RouterLink to="/projects" class="btn btn-ghost">回到项目矩阵</RouterLink>
      </div>

      <div v-else-if="state === 'error'" class="empty-wrap">
        <p class="mono">ERROR</p>
        <h1>项目信息暂时取不到</h1>
        <p class="muted">清单服务可能正在重启，稍后再试。</p>
        <button type="button" class="btn btn-ghost" @click="load(String(route.params.id))">
          重试
        </button>
      </div>

      <template v-else-if="project">
        <motion.header
          class="hero"
          :style="accentStyle"
          :initial="{ opacity: 0, y: 26 }"
          :animate="{ opacity: 1, y: 0 }"
          :transition="{ duration: 0.6, ease: [0.22, 1, 0.36, 1] }"
        >
          <div class="hero-main">
            <p class="mono eyebrow">PROJECT / {{ project.id }}</p>
            <h1 class="title">{{ project.name }}</h1>
            <p class="tagline">{{ project.tagline }}</p>
            <p v-if="project.description" class="desc">{{ project.description }}</p>

            <div class="cta-row">
              <motion.a
                v-if="project.url"
                :href="project.url"
                class="btn btn-primary"
                target="_blank"
                rel="noopener noreferrer"
                :while-hover="{ y: -2 }"
                :while-press="{ scale: 0.97 }"
              >
                进入项目
                <span aria-hidden="true">→</span>
              </motion.a>
              <a
                v-if="project.repo"
                :href="project.repo"
                class="btn btn-ghost"
                target="_blank"
                rel="noopener noreferrer"
              >
                源码
              </a>
              <a
                v-if="project.docs"
                :href="project.docs"
                class="btn btn-ghost"
                target="_blank"
                rel="noopener noreferrer"
              >
                文档
              </a>
            </div>
          </div>

          <div v-if="project.cover" class="visual has-cover">
            <PortalImage
              :media="project.cover"
              :alt="`${project.name} 封面`"
              sizes="(max-width: 900px) 100vw, 420px"
              priority
            />
          </div>
          <div v-else class="visual" aria-hidden="true">
            <span class="ring ring-a"></span>
            <span class="ring ring-b"></span>
            <span class="monogram">{{ project.name.slice(0, 1) }}</span>
            <span class="mono visual-tag">{{ project.accent }}</span>
          </div>
        </motion.header>

        <div class="facts">
          <div class="fact">
            <span class="mono">状态</span>
            <StatusPill :status="project.status" />
          </div>
          <div class="fact">
            <span class="mono">类型</span>
            <strong>{{ kindLabel }}</strong>
          </div>
          <div class="fact">
            <span class="mono">年份</span>
            <strong>{{ yearLabel }}</strong>
          </div>
          <div class="fact">
            <span class="mono">统一身份</span>
            <strong>{{ project.sso ? '已接入 SSO' : '独立账号' }}</strong>
          </div>
        </div>

        <section v-if="project.gallery.length" class="gallery-panel">
          <div class="gallery-head">
            <h2>图库</h2>
            <span class="mono">{{ project.gallery.length }} ITEMS</span>
          </div>
          <div class="gallery-grid">
            <figure
              v-for="(item, index) in project.gallery"
              :key="index"
              class="gallery-item"
              :class="item.layout ? `layout-${item.layout}` : undefined"
            >
              <div class="gallery-media">
                <video
                  v-if="isVideoRef(item.media)"
                  :src="mediaSrc(item.media)"
                  controls
                  playsinline
                  preload="metadata"
                ></video>
                <PortalImage
                  v-else
                  :media="item.media"
                  :alt="item.caption ?? `${project.name} 图库 ${index + 1}`"
                  sizes="(max-width: 900px) 100vw, 420px"
                />
              </div>
              <figcaption v-if="item.caption || item.credit" class="gallery-caption">
                <span v-if="item.caption">{{ item.caption }}</span>
                <span v-if="item.credit" class="mono credit">{{ item.credit }}</span>
              </figcaption>
            </figure>
          </div>
        </section>

        <StoryRenderer
          v-if="project.story?.length"
          class="project-story"
          :blocks="project.story"
        />

        <div class="grid">
          <section class="panel">
            <h2>技术栈</h2>
            <ul v-if="project.stack.length" class="tag-list">
              <li v-for="tech in project.stack" :key="tech" class="tag">{{ tech }}</li>
            </ul>
            <p v-else class="muted">暂未登记。</p>
          </section>

          <section class="panel">
            <h2>入口</h2>
            <ul class="link-list">
              <li v-if="project.url">
                <a :href="project.url" target="_blank" rel="noopener noreferrer">
                  <span>{{ project.name }}</span>
                  <span class="arrow" aria-hidden="true">→</span>
                </a>
              </li>
              <li v-if="project.repo">
                <a :href="project.repo" target="_blank" rel="noopener noreferrer">
                  <span>源码仓库</span>
                  <span class="arrow" aria-hidden="true">→</span>
                </a>
              </li>
              <li v-if="project.docs">
                <a :href="project.docs" target="_blank" rel="noopener noreferrer">
                  <span>设计文档</span>
                  <span class="arrow" aria-hidden="true">→</span>
                </a>
              </li>
            </ul>
          </section>

          <section class="panel wide">
            <h2>在生态中的位置</h2>
            <p class="muted">
              它不是孤立的页面：统一身份负责登录，博客提供持续更新的内容，门户把这些入口摆在一起。
              想知道它们怎么连起来，可以打开生态关系图。
            </p>
            <div class="panel-actions">
              <RouterLink to="/ecosystem" class="link-arrow">
                查看生态关系图 <span aria-hidden="true">→</span>
              </RouterLink>
              <RouterLink to="/projects" class="link-arrow">
                回到项目矩阵 <span aria-hidden="true">→</span>
              </RouterLink>
            </div>
          </section>
        </div>
      </template>
    </div>
  </div>
</template>

<style scoped>
.detail {
  padding-block: clamp(36px, 5vw, 64px) clamp(56px, 7vw, 96px);
}

.crumbs {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 32px;
  color: var(--ink-3);
  font-size: 12px;
}

.crumbs a {
  color: var(--ink-2);
}

.crumbs a:hover {
  color: var(--ink);
}

.loading,
.empty-wrap {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 16px;
  min-height: 320px;
  padding-top: 40px;
}

.empty-wrap h1 {
  font-size: var(--fs-h1);
}

.skeleton-gap {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;
  margin-top: 8px;
}

.hero {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(240px, 0.7fr);
  gap: clamp(28px, 5vw, 64px);
  align-items: center;
  padding: clamp(28px, 4vw, 52px);
  overflow: hidden;
  border: 1px solid color-mix(in srgb, var(--accent) 26%, var(--line));
  border-radius: var(--radius-lg);
  background:
    radial-gradient(560px 300px at 82% 12%, color-mix(in srgb, var(--accent) 16%, transparent), transparent 66%),
    var(--surface);
}

.eyebrow {
  color: color-mix(in srgb, var(--accent) 68%, var(--ink-3));
  margin-bottom: 16px;
}

.title {
  font-size: var(--fs-display);
  letter-spacing: -0.035em;
}

.tagline {
  margin-top: 16px;
  color: var(--ink);
  font-size: clamp(17px, 1.5vw, 20px);
  line-height: 1.6;
}

.desc {
  max-width: 52ch;
  margin-top: 14px;
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.8;
}

.cta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 30px;
}

.visual {
  position: relative;
  display: grid;
  place-items: center;
  aspect-ratio: 1;
  max-width: 300px;
  margin-inline: auto;
}

.monogram {
  position: relative;
  z-index: 2;
  display: grid;
  place-items: center;
  width: 44%;
  aspect-ratio: 1;
  border-radius: 50%;
  background: color-mix(in srgb, var(--accent) 18%, var(--bg-elevated));
  border: 1px solid color-mix(in srgb, var(--accent) 45%, transparent);
  color: color-mix(in srgb, var(--accent) 80%, #ffffff);
  font-family: var(--font-display);
  font-size: clamp(40px, 5vw, 56px);
  font-weight: 700;
  box-shadow: 0 0 60px color-mix(in srgb, var(--accent) 22%, transparent);
}

.ring {
  position: absolute;
  inset: 8%;
  border: 1px solid color-mix(in srgb, var(--accent) 24%, transparent);
  border-radius: 50%;
  animation: spin 18s linear infinite;
}

.ring-b {
  inset: 20%;
  border-style: dashed;
  border-color: color-mix(in srgb, var(--accent) 32%, transparent);
  animation-duration: 26s;
  animation-direction: reverse;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.visual-tag {
  position: absolute;
  right: 4%;
  bottom: 2%;
  font-size: 9px;
  color: color-mix(in srgb, var(--accent) 60%, var(--ink-3));
}

.visual.has-cover {
  max-width: 420px;
  aspect-ratio: 16 / 10;
  overflow: hidden;
  border: 1px solid color-mix(in srgb, var(--accent) 30%, var(--line));
  border-radius: var(--radius-md);
  background: var(--surface-2);
}

.visual.has-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.visual.has-cover :deep(.portal-image) {
  width: 100%;
  height: 100%;
  border-radius: 0;
}

.gallery-panel {
  margin-top: 20px;
  padding: 24px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.gallery-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
}

.gallery-head h2 {
  font-size: 16px;
}

.gallery-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 14px;
}

.gallery-item {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.gallery-media {
  display: block;
  overflow: hidden;
  aspect-ratio: 16 / 10;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--surface-2);
  transition: transform 320ms var(--ease-pop), border-color 180ms ease;
}

.gallery-media:hover {
  transform: translateY(-3px);
  border-color: var(--line-strong);
}

.gallery-media img,
.gallery-media video {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.gallery-item figcaption {
  color: var(--ink-3);
  font-size: 12px;
  line-height: 1.6;
}

.gallery-caption {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
}

.gallery-caption .credit {
  font-size: 10px;
}

.gallery-media :deep(.portal-image) {
  width: 100%;
  height: 100%;
  border-radius: 0;
}

.gallery-item.layout-full {
  grid-column: 1 / -1;
}

.gallery-item.layout-full .gallery-media {
  aspect-ratio: 21 / 9;
}

.project-story {
  margin-top: 20px;
}

.facts {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  margin-top: 24px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  overflow: hidden;
}

.fact {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 18px 20px;
  border-left: 1px solid var(--line);
}

.fact:first-child {
  border-left: 0;
}

.fact strong {
  font-size: var(--fs-small);
  font-weight: 400;
  color: var(--ink);
}

.grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 20px;
  margin-top: 20px;
}

.panel {
  padding: 24px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.panel h2 {
  margin-bottom: 16px;
  font-size: 16px;
}

.panel.wide {
  grid-column: span 2;
}

.panel-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 24px;
  margin-top: 20px;
}

.link-list {
  display: flex;
  flex-direction: column;
}

.link-list li + li {
  border-top: 1px solid var(--line);
}

.link-list a {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 0;
  font-size: var(--fs-small);
  color: var(--ink-2);
  transition: color 160ms ease;
}

.link-list a:hover {
  color: var(--ink);
}

.link-list a:hover .arrow {
  transform: translateX(3px);
}

.arrow {
  color: var(--ink-3);
  transition: transform 160ms ease, color 160ms ease;
}

.link-list a:hover .arrow {
  color: var(--ink);
}

@media (max-width: 900px) {
  .hero {
    grid-template-columns: 1fr;
  }

  .visual {
    max-width: 220px;
    order: -1;
  }

  .facts {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .fact:nth-child(3) {
    border-left: 0;
  }

  .fact:nth-child(n + 3) {
    border-top: 1px solid var(--line);
  }
}

@media (max-width: 640px) {
  .grid {
    grid-template-columns: 1fr;
  }

  .panel.wide {
    grid-column: auto;
  }
}

@media (prefers-reduced-motion: reduce) {
  .ring {
    animation: none;
  }
}
</style>
