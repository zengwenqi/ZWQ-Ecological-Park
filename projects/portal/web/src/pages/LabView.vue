<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { motion } from 'motion-v';
import { apiGet } from '@/api/client';
import type { Project, ProjectsPage } from '@/api/types';
import { loadSite, siteState } from '@/stores/site';
import SkeletonBlock from '@/components/SkeletonBlock.vue';
import { applySeo } from '@/utils/seo';

const projects = ref<Project[]>([]);
const groups = computed(() => siteState.data?.stack ?? []);
const loading = computed(() => siteState.loading && !siteState.data);

const usage = computed(() => {
  const counts = new Map<string, number>();
  for (const project of projects.value) {
    for (const tech of project.stack) {
      counts.set(tech, (counts.get(tech) ?? 0) + 1);
    }
  }
  const rows = [...counts.entries()].sort((a, b) => b[1] - a[1]).slice(0, 12);
  const max = rows[0]?.[1] ?? 1;
  return rows.map(([name, count]) => ({ name, count, ratio: count / max }));
});

const principles = [
  { k: '01', t: '文件即事实', d: '项目清单、站点叙事、文章索引都以文件与公开接口为准，页面只负责呈现。' },
  { k: '02', t: '身份只做一次', d: '账号与登录收敛到身份中心，其他站点不重复实现注册、密码与令牌。' },
  { k: '03', t: '内容不复制', d: '文章只在博客维护，门户只做索引；宁可降级为快照，也不制造第二份正文。' }
];

const usageListRef = ref<HTMLElement | null>(null);
const usageVisible = ref(false);
let usageObserver: IntersectionObserver | null = null;

watch(
  [usage, loading],
  ([rows, isLoading]) => {
    if (isLoading || !rows.length) {
      return;
    }
    if (!usageListRef.value || typeof IntersectionObserver === 'undefined') {
      usageVisible.value = true;
      return;
    }
    usageObserver?.disconnect();
    usageObserver = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) {
          usageVisible.value = true;
          usageObserver?.disconnect();
          usageObserver = null;
        }
      },
      { threshold: 0.3 }
    );
    usageObserver.observe(usageListRef.value);
  },
  { flush: 'post' }
);

onBeforeUnmount(() => {
  usageObserver?.disconnect();
});

onMounted(async () => {
  applySeo('实验室 · AgentHub', '技术栈、工具链与这个生态的工作方式。');
  void loadSite();
  try {
    const page = await apiGet<ProjectsPage>('/projects?includeInfra=true');
    projects.value = page.items;
  } catch {
    projects.value = [];
  }
});
</script>

<template>
  <div class="lab">
    <div class="container">
      <header class="page-head">
        <p class="mono eyebrow">LAB / USES</p>
        <h1>工具是<em>手的延伸</em></h1>
        <p class="lede">
          这里不是简历里的技能列表，而是实际跑在这些项目里的东西。选型偏好很朴素：
          能被一个人维护、出问题能定位、换掉时不用重写整个系统。
        </p>
      </header>

      <div v-if="loading" class="loading">
        <SkeletonBlock width="100%" height="150px" radius="var(--radius-lg)" />
        <SkeletonBlock width="100%" height="120px" radius="var(--radius-md)" />
      </div>

      <template v-else>
        <section class="block">
          <header class="block-head">
            <h2>技术栈</h2>
            <span class="mono muted">{{ groups.length }} 组</span>
          </header>
          <div class="stack-grid">
            <motion.article
              v-for="(group, index) in groups"
              :key="group.group"
              class="stack-card"
              :initial="{ opacity: 0, y: 16 }"
              :while-in-view="{ opacity: 1, y: 0 }"
              :in-view-options="{ once: true, amount: 0.3 }"
              :transition="{ delay: Math.min(index, 5) * 0.06, duration: 0.45, ease: [0.22, 1, 0.36, 1] }"
            >
              <p class="mono group-name">{{ group.group }}</p>
              <ul class="tag-list">
                <li v-for="item in group.items" :key="item" class="tag">{{ item }}</li>
              </ul>
            </motion.article>
          </div>
        </section>

        <section v-if="usage.length" class="block">
          <header class="block-head">
            <h2>项目里的工具</h2>
            <span class="mono muted">按出现次数</span>
          </header>
          <ul ref="usageListRef" class="usage-list" :class="{ 'is-visible': usageVisible }">
            <li v-for="(row, index) in usage" :key="row.name" class="usage-row">
              <span class="usage-name">{{ row.name }}</span>
              <span class="usage-track" aria-hidden="true">
                <span
                  class="usage-bar"
                  :style="{ '--fill': row.ratio, transitionDelay: `${index * 60}ms` }"
                ></span>
              </span>
              <span class="mono usage-count">{{ row.count }}</span>
            </li>
          </ul>
        </section>

        <section class="block">
          <header class="block-head">
            <h2>工作方式</h2>
            <span class="mono muted">三条底线</span>
          </header>
          <div class="principles">
            <article v-for="item in principles" :key="item.k" class="principle">
              <span class="mono key">{{ item.k }}</span>
              <h3>{{ item.t }}</h3>
              <p>{{ item.d }}</p>
            </article>
          </div>
        </section>

        <section class="cta-band">
          <div>
            <p class="mono eyebrow">NEXT</p>
            <h2>想直接看它们怎么连起来？</h2>
          </div>
          <div class="cta-actions">
            <RouterLink to="/ecosystem" class="btn btn-primary">生态关系图</RouterLink>
            <RouterLink to="/now" class="btn btn-ghost">最近在做什么</RouterLink>
          </div>
        </section>
      </template>
    </div>
  </div>
