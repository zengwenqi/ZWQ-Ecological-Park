<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { apiGet } from '@/api/client';
import type { Project, ProjectsPage, WritingPage } from '@/api/types';
import ArticleRow from '@/components/ArticleRow.vue';
import PortalImage from '@/components/PortalImage.vue';
import ProjectCard from '@/components/ProjectCard.vue';
import SectionHead from '@/components/SectionHead.vue';
import SkeletonBlock from '@/components/SkeletonBlock.vue';
import { mediaSrc } from '@/utils/media';
import { loadSite, siteState } from '@/stores/site';
import { linksState } from '@/stores/links';
import { formatDate, isInternal } from '@/utils/format';
import { applySeo } from '@/utils/seo';
import { vSpotlight } from '@/directives/spotlight';
import { vMagnetic } from '@/directives/magnetic';

const blogUrl = computed(() => linksState.data.blogUrl);

const projects = ref<Project[]>([]);
const projectsLoading = ref(true);
const projectsError = ref<string | null>(null);

const writing = ref<WritingPage | null>(null);
const writingLoading = ref(true);
const writingError = ref<string | null>(null);

const site = computed(() => siteState.data);
const hero = computed(() => siteState.data?.hero ?? null);
const now = computed(() => siteState.data?.now ?? null);
const stack = computed(() => siteState.data?.stack ?? []);
const timeline = computed(() => siteState.data?.timeline.slice(0, 3) ?? []);
const contact = computed(() => siteState.data?.contact ?? []);

const primary = computed(() => hero.value?.primaryCta ?? null);
const secondary = computed(() => hero.value?.secondaryCta ?? null);

const heroImage = computed(() => hero.value?.image ?? null);
const heroLayout = computed(() => hero.value?.imageLayout ?? (mediaSrc(heroImage.value) ? 'split' : 'none'));
const splitHero = computed(() => heroLayout.value === 'split' && !!mediaSrc(heroImage.value));
const backdropHero = computed(() => heroLayout.value === 'backdrop' && !!mediaSrc(heroImage.value));

const titleText = computed(
  () => hero.value?.title || '把做过的东西摆出来，让它们彼此可达。'
);
const titleChars = computed(() => Array.from(titleText.value));

const featuredProjects = computed(() => {
  return [...projects.value]
    .sort((a, b) => Number(b.featured) - Number(a.featured) || a.order - b.order)
    .slice(0, 4);
});

async function loadProjects(): Promise<void> {
  projectsLoading.value = true;
  projectsError.value = null;
  try {
    const page = await apiGet<ProjectsPage>('/projects');
    projects.value = page.items;
  } catch (error) {
    projectsError.value = error instanceof Error ? error.message : '项目列表加载失败';
  } finally {
    projectsLoading.value = false;
  }
}

async function loadWriting(): Promise<void> {
  writingLoading.value = true;
  writingError.value = null;
  try {
    writing.value = await apiGet<WritingPage>('/writing?page=1&size=6');
  } catch (error) {
    writingError.value = error instanceof Error ? error.message : '文章列表加载失败';
  } finally {
    writingLoading.value = false;
  }
}

function linkTarget(href: string): string | undefined {
  if (href.startsWith('mailto:') || isInternal(href)) {
    return undefined;
  }
  return '_blank';
}

function linkRel(href: string): string | undefined {
  return linkTarget(href) === '_blank' ? 'noopener noreferrer' : undefined;
}

watch(site, (data) => {
  if (!data) {
    return;
  }
  applySeo(
    `${data.site.name} · ${data.site.title}`,
    data.site.description,
    mediaSrc(data.site.ogImage) || mediaSrc(data.hero?.image)
  );
});

onMounted(() => {
  void loadSite();
  void loadProjects();
  void loadWriting();
});
</script>

