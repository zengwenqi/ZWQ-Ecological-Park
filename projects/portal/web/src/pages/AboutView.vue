<script setup lang="ts">
import { computed } from 'vue';
import { marked } from 'marked';
import PortalImage from '@/components/PortalImage.vue';
import SectionHead from '@/components/SectionHead.vue';
import SkeletonBlock from '@/components/SkeletonBlock.vue';
import StoryRenderer from '@/components/StoryRenderer.vue';
import { loadSite, siteState } from '@/stores/site';
import { formatDate, isInternal } from '@/utils/format';

const site = computed(() => siteState.data);
const portrait = computed(() => site.value?.hero?.portrait ?? null);

const aboutHtml = computed(() => {
  const markdown = site.value?.aboutMarkdown?.trim();
  if (!markdown) {
    return '';
  }
  return marked.parse(markdown, { async: false }) as string;
});

const initial = computed(() => {
  const source = site.value?.site.owner || site.value?.site.name || 'A';
  return source.slice(0, 1).toUpperCase();
});

function linkTarget(href: string): string | undefined {
  if (href.startsWith('mailto:') || isInternal(href)) {
    return undefined;
  }
  return '_blank';
}

function linkRel(href: string): string | undefined {
  return linkTarget(href) === '_blank' ? 'noopener noreferrer' : undefined;
}
</script>

<template>
  <div class="about-page">
    <header class="container page-head">
      <p class="mono eyebrow">ABOUT</p>
      <h1 class="heading">关于</h1>
      <p class="lead">
        {{ site?.site.description || '一个开发者把做过的项目摆出来的地方。' }}
      </p>
    </header>

    <div v-if="siteState.loading && !site" class="container about-grid">
      <div class="side">
        <SkeletonBlock width="64px" height="64px" radius="50%" />
        <div class="skeleton-gap">
          <SkeletonBlock width="60%" height="22px" />
          <SkeletonBlock width="40%" height="12px" />
        </div>
      </div>
      <div class="main">
        <div class="skeleton-gap">
          <SkeletonBlock width="100%" height="14px" />
          <SkeletonBlock width="92%" height="14px" />
          <SkeletonBlock width="84%" height="14px" />
          <SkeletonBlock width="96%" height="14px" />
        </div>
      </div>
    </div>

    <div v-else-if="siteState.error && !site" class="container">
      <div class="notice notice-error">
        <span>站点信息暂时取不到：{{ siteState.error }}</span>
        <button type="button" class="inline-link" @click="loadSite(true)">重试</button>
      </div>
    </div>

    <div v-else-if="site" class="container about-grid">
      <aside class="side">
        <div class="identity">
          <PortalImage
            v-if="portrait"
            class="avatar"
            :media="portrait"
            :alt="site.site.name"
            ratio="1:1"
            sizes="64px"
            priority
          />
          <span v-else class="avatar" aria-hidden="true">{{ initial }}</span>
          <h2 class="name">{{ site.site.name }}</h2>
          <p class="mono owner">{{ site.site.owner }}</p>
          <p class="role">{{ site.site.description }}</p>
        </div>

        <div v-if="site.now" class="side-block">
          <span class="mono label">当前</span>
          <p class="now-status">{{ site.now.status }}</p>
          <p class="now-main">{{ site.now.main }}</p>
          <span class="mono updated">UPDATED {{ formatDate(site.now.updatedAt) }}</span>
        </div>

        <div v-if="site.contact.length" class="side-block">
          <span class="mono label">联系</span>
          <ul class="contact-list">
            <li v-for="item in site.contact" :key="item.href">
              <a
                :href="item.href"
                :target="linkTarget(item.href)"
                :rel="linkRel(item.href)"
              >
                <span class="contact-label">{{ item.label }}</span>
                <span class="contact-value">{{ item.value }}</span>
              </a>
            </li>
          </ul>
        </div>
      </aside>

      <div class="main">
        <StoryRenderer v-if="site.story?.length" class="about-story" :blocks="site.story" />
        <section v-else-if="aboutHtml" class="prose about-prose" v-html="aboutHtml"></section>

        <section v-if="site.timeline.length" class="block">
          <SectionHead title="时间线" note="TIMELINE" />
          <ol class="timeline">
            <li
              v-for="item in site.timeline"
              :key="`${item.date}-${item.title}`"
              class="timeline-item"
            >
              <span class="mono tl-date">{{ item.date }}</span>
              <div class="tl-body">
                <h3 class="tl-title">{{ item.title }}</h3>
                <p v-if="item.description" class="tl-desc">{{ item.description }}</p>
              </div>
              <span v-if="item.type" class="mono tl-type">{{ item.type }}</span>
            </li>
          </ol>
        </section>

        <section v-if="site.stack.length" class="block">
          <SectionHead title="技术栈" note="STACK" />
          <div class="stack-grid">
            <div v-for="group in site.stack" :key="group.group" class="stack-row">
              <span class="mono group">{{ group.group }}</span>
              <ul class="tag-list">
                <li v-for="item in group.items" :key="item" class="tag">{{ item }}</li>
              </ul>
            </div>
          </div>
        </section>

        <section v-if="site.contact.length" class="block contact-block">
          <SectionHead title="联系方式" note="CONTACT" />
          <div class="contact-grid">
            <a
              v-for="item in site.contact"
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
        </section>
      </div>
    </div>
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

