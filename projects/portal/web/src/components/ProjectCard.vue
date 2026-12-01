<script setup lang="ts">
import { computed } from 'vue';
import { motion } from 'motion-v';
import type { Project } from '@/api/types';
import PortalImage from '@/components/PortalImage.vue';
import StatusPill from '@/components/StatusPill.vue';
import { vSpotlight } from '@/directives/spotlight';

const props = defineProps<{ project: Project }>();

const cardStyle = computed(() => ({ '--accent': props.project.accent }));
const external = computed(() => /^https?:\/\//i.test(props.project.url));
</script>

<template>
  <motion.article
    class="project-card"
    :style="cardStyle"
    :while-hover="{ y: -6, scale: 1.015 }"
    :while-press="{ scale: 0.975 }"
    :transition="{ type: 'spring', stiffness: 260, damping: 17, mass: 0.7 }"
    v-spotlight
  >
    <RouterLink
      :to="`/projects/${project.id}`"
      class="card-link"
      :aria-label="`查看 ${project.name} 详情`"
    ></RouterLink>

    <span class="glow" aria-hidden="true"></span>

    <div v-if="project.cover" class="cover">
      <PortalImage
        :media="project.cover"
        :alt="`${project.name} 封面`"
        sizes="(max-width: 900px) 100vw, 360px"
      />
    </div>

    <header class="head">
      <h3 class="name">{{ project.name }}</h3>
      <StatusPill :status="project.status" />
    </header>

    <p class="tagline">{{ project.tagline }}</p>

    <ul v-if="project.stack.length" class="tag-list stack" aria-label="技术栈">
      <li v-for="tech in project.stack" :key="tech" class="tag">{{ tech }}</li>
    </ul>

    <footer class="foot">
      <span class="mono year">{{ project.year }}</span>
      <span class="links">
        <a
          v-if="project.repo"
          :href="project.repo"
          class="repo"
          target="_blank"
          rel="noopener noreferrer"
        >
          源码
        </a>
        <a
          v-if="project.url"
          :href="project.url"
          class="enter"
          :target="external ? '_blank' : undefined"
          :rel="external ? 'noopener noreferrer' : undefined"
          :aria-label="`进入 ${project.name}`"
        >
          进入
          <span aria-hidden="true">→</span>
        </a>
      </span>
    </footer>
  </motion.article>
</template>

<style scoped>
.project-card {
  position: relative;
  display: flex;
  flex-direction: column;
  min-height: 196px;
  padding: 20px;
  overflow: hidden;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  transition: border-color 200ms ease, background 200ms ease, box-shadow 220ms ease;
}

.project-card::before {
  content: '';
  position: absolute;
  inset: 0 0 auto;
  height: 2px;
  background: var(--accent);
  opacity: 0.9;
}

.project-card:hover {
  border-color: color-mix(in srgb, var(--accent) 42%, transparent);
  background: var(--bg-elevated);
  box-shadow: var(--shadow-card);
}

.card-link {
  position: absolute;
  inset: 0;
  z-index: 1;
  border-radius: inherit;
}

.glow {
  position: absolute;
  inset: 0;
  border-radius: inherit;
  background: radial-gradient(
    240px circle at var(--mx, 50%) var(--my, 50%),
    color-mix(in srgb, var(--accent) 18%, transparent),
    transparent 68%
  );
  opacity: 0;
  transition: opacity 240ms ease;
  pointer-events: none;
}

.project-card[data-spot='on'] .glow {
  opacity: 1;
}

.head,
.tagline,
.stack,
.foot,
.cover {
  position: relative;
  z-index: 2;
  pointer-events: none;
}

.cover {
  margin: -20px -20px 16px;
  overflow: hidden;
  aspect-ratio: 16 / 9;
  background: var(--surface-2);
}

.cover :deep(.portal-image),
.cover :deep(img) {
  width: 100%;
  height: 100%;
}

.cover :deep(img) {
  object-fit: cover;
  transition: transform 520ms var(--ease-out);
}

.project-card:hover .cover :deep(img) {
  transform: scale(1.04);
}

.links {
  pointer-events: auto;
}

.head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.name {
  font-size: var(--fs-h3);
  letter-spacing: -0.01em;
  transition: color 200ms ease;
}

.project-card:hover .name {
  color: color-mix(in srgb, var(--accent) 45%, var(--ink));
}

.tagline {
  margin-top: 10px;
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.6;
}

.stack {
  margin-top: 16px;
}

.foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: auto;
  padding-top: 18px;
}

.year {
  color: var(--ink-3);
}

.links {
  display: inline-flex;
  align-items: center;
  gap: 16px;
}

.repo {
  color: var(--ink-3);
  font-size: 12px;
  transition: color 160ms ease;
}

.repo:hover {
  color: var(--ink);
}

.enter {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--ink);
  font-size: 13px;
  font-weight: 700;
}

.enter span {
  transition: transform 160ms ease;
}

.project-card:hover .enter span,
.enter:hover span {
  transform: translateX(3px);
}

@media (prefers-reduced-motion: reduce) {
  .glow {
    display: none;
  }
}
</style>