<template>
  <div class="home">
    <section class="hero" :class="{ 'has-backdrop': backdropHero }" v-spotlight>
      <span class="hero-spot" aria-hidden="true"></span>
      <PortalImage
        v-if="backdropHero"
        class="hero-bg"
        :media="heroImage"
        :alt="`${site?.site.name ?? 'AgentHub'} 主视觉`"
        sizes="100vw"
        priority
      />
      <span v-if="backdropHero" class="hero-scrim" aria-hidden="true"></span>
      <div class="container hero-grid reveal">
        <div class="hero-copy">
          <p class="mono eyebrow">{{ hero?.eyebrow || 'PERSONAL DEVELOPER ECOSYSTEM' }}</p>
          <h1 class="title">
            <span class="sr-only">{{ titleText }}</span>
            <span class="title-chars" :key="titleText" aria-hidden="true">
              <span
                v-for="(char, index) in titleChars"
                :key="index"
                class="char"
                :style="{ '--i': index }"
                >{{ char === ' ' ? '\u00A0' : char }}</span
              >
            </span>
          </h1>
          <p class="subtitle">
            {{ hero?.subtitle || '关注 Agent 工程、内容系统与统一身份，长期维护几件能跑的作品。' }}
          </p>

          <div class="cta-row">
            <template v-if="primary">
              <RouterLink
                v-if="isInternal(primary.href)"
                :to="primary.href"
                class="btn btn-primary"
                v-magnetic="0.24"
              >
                {{ primary.label }}
                <span aria-hidden="true">→</span>
              </RouterLink>
              <a
                v-else
                :href="primary.href"
                class="btn btn-primary"
                target="_blank"
                rel="noopener noreferrer"
                v-magnetic="0.24"
              >
                {{ primary.label }}
              </a>
            </template>
            <template v-if="secondary">
              <RouterLink
                v-if="isInternal(secondary.href)"
                :to="secondary.href"
                class="btn btn-ghost"
                v-magnetic="0.2"
              >
                {{ secondary.label }}
              </RouterLink>
              <a
                v-else
                :href="secondary.href"
                class="btn btn-ghost"
                target="_blank"
                rel="noopener noreferrer"
                v-magnetic="0.2"
              >
                {{ secondary.label }}
              </a>
            </template>
          </div>
        </div>

        <div class="hero-side">
          <div v-if="splitHero" class="hero-visual">
            <PortalImage
              :media="heroImage"
              :alt="`${site?.site.name ?? 'AgentHub'} 主视觉`"
              sizes="(max-width: 900px) 100vw, 420px"
              priority
            />
          </div>

          <aside v-if="now" class="now-card">
            <PortalImage
              v-if="now.image"
              class="now-image"
              :media="now.image"
              :alt="now.status"
              ratio="16:9"
              sizes="(max-width: 900px) 100vw, 360px"
            />
            <div class="now-top">
              <span class="mono">NOW</span>
              <span class="live"><span class="dot" aria-hidden="true"></span>进行中</span>
            </div>
            <p class="now-status">{{ now.status }}</p>
            <p class="now-main">{{ now.main }}</p>
            <span class="mono updated">UPDATED {{ formatDate(now.updatedAt) }}</span>
          </aside>
          <aside v-else-if="siteState.loading" class="now-card">
            <SkeletonBlock width="48px" height="11px" />
            <div class="skeleton-gap">
              <SkeletonBlock width="70%" height="24px" />
            </div>
            <div class="skeleton-gap">
              <SkeletonBlock width="100%" height="14px" />
              <SkeletonBlock width="88%" height="14px" />
            </div>
          </aside>
        </div>
      </div>
    </section>

    <div v-if="siteState.error" class="container">
      <div class="notice notice-error">
        <span>站点信息暂时取不到：{{ siteState.error }}</span>
        <button type="button" class="retry" @click="loadSite(true)">重试</button>
      </div>
    </div>

    <section class="section">
      <div class="container">
        <SectionHead index="01" title="项目" action-label="全部项目" action-href="/projects" />

        <div v-if="projectsLoading" class="project-grid">
          <div v-for="n in 3" :key="n" class="project-skeleton">
            <SkeletonBlock width="45%" height="18px" />
            <div class="skeleton-gap">
              <SkeletonBlock width="90%" height="13px" />
              <SkeletonBlock width="70%" height="13px" />
            </div>
            <div class="skeleton-gap">
              <SkeletonBlock width="100%" height="130px" radius="var(--radius-md)" />
            </div>
          </div>
        </div>

        <div v-else-if="projectsError" class="notice notice-error">
          <span>项目列表暂时取不到：{{ projectsError }}</span>
          <button type="button" class="retry" @click="loadProjects">重试</button>
        </div>

        <div v-else-if="!featuredProjects.length" class="empty">
          还没有可以展示的项目。
        </div>

        <div v-else class="project-grid">
          <ProjectCard
            v-for="(project, index) in featuredProjects"
            :key="project.id"
            :project="project"
            class="reveal"
            :class="`reveal-${Math.min(index + 1, 4)}`"
          />
        </div>
      </div>
    </section>

    <section class="section">
      <div class="container">
        <SectionHead index="02" title="探索" note="EXPLORE" />
        <div class="explore-grid">
          <RouterLink to="/ecosystem" class="explore-card" v-spotlight>
            <span class="mono explore-key">MAP</span>
            <h3>生态关系图</h3>
            <p>门户、Agent、博客与统一身份如何彼此连接。</p>
            <span class="explore-arrow" aria-hidden="true">→</span>
          </RouterLink>
          <RouterLink to="/now" class="explore-card" v-spotlight>
            <span class="mono explore-key">NOW</span>
            <h3>动态</h3>
            <p>正在做的事、最近的进展与完整时间线。</p>
            <span class="explore-arrow" aria-hidden="true">→</span>
          </RouterLink>
          <RouterLink to="/lab" class="explore-card" v-spotlight>
            <span class="mono explore-key">LAB</span>
            <h3>实验室</h3>
            <p>实际在用的技术栈、工具与工作方式。</p>
            <span class="explore-arrow" aria-hidden="true">→</span>
          </RouterLink>
        </div>
      </div>
    </section>

    <section v-if="now" class="section">
      <div class="container">
        <SectionHead index="03" title="现在" note="NOW" />
        <div class="now-grid">
          <div class="now-item">
            <span class="mono label">主线</span>
            <p>{{ now.main }}</p>
          </div>
          <div class="now-item">
            <span class="mono label">最近</span>
            <p>{{ now.recent }}</p>
          </div>
          <div class="now-item">
            <span class="mono label">下一步</span>
            <p>{{ now.next }}</p>
          </div>
        </div>
      </div>
    </section>

    <section class="section">
      <div class="container">
        <SectionHead
          index="04"
          title="文章"
          :note="writing?.stale ? '快照 · 可能不是最新' : undefined"
          action-label="全部文章"
          action-href="/writing"
        />

        <div v-if="writingLoading" class="article-skeleton">
          <div v-for="n in 4" :key="n" class="article-skeleton-row">
            <SkeletonBlock width="64px" height="11px" />
            <div>
              <SkeletonBlock width="58%" height="17px" />
              <div class="skeleton-gap">
                <SkeletonBlock width="86%" height="12px" />
              </div>
            </div>
          </div>
        </div>

        <div v-else-if="writingError" class="notice notice-error">
          <span>文章暂时取不到，去博客看看</span>
          <a
            v-if="blogUrl"
            :href="blogUrl"
            class="retry"
            target="_blank"
            rel="noopener noreferrer"
          >
            打开博客
          </a>
        </div>

        <template v-else-if="writing">
          <div v-if="writing.stale" class="notice stale-note">
            <span>博客暂时不可用，展示的是最近一次快照，内容可能不是最新。</span>
            <a
              v-if="blogUrl"
              :href="blogUrl"
              class="retry"
              target="_blank"
              rel="noopener noreferrer"
            >
              打开博客
            </a>
          </div>

          <div v-if="writing.items.length" class="article-list">
            <ArticleRow v-for="item in writing.items" :key="item.id" :item="item" />
          </div>
          <div v-else class="empty">还没有发布文章。</div>
        </template>
      </div>
    </section>

    <section v-if="stack.length" class="section">
      <div class="container">
        <SectionHead index="05" title="技术栈" note="STACK" />
        <div class="stack-grid">
          <div v-for="group in stack" :key="group.group" class="stack-row">
            <span class="mono group">{{ group.group }}</span>
            <ul class="tag-list">
              <li v-for="item in group.items" :key="item" class="tag">{{ item }}</li>
            </ul>
          </div>
        </div>
      </div>
    </section>

    <section v-if="timeline.length" class="section">
      <div class="container">
        <SectionHead
          index="06"
          title="时间线"
          note="TIMELINE"
          action-label="完整时间线"
          action-href="/now"
        />
        <ol class="timeline">
          <li v-for="item in timeline" :key="`${item.date}-${item.title}`" class="timeline-item">
            <span class="mono tl-date">{{ item.date }}</span>
            <div class="tl-body">
              <h3 class="tl-title">{{ item.title }}</h3>
              <p v-if="item.description" class="tl-desc">{{ item.description }}</p>
            </div>
          </li>
        </ol>
      </div>
    </section>

    <section v-if="contact.length" class="section">
      <div class="container">
        <SectionHead index="07" title="联系" note="CONTACT" />
        <div class="contact-grid">
          <a
            v-for="item in contact"
            :key="item.href"
            :href="item.href"
            class="contact-card"
            :target="linkTarget(item.href)"
            :rel="linkRel(item.href)"
          >
            <span class="mono label">{{ item.label }}</span>
            <span class="value">{{ item.value }}</span>
            <span class="arrow" aria-hidden="true">→</span>
          </a>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.hero {
  position: relative;
  padding-block: clamp(64px, 9vw, 116px) clamp(40px, 6vw, 76px);
}