.about-grid {
  display: grid;
  grid-template-columns: 280px minmax(0, 1fr);
  gap: clamp(32px, 5vw, 64px);
  align-items: start;
  padding-bottom: clamp(64px, 9vw, 112px);
}

.side {
  position: sticky;
  top: calc(var(--header-h) + 24px);
  display: flex;
  flex-direction: column;
  gap: 28px;
  padding: 24px;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface);
}

.avatar {
  display: grid;
  place-items: center;
  width: 64px;
  height: 64px;
  border-radius: 50%;
  background: linear-gradient(135deg, rgba(142, 162, 255, 0.28), rgba(242, 196, 109, 0.18));
  border: 1px solid var(--line-strong);
  font-family: var(--font-display);
  font-size: 26px;
  font-weight: 700;
}

.name {
  margin-top: 16px;
  font-size: 22px;
}

.owner {
  margin-top: 4px;
  font-size: 10px;
}

.role {
  margin-top: 12px;
  color: var(--ink-2);
  font-size: 13px;
  line-height: 1.7;
}

.side-block {
  padding-top: 22px;
  border-top: 1px solid var(--line);
}

.side-block .label {
  display: block;
  margin-bottom: 10px;
  font-size: 10px;
}

.now-status {
  font-family: var(--font-display);
  font-size: 17px;
  font-weight: 700;
}

.now-main {
  margin-top: 6px;
  color: var(--ink-2);
  font-size: 13px;
  line-height: 1.7;
}

.updated {
  display: block;
  margin-top: 12px;
  font-size: 10px;
}

.contact-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.contact-list a {
  display: flex;
  flex-direction: column;
  gap: 1px;
  color: var(--ink-2);
  font-size: 13px;
  transition: color 160ms ease;
}

.contact-list a:hover {
  color: var(--ink);
}

.contact-label {
  font-size: 11px;
  color: var(--ink-3);
}

.contact-value {
  overflow-wrap: anywhere;
}

.main {
  min-width: 0;
}

.about-prose :deep(h2:first-child) {
  margin-top: 0;
}

.about-story {
  margin-bottom: clamp(32px, 4vw, 48px);
}

.block {
  margin-top: clamp(40px, 5vw, 64px);
}

.timeline {
  display: flex;
  flex-direction: column;
}

.timeline-item {
  display: grid;
  grid-template-columns: 96px minmax(0, 1fr) auto;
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

.tl-type {
  padding-top: 3px;
  font-size: 10px;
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

.contact-block {
  display: none;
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

.skeleton-gap {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.inline-link {
  color: inherit;
  font-size: 12px;
  text-decoration: underline;
  text-underline-offset: 3px;
}

@media (max-width: 1023px) {
  .about-grid {
    grid-template-columns: 1fr;
  }

  .side {
    position: static;
  }

  .contact-block {
    display: block;
  }
}

@media (max-width: 640px) {
  .timeline-item,
  .stack-row {
    grid-template-columns: 1fr;
    gap: 6px;
  }

  .tl-type {
    padding-top: 0;
  }

  .contact-grid {
    grid-template-columns: 1fr;
  }
}
</style>