</template>

<style scoped>
.lab {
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
  font-size: var(--fs-display);
  letter-spacing: -0.04em;
}

h1 em {
  font-family: var(--font-serif);
  font-style: italic;
  font-weight: 400;
  color: var(--focus);
}

.lede {
  max-width: 64ch;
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

.block {
  margin-top: clamp(36px, 4vw, 56px);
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

.stack-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.stack-card {
  padding: 20px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
  transition: border-color 180ms ease, background 180ms ease;
}

.stack-card:hover {
  border-color: var(--line-strong);
  background: var(--bg-elevated);
}

.group-name {
  margin-bottom: 14px;
  color: var(--ink-3);
  font-size: 10px;
}

.usage-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 20px 22px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.usage-row {
  display: grid;
  grid-template-columns: 110px minmax(0, 1fr) 28px;
  align-items: center;
  gap: 14px;
}

.usage-name {
  font-size: 12px;
  color: var(--ink-2);
}

.usage-track {
  height: 4px;
  border-radius: var(--radius-full);
  background: var(--surface-2);
  overflow: hidden;
}

.usage-bar {
  display: block;
  width: 100%;
  height: 100%;
  transform: scaleX(0);
  transform-origin: 0 50%;
  border-radius: inherit;
  background: linear-gradient(90deg, rgba(142, 162, 255, 0.9), rgba(201, 194, 255, 0.65));
  transition: transform 700ms cubic-bezier(0.22, 1, 0.36, 1);
}

.usage-list.is-visible .usage-bar {
  transform: scaleX(var(--fill, 0));
}

@media (prefers-reduced-motion: reduce) {
  .usage-bar {
    transition: none;
  }
}

.usage-count {
  font-size: 10px;
  color: var(--ink-3);
  text-align: right;
}

.principles {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.principle {
  padding: 22px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.key {
  color: var(--ink-3);
  font-size: 10px;
}

.principle h3 {
  margin-top: 10px;
  font-size: 16px;
}

.principle p {
  margin-top: 8px;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.75;
}

.cta-band {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  margin-top: clamp(40px, 5vw, 64px);
  padding: 26px 28px;
  border: 1px solid rgba(142, 162, 255, 0.28);
  border-radius: var(--radius-lg);
  background:
    radial-gradient(400px 180px at 8% 0%, rgba(142, 162, 255, 0.14), transparent 70%),
    var(--surface);
}

.cta-band h2 {
  margin-top: 8px;
  font-size: var(--fs-h3);
}

.cta-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
}

@media (max-width: 900px) {
  .stack-grid,
  .principles {
    grid-template-columns: 1fr 1fr;
  }
}

@media (max-width: 620px) {
  .stack-grid,
  .principles {
    grid-template-columns: 1fr;
  }

  .usage-row {
    grid-template-columns: 84px minmax(0, 1fr) 24px;
    gap: 10px;
  }
}
</style>