.hero-spot {
  position: absolute;
  inset: 0;
  pointer-events: none;
  opacity: 0;
  background: radial-gradient(
    560px circle at var(--mx, 70%) var(--my, 30%),
    color-mix(in srgb, var(--accent) 14%, transparent),
    transparent 62%
  );
  transition: opacity 320ms ease;
}

.hero[data-spot='on'] .hero-spot {
  opacity: 1;
}

.hero-bg {
  position: absolute;
  inset: 0;
  z-index: 0;
  height: 100%;
  border-radius: 0;
  opacity: 0.62;
}

.hero-scrim {
  position: absolute;
  inset: 0;
  z-index: 1;
  pointer-events: none;
  background:
    linear-gradient(100deg, var(--bg) 8%, color-mix(in srgb, var(--bg) 72%, transparent) 46%, transparent 78%),
    linear-gradient(to top, var(--bg) 2%, transparent 42%);
}

.hero-side {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.hero-visual {
  overflow: hidden;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface-2);
  box-shadow: var(--shadow-card);
}

.now-image {
  margin: -22px -22px 16px;
  border-radius: calc(var(--radius-lg) - 1px) calc(var(--radius-lg) - 1px) 0 0;
}

.hero-grid {
  position: relative;
  z-index: 2;
  display: grid;
  grid-template-columns: minmax(0, 1.5fr) minmax(280px, 0.8fr);
  gap: clamp(32px, 6vw, 80px);
  align-items: end;
}

.eyebrow {
  color: var(--ink-3);
  font-size: 11px;
  margin-bottom: 18px;
}

.title {
  max-width: 16ch;
  font-size: var(--fs-display);
  letter-spacing: -0.03em;
}

.title-chars {
  display: inline;
}

.char {
  display: inline-block;
  animation: char-in 720ms var(--ease-pop) both;
  animation-delay: calc(var(--i) * 20ms);
}

@keyframes char-in {
  from {
    opacity: 0;
    transform: translateY(0.36em) scale(0.94);
  }
  to {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

.subtitle {
  max-width: 46ch;
  margin-top: 20px;
  color: var(--ink-2);
  font-size: clamp(15px, 1.3vw, 17px);
  line-height: 1.8;
}

.cta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 32px;
}

.now-card {
  padding: 22px;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--bg-elevated);
  box-shadow: var(--shadow-card);
}

.now-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.live {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  color: var(--ink-2);
  font-size: 12px;
}

.dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--ok);
  box-shadow: 0 0 0 3px rgba(110, 231, 168, 0.12);
}

.now-status {
  margin-top: 14px;
  font-family: var(--font-display);
  font-size: 22px;
  font-weight: 700;
  letter-spacing: -0.01em;
}

.now-main {
  margin-top: 8px;
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.7;
}

.updated {
  display: block;
  margin-top: 18px;
  color: var(--ink-3);
  font-size: 10px;
}

.skeleton-gap {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 10px;
}

.project-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 24px;
}

.project-skeleton {
  padding: 20px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.explore-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.explore-card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 22px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  transition: transform 380ms var(--ease-pop), border-color 200ms ease, background 200ms ease,
    box-shadow 260ms ease;
}

.explore-card:hover {
  transform: translateY(-4px) scale(1.015);
  border-color: var(--line-strong);
  background: var(--bg-elevated);
  box-shadow: var(--shadow-card);
}

.explore-card:active {
  transform: translateY(-1px) scale(0.99);
}

.explore-card::after {
  content: '';
  position: absolute;
  inset: 0;
  border-radius: inherit;
  background: radial-gradient(
    220px circle at var(--mx, 50%) var(--my, 50%),
    color-mix(in srgb, var(--accent) 12%, transparent),
    transparent 70%
  );
  opacity: 0;
  transition: opacity 260ms ease;
  pointer-events: none;
}

.explore-card[data-spot='on']::after {
  opacity: 1;
}

.explore-key {
  color: var(--ink-3);
  font-size: 9px;
}

.explore-card h3 {
  font-size: 17px;
}

.explore-card p {
  max-width: 30ch;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.7;
}

.explore-arrow {
  position: absolute;
  right: 20px;
  top: 20px;
  color: var(--ink-3);
  transition: transform 320ms var(--ease-pop), color 180ms ease;
}

.explore-card:hover .explore-arrow {
  color: var(--ink);
  transform: translateX(3px);
}

.now-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  overflow: hidden;
}

.now-item {
  padding: 24px;
  border-left: 1px solid var(--line);
}

.now-item:first-child {
  border-left: 0;
}

.now-item .label {
  display: block;
  margin-bottom: 10px;
  font-size: 10px;
}

.now-item p {
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.75;
}

.article-skeleton {
  border-top: 1px solid var(--line);
  padding-top: 8px;
}

.article-skeleton-row {
  display: grid;
  grid-template-columns: 92px minmax(0, 1fr);
  gap: 20px;
  padding: 20px 6px;
  border-bottom: 1px solid var(--line);
}

.article-list {
  border-top: 1px solid var(--line);
}

.stale-note {
  margin-bottom: 16px;
  border-color: color-mix(in srgb, var(--accent) 28%, transparent);
  background: var(--accent-weak);
  color: var(--ink-2);
}

.retry {
  color: inherit;
  font-size: 12px;
  text-decoration: underline;
  text-underline-offset: 3px;
}

.stack-grid {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.stack-row {
  display: grid;
  grid-template-columns: 110px minmax(0, 1fr);
  gap: 20px;
  align-items: start;
}

.stack-row .group {
  padding-top: 4px;
  font-size: 10px;
}

.timeline {
  display: flex;
  flex-direction: column;
}

.timeline-item {
  display: grid;
  grid-template-columns: 110px minmax(0, 1fr);
  gap: 20px;
  padding: 18px 0;
  border-bottom: 1px solid var(--line);
}

.timeline-item:last-child {
  border-bottom: 0;
}

.tl-date {
  padding-top: 2px;
  font-size: 11px;
}

.tl-title {
  font-size: 17px;
  font-weight: 700;
}

.tl-desc {
  margin-top: 5px;
  color: var(--ink-2);
  font-size: var(--fs-small);
}

.contact-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.contact-card {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 18px 20px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  transition: border-color 160ms ease, background 160ms ease;
}

.contact-card:hover {
  border-color: var(--line-strong);
  background: var(--bg-elevated);
}

.contact-card .label {
  font-size: 10px;
}

.contact-card .value {
  font-size: var(--fs-small);
  color: var(--ink);
}

.contact-card .arrow {
  margin-left: auto;
  color: var(--ink-3);
  transition: transform 160ms ease, color 160ms ease;
}

.contact-card:hover .arrow {
  color: var(--ink);
  transform: translateX(3px);
}

@media (max-width: 1023px) {
  .hero-grid {
    grid-template-columns: 1fr;
    align-items: start;
  }

  .hero-visual,
  .now-card {
    max-width: 480px;
  }
}

@media (max-width: 900px) {
  .project-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .now-grid {
    grid-template-columns: 1fr;
  }

  .now-item {
    border-left: 0;
    border-top: 1px solid var(--line);
  }

  .now-item:first-child {
    border-top: 0;
  }
}

@media (max-width: 640px) {
  .title {
    font-size: clamp(34px, 9vw, 38px);
  }

  .project-grid,
  .contact-grid,
  .explore-grid {
    grid-template-columns: 1fr;
  }

  .stack-row,
  .timeline-item,
  .article-skeleton-row {
    grid-template-columns: 1fr;
    gap: 8px;
  }

  .article-skeleton-row > :first-child {
    display: none;
  }
}
</style>
