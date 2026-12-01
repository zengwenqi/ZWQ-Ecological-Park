<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { apiGet } from '@/api/client';
import type { Project, ProjectsPage } from '@/api/types';
import { linksState } from '@/stores/links';
import StatusPill from '@/components/StatusPill.vue';
import { applySeo } from '@/utils/seo';
import { clamp } from '@/utils/motion';

interface EcoNode {
  id: string;
  index: string;
  name: string;
  role: string;
  caption: string;
  status: string;
  accent: string;
  href: string;
  external: boolean;
  provides: string[];
  needs: string[];
  x: number;
  y: number;
}

interface EcoLink {
  from: string;
  to: string;
  label: string;
  note: string;
  bend: number;
}

/** 初始布局，重置时回到这里 */
function defaultLayout(): Record<string, { x: number; y: number }> {
  return {
    portal: { x: 50, y: 50 },
    blog: { x: 18, y: 20 },
    agent: { x: 82, y: 20 },
    sso: { x: 50, y: 84 }
  };
}

const initialPositions = defaultLayout();
const positions = reactive(defaultLayout());

const projects = ref<Project[]>([]);
const selected = ref('portal');
const hovered = ref<string | null>(null);
const hoveredLink = ref<string | null>(null);
const dragging = ref<string | null>(null);
const resetting = ref(false);
const mapRef = ref<HTMLElement | null>(null);

const activeId = computed(() => hovered.value ?? selected.value);

const layoutDirty = computed(() =>
  Object.keys(initialPositions).some((id) => {
    const current = positions[id];
    const origin = initialPositions[id];
    if (!current || !origin) {
      return false;
    }
    return Math.abs(current.x - origin.x) > 0.3 || Math.abs(current.y - origin.y) > 0.3;
  })
);

function metaOf(id: string, fallbackName: string, fallbackAccent: string) {
  const item = projects.value.find((project) => project.id === id);
  return {
    name: item?.name ?? fallbackName,
    status: item?.status ?? 'active',
    accent: item?.accent ?? fallbackAccent
  };
}

const nodes = computed<EcoNode[]>(() => {
  const blog = metaOf('blog', '小站博客', '#7fd6c1');
  const agent = metaOf('agent', 'Agent 工作台', '#8ea2ff');
  return [
    {
      id: 'portal',
      index: '00',
      name: '生态门户',
      role: '陈列 · 指路',
      caption: '你正在这里。门户不生产内容，只做聚合与入口。',
      status: 'active',
      accent: '#c9c2ff',
      href: '/',
      external: false,
      provides: ['项目陈列', '文章聚合', '统一入口'],
      needs: ['公开文章索引', 'SSO 会话校验'],
      ...positions.portal
    },
    {
      id: 'blog',
      index: '01',
      name: blog.name,
      role: '内容源',
      caption: '技术与生活记录的唯一维护地，门户文章区由它供给。',
      status: blog.status,
      accent: blog.accent,
      href: '/projects/blog',
      external: false,
      provides: ['文章正文', '公开索引与快照', 'RSS'],
      needs: ['SSO 会话'],
      ...positions.blog
    },
    {
      id: 'agent',
      index: '02',
      name: agent.name,
      role: '生产工具',
      caption: '对话、知识库与任务编排都发生在这里。',
      status: agent.status,
      accent: agent.accent,
      href: '/projects/agent',
      external: false,
      provides: ['对话与知识库', '任务编排', '工具调用'],
      needs: ['SSO 会话'],
      ...positions.agent
    },
    {
      id: 'sso',
      index: '03',
      name: '统一身份',
      role: '账号 · 会话',
      caption: '一次登录，所有入口共用同一套账号与会话。',
      status: 'active',
      accent: '#f2c46d',
      // 未配置公网地址时退回站内项目页，不跳访客本机的 localhost
      href: linksState.data.ssoUrl || '/projects/sso',
      external: Boolean(linksState.data.ssoUrl),
      provides: ['单点登录', '用户资料', '会话签发'],
      needs: [],
      ...positions.sso
    }
  ];
});

const links: EcoLink[] = [
  {
    from: 'blog',
    to: 'portal',
    label: '文章索引',
    note: '门户读取博客公开索引，失败时退回快照，不出现白屏。',
    bend: 8
  },
  {
    from: 'portal',
    to: 'blog',
    label: '阅读入口',
    note: '门户只陈列最新文章，点击回到博客原文阅读。',
    bend: 8
  },
  {
    from: 'portal',
    to: 'agent',
    label: '入口跳转',
    note: '从门户的项目卡片进入工作台，不重复实现对话能力。',
    bend: 8
  },
  {
    from: 'sso',
    to: 'portal',
    label: '会话校验',
    note: '门户只保留最小登录态，不保存 access token。',
    bend: 10
  },
  {
    from: 'sso',
    to: 'agent',
    label: '单点登录',
    note: '一次登录，工作台直接复用同一份会话。',
    bend: 6
  },
  {
    from: 'sso',
    to: 'blog',
    label: '单点登录',
    note: '评论与后台共用同一个账号。',
    bend: 6
  }
];

const activeNode = computed<EcoNode>(
  () => nodes.value.find((node) => node.id === activeId.value) ?? nodes.value[0]!
);

const activeLinks = computed(() =>
  links.filter((link) => link.from === activeId.value || link.to === activeId.value)
);

function nodeById(id: string): EcoNode {
  return nodes.value.find((node) => node.id === id) ?? nodes.value[0]!;
}

function partnerOf(link: EcoLink): EcoNode {
  return nodeById(link.from === activeId.value ? link.to : link.from);
}

function linkCount(id: string): number {
  return links.filter((link) => link.from === id || link.to === id).length;
}

function linkKey(link: EcoLink): string {
  return `${link.from}-${link.to}`;
}

function edgeActive(link: EcoLink): boolean {
  return (
    hoveredLink.value === linkKey(link) ||
    link.from === activeId.value ||
    link.to === activeId.value
  );
}

interface DragState {
  id: string;
  startX: number;
  startY: number;
  originX: number;
  originY: number;
  halfW: number;
  halfH: number;
  moved: boolean;
}

let dragState: DragState | null = null;
/** 拖拽结束后浏览器仍会派发 click，用这个标记吞掉那次选中 */
let suppressClick = false;

function canDrag(): boolean {
  return !window.matchMedia('(max-width: 720px)').matches;
}

function startDrag(event: PointerEvent, node: EcoNode): void {
  if (event.button !== 0 || dragging.value !== null || !canDrag()) {
    return;
  }
  const map = mapRef.value;
  const current = positions[node.id];
  if (!map || !current) {
    return;
  }
  const rect = map.getBoundingClientRect();
  if (!rect.width || !rect.height) {
    return;
  }

  const element = event.currentTarget as HTMLElement;
  event.preventDefault();
  element.focus();
  element.setPointerCapture(event.pointerId);

  dragState = {
    id: node.id,
    startX: event.clientX,
    startY: event.clientY,
    originX: current.x,
    originY: current.y,
    halfW: (element.offsetWidth / 2 / rect.width) * 100,
    halfH: (element.offsetHeight / 2 / rect.height) * 100,
    moved: false
  };
  dragging.value = node.id;
  hovered.value = node.id;
  selected.value = node.id;
}

function onDrag(event: PointerEvent): void {
  const map = mapRef.value;
  const target = dragState ? positions[dragState.id] : null;
  if (!dragState || !map || !target) {
    return;
  }
  const rect = map.getBoundingClientRect();
  if (!rect.width || !rect.height) {
    return;
  }

  if (
    Math.abs(event.clientX - dragState.startX) + Math.abs(event.clientY - dragState.startY) >
    4
  ) {
    dragState.moved = true;
  }

  const dx = ((event.clientX - dragState.startX) / rect.width) * 100;
  const dy = ((event.clientY - dragState.startY) / rect.height) * 100;

  target.x = clamp(dragState.originX + dx, dragState.halfW, 100 - dragState.halfW);
  target.y = clamp(dragState.originY + dy, dragState.halfH, 100 - dragState.halfH);
}

function endDrag(event: PointerEvent): void {
  if (!dragState) {
    return;
  }
  const element = event.currentTarget as HTMLElement;
  if (element.hasPointerCapture(event.pointerId)) {
    element.releasePointerCapture(event.pointerId);
  }
  suppressClick = dragState.moved;
  dragState = null;
  dragging.value = null;
  if (suppressClick) {
    window.setTimeout(() => {
      suppressClick = false;
    }, 0);
  }
}

function onNodeClick(node: EcoNode): void {
  if (suppressClick) {
    return;
  }
  selected.value = node.id;
}

/** 键盘微调：方向键移动，Shift 加速，让拖拽之外的路径也可用 */
function onNodeKey(event: KeyboardEvent, node: EcoNode): void {
  const step = event.shiftKey ? 4 : 1.5;
  const target = positions[node.id];
  if (!target) {
    return;
  }
  if (event.key === 'ArrowLeft') {
    target.x = clamp(target.x - step, 6, 94);
  } else if (event.key === 'ArrowRight') {
    target.x = clamp(target.x + step, 6, 94);
  } else if (event.key === 'ArrowUp') {
    target.y = clamp(target.y - step, 6, 94);
  } else if (event.key === 'ArrowDown') {
    target.y = clamp(target.y + step, 6, 94);
  } else {
    return;
  }
  event.preventDefault();
  selected.value = node.id;
}

function resetLayout(): void {
  Object.assign(positions, defaultLayout());
  selected.value = 'portal';
  resetting.value = true;
  window.setTimeout(() => {
    resetting.value = false;
  }, 460);
}

function curveOf(link: EcoLink) {
  const a = positions[link.from]!;
  const b = positions[link.to]!;
  const dx = b.x - a.x;
  const dy = b.y - a.y;
  const len = Math.hypot(dx, dy) || 1;
  return {
    a,
    b,
    cx: (a.x + b.x) / 2 - (dy / len) * link.bend,
    cy: (a.y + b.y) / 2 + (dx / len) * link.bend
  };
}

function pathOf(link: EcoLink): string {
  const { a, b, cx, cy } = curveOf(link);
  return `M ${a.x} ${a.y} Q ${cx} ${cy} ${b.x} ${b.y}`;
}

function labelStyle(link: EcoLink): Record<string, string> {
  const { a, b, cx, cy } = curveOf(link);
  return {
    left: `${(a.x + 2 * cx + b.x) / 4}%`,
    top: `${(a.y + 2 * cy + b.y) / 4}%`
  };
}

function dimmed(id: string): boolean {
  return hovered.value !== null && hovered.value !== id;
}

onMounted(async () => {
  applySeo('生态关系图 · AgentHub', '门户、Agent 工作台、博客与统一身份如何彼此连接。');
  try {
    const page = await apiGet<ProjectsPage>('/projects?includeInfra=true');
    projects.value = page.items;
  } catch {
    // 关系图不依赖接口，失败时使用默认节点文案
  }
});
</script>

<template>
  <div class="ecosystem">
    <div class="container">
      <header class="page-head">
        <p class="mono eyebrow">ECOSYSTEM / MAP</p>
        <h1>四个入口，<em>一条路径</em></h1>
        <p class="lede">
          门户不生产内容，只负责陈列与指路。身份中心解决“你是谁”，博客提供“在写什么”，
          Agent 承担“在做什么”，而它们最终都从这里抵达。
        </p>
      </header>

      <div class="stage">
        <div class="map-col">
          <div class="map-bar">
            <span class="mono">04 NODES · 06 LINKS</span>
            <div class="map-tools">
              <span class="map-hint">拖拽节点调整布局 · 点击查看连接</span>
              <button
                type="button"
                class="reset-btn"
                :disabled="!layoutDirty"
                @click="resetLayout"
              >
                重置布局
              </button>
            </div>
          </div>

          <div
            ref="mapRef"
            class="map"
            :class="{ 'is-resetting': resetting }"
            @mouseleave="hovered = null"
          >
            <svg class="wires" viewBox="0 0 100 100" preserveAspectRatio="none" aria-hidden="true">
              <path
                v-for="link in links"
                :key="`wire-${link.from}-${link.to}`"
                :d="pathOf(link)"
                class="wire"
                :class="{ on: edgeActive(link) }"
                vector-effect="non-scaling-stroke"
              />
              <path
                v-for="link in links"
                :key="`signal-${link.from}-${link.to}`"
                :d="pathOf(link)"
                class="signal"
                :class="{ on: edgeActive(link) }"
                pathLength="100"
                vector-effect="non-scaling-stroke"
              />
              <path
                v-for="link in links"
                :key="`hit-${link.from}-${link.to}`"
                :d="pathOf(link)"
                class="wire-hit"
                vector-effect="non-scaling-stroke"
                @pointerenter="hoveredLink = linkKey(link)"
                @pointerleave="hoveredLink = null"
              />
            </svg>

            <span
              v-for="link in links"
              :key="`label-${link.from}-${link.to}`"
              class="edge-label"
              :class="{ on: edgeActive(link) }"
              :style="labelStyle(link)"
            >
              {{ link.label }}
            </span>

            <button
              v-for="node in nodes"
              :key="node.id"
              type="button"
              class="node"
              :class="{
                'is-portal': node.id === 'portal',
                'is-active': node.id === activeId,
                'is-dim': dimmed(node.id),
                'is-dragging': node.id === dragging
              }"
              :style="{ '--accent': node.accent, left: `${node.x}%`, top: `${node.y}%` }"
              :aria-pressed="selected === node.id"
              aria-roledescription="可拖拽节点，方向键可微调位置"
              @mouseenter="hovered = node.id"
              @focus="selected = node.id"
              @click="onNodeClick(node)"
              @keydown="onNodeKey($event, node)"
              @pointerdown="startDrag($event, node)"
              @pointermove="onDrag"
              @pointerup="endDrag"
              @pointercancel="endDrag"
            >
              <span class="node-top">
                <span class="mono node-index">{{ node.index }}</span>
                <span class="node-meta">
                  <span class="mono node-links">{{ linkCount(node.id) }} LINKS</span>
                  <span class="node-grip" aria-hidden="true"></span>
                </span>
              </span>
              <strong class="node-name">{{ node.name }}</strong>
              <span class="mono node-role">{{ node.role }}</span>
              <span class="node-caption">{{ node.caption }}</span>
              <StatusPill :status="node.status" />
            </button>
          </div>
        </div>

        <aside class="detail" aria-live="polite">
          <p class="mono detail-eyebrow">{{ activeNode.index }} · {{ activeNode.role }}</p>

          <div class="detail-title">
            <h2>{{ activeNode.name }}</h2>
            <StatusPill :status="activeNode.status" />
          </div>

          <p class="detail-caption">{{ activeNode.caption }}</p>

          <div class="detail-block">
            <h3 class="mono">提供</h3>
            <ul class="chips">
              <li v-for="item in activeNode.provides" :key="item">{{ item }}</li>
            </ul>
          </div>

          <div class="detail-block">
            <h3 class="mono">依赖</h3>
            <ul v-if="activeNode.needs.length" class="chips">
              <li v-for="item in activeNode.needs" :key="item">{{ item }}</li>
            </ul>
            <p v-else class="detail-empty">无，其它节点都依赖它。</p>
          </div>

          <div class="detail-block">
            <h3 class="mono">连接 · {{ activeLinks.length }}</h3>
            <ul class="conn-list">
              <li v-for="link in activeLinks" :key="`${link.from}-${link.to}`">
                <button type="button" class="conn" @click="selected = partnerOf(link).id">
                  <span class="conn-name">{{ partnerOf(link).name }}</span>
                  <span class="mono conn-label">{{ link.label }}</span>
                </button>
                <p class="conn-note">{{ link.note }}</p>
              </li>
            </ul>
          </div>

          <a
            v-if="activeNode.external"
            :href="activeNode.href"
            class="btn btn-primary detail-cta"
            target="_blank"
            rel="noopener noreferrer"
          >
            打开 {{ activeNode.name }}
            <span aria-hidden="true">→</span>
          </a>
          <RouterLink v-else :to="activeNode.href" class="btn btn-primary detail-cta">
            进入 {{ activeNode.name }}
            <span aria-hidden="true">→</span>
          </RouterLink>
        </aside>
      </div>

      <div class="legend">
        <article
          v-for="item in [
            {
              k: '01',
              t: '身份先行',
              d: '四个站点共用 SSO 会话。门户只保留最小登录态，不保存 access token。'
            },
            {
              k: '02',
              t: '内容不复制',
              d: '文章只在博客维护，门户请求公开索引，失败时退回快照，不出现白屏。'
            },
            {
              k: '03',
              t: '入口可达',
              d: '每个项目卡片都能进入详情，再通往真实应用；关系图负责解释它们为什么在一起。'
            }
          ]"
          :key="item.k"
          class="legend-item"
        >
          <span class="mono legend-key">{{ item.k }}</span>
          <h2>{{ item.t }}</h2>
          <p>{{ item.d }}</p>
        </article>
      </div>
    </div>
  </div>
</template>

<style scoped>
.ecosystem {
  padding-block: clamp(36px, 5vw, 64px) clamp(56px, 7vw, 96px);
}

.page-head {
  max-width: 760px;
  margin-bottom: clamp(32px, 4vw, 52px);
}

.eyebrow {
  color: var(--ink-3);
  margin-bottom: 16px;
}

h1 {
  font-size: var(--fs-display);
  letter-spacing: -0.035em;
}

h1 em {
  font-family: var(--font-serif);
  font-style: italic;
  color: var(--focus);
}

.lede {
  max-width: 62ch;
  margin-top: 18px;
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.85;
}

.stage {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 20px;
  align-items: start;
}

.map-col {
  min-width: 0;
}

.map-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
  color: var(--ink-3);
  font-size: 10px;
}

.map-hint {
  color: var(--ink-3);
  font-size: 11px;
}

.map-tools {
  display: inline-flex;
  align-items: center;
  gap: 10px;
}

.reset-btn {
  padding: 3px 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-size: 11px;
  transition: color 180ms ease, border-color 180ms ease, background 180ms ease,
    transform 320ms var(--ease-pop);
}

.reset-btn:hover:not(:disabled) {
  border-color: var(--line-strong);
  background: var(--hover);
  color: var(--ink);
  transform: translateY(-1px);
}

.reset-btn:active:not(:disabled) {
  transform: scale(0.96);
}

.reset-btn:disabled {
  opacity: 0.4;
  cursor: default;
}

.map {
  position: relative;
  height: clamp(500px, 50vw, 620px);
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background:
    radial-gradient(
      460px 260px at 50% 50%,
      color-mix(in srgb, var(--accent) 12%, transparent),
      transparent 70%
    ),
    linear-gradient(var(--line) 1px, transparent 1px) 0 0 / 100% 48px,
    linear-gradient(90deg, var(--line) 1px, transparent 1px) 0 0 / 48px 100%,
    var(--bg-elevated);
  overflow: hidden;
}

.wires {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
}

.wire {
  fill: none;
  stroke: color-mix(in srgb, var(--ink) 20%, transparent);
  stroke-width: 1;
  stroke-dasharray: 4 6;
  transition: stroke 220ms ease;
}

.wire.on {
  stroke: color-mix(in srgb, var(--accent, var(--focus)) 68%, transparent);
}

/* 加宽的透明命中区，方便悬停到细连线 */
.wire-hit {
  fill: none;
  stroke: transparent;
  stroke-width: 18;
  pointer-events: stroke;
  cursor: pointer;
}

.signal {
  fill: none;
  stroke: var(--accent, var(--focus));
  stroke-width: 2;
  stroke-linecap: round;
  stroke-dasharray: 9 91;
  opacity: 0;
  transition: opacity 240ms ease;
  animation: signal-run 7s linear infinite;
}

.signal.on {
  opacity: 0.9;
  animation-duration: 2.4s;
}

@keyframes signal-run {
  from {
    stroke-dashoffset: 100;
  }
  to {
    stroke-dashoffset: 0;
  }
}

.edge-label {
  position: absolute;
  transform: translate(-50%, -50%);
  padding: 2px 8px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: color-mix(in srgb, var(--bg) 80%, transparent);
  color: var(--ink-3);
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 0.02em;
  white-space: nowrap;
  opacity: 0;
  pointer-events: none;
  transition: color 200ms ease, border-color 200ms ease, background 200ms ease, opacity 200ms ease;
}

.edge-label.on {
  border-color: var(--line-strong);
  background: var(--bg-elevated);
  color: var(--ink);
  opacity: 1;
}

.node {
  position: absolute;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  width: 198px;
  padding: 14px 16px 16px;
  border: 1px solid color-mix(in srgb, var(--accent) 26%, var(--line));
  border-radius: 14px;
  background: var(--surface);
  box-shadow: var(--shadow-card);
  text-align: left;
  cursor: grab;
  touch-action: none;
  user-select: none;
  transform: translate(-50%, -50%);
  transition: border-color 220ms ease, box-shadow 260ms ease, opacity 220ms ease,
    transform 380ms var(--ease-pop);
}

.node::before {
  content: '';
  position: absolute;
  inset: 0 0 auto;
  height: 2px;
  border-radius: 14px 14px 0 0;
  background: var(--accent);
  opacity: 0.85;
}

.node:hover {
  transform: translate(-50%, -50%) translateY(-4px) scale(1.02);
  border-color: color-mix(in srgb, var(--accent) 52%, transparent);
}

.node:active {
  transform: translate(-50%, -50%) scale(0.985);
}

.node.is-active {
  border-color: color-mix(in srgb, var(--accent) 62%, transparent);
  box-shadow: 0 22px 54px color-mix(in srgb, var(--accent) 16%, transparent);
}

.node.is-dim {
  opacity: 0.42;
}

.node.is-dragging {
  z-index: 4;
  cursor: grabbing;
  transform: translate(-50%, -50%) scale(1.04);
  box-shadow: 0 30px 72px color-mix(in srgb, var(--accent) 26%, transparent);
  transition: box-shadow 200ms ease, border-color 200ms ease;
}

.node.is-active::after {
  content: '';
  position: absolute;
  inset: -5px;
  border: 1px solid color-mix(in srgb, var(--accent) 48%, transparent);
  border-radius: 18px;
  opacity: 0.35;
  pointer-events: none;
  animation: node-ring 2.8s ease-in-out infinite;
}

@keyframes node-ring {
  0%,
  100% {
    opacity: 0.2;
    transform: scale(1);
  }
  50% {
    opacity: 0.6;
    transform: scale(1.012);
  }
}

/* 重置布局时让节点带弹性地滑回原位 */
.map.is-resetting .node {
  transition: left 420ms var(--ease-pop), top 420ms var(--ease-pop),
    border-color 220ms ease, box-shadow 260ms ease, opacity 220ms ease,
    transform 380ms var(--ease-pop);
}

.node.is-portal {
  width: 224px;
  padding: 16px 18px 18px;
  background: color-mix(in srgb, var(--accent) 9%, var(--surface));
  box-shadow: 0 26px 64px color-mix(in srgb, var(--accent) 18%, transparent);
}

.node-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  width: 100%;
  gap: 10px;
}

.node-index,
.node-links {
  color: var(--ink-3);
  font-size: 9px;
}

.node-meta {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.node-links {
  opacity: 0.7;
}

.node-grip {
  width: 10px;
  height: 12px;
  background-image: radial-gradient(circle, var(--ink-3) 1px, transparent 1.1px);
  background-size: 5px 5px;
  opacity: 0.55;
  transition: opacity 180ms ease;
}

.node:hover .node-grip {
  opacity: 0.9;
}

.node-name {
  font-family: var(--font-display);
  font-size: 16px;
  font-weight: 700;
  letter-spacing: -0.01em;
  line-height: 1.3;
}

.node-role {
  color: color-mix(in srgb, var(--accent) 45%, var(--ink));
  font-size: 10px;
}

.node-caption {
  margin-top: 2px;
  color: var(--ink-3);
  font-size: 11px;
  line-height: 1.6;
}

.node .status-pill {
  margin-top: 6px;
}

.detail {
  position: sticky;
  top: calc(var(--header-h) + 20px);
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 20px;
  border: 1px solid var(--line);
  border-radius: var(--radius-lg);
  background: var(--surface);
  box-shadow: var(--shadow-card);
}

.detail-eyebrow {
  color: var(--ink-3);
  font-size: 9px;
}

.detail-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.detail-title h2 {
  font-size: 22px;
  letter-spacing: -0.02em;
}

.detail-caption {
  color: var(--ink-2);
  font-size: var(--fs-small);
  line-height: 1.7;
}

.detail-block {
  padding-top: 14px;
  border-top: 1px solid var(--line);
}

.detail-block h3 {
  margin-bottom: 8px;
  color: var(--ink-3);
  font-size: 9px;
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.chips li {
  padding: 3px 9px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-size: 11px;
}

.detail-empty {
  color: var(--ink-3);
  font-size: 11px;
}

.conn-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.conn {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  padding: 7px 9px;
  border-radius: 8px;
  text-align: left;
  transition: background 160ms ease;
}

.conn:hover {
  background: var(--hover);
}

.conn-name {
  color: var(--ink);
  font-size: 13px;
  font-weight: 700;
}

.conn-label {
  color: var(--ink-3);
  font-size: 9px;
}

.conn-note {
  margin-top: 3px;
  padding-inline: 9px;
  color: var(--ink-3);
  font-size: 11px;
  line-height: 1.6;
}

.detail-cta {
  width: 100%;
  margin-top: 2px;
}

.legend {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 20px;
  margin-top: 24px;
}

.legend-item {
  padding: 20px 22px;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface);
}

.legend-key {
  color: var(--ink-3);
  font-size: 10px;
}

.legend-item h2 {
  margin-top: 8px;
  font-size: 15px;
}

.legend-item p {
  margin-top: 8px;
  color: var(--ink-2);
  font-size: 12px;
  line-height: 1.75;
}

@media (max-width: 1140px) {
  .stage {
    grid-template-columns: 1fr;
  }

  .detail {
    position: static;
  }
}

@media (max-width: 720px) {
  .map {
    height: auto;
    display: flex;
    flex-direction: column;
    gap: 10px;
    padding: 16px;
    background: var(--bg-elevated);
  }

  .wires,
  .edge-label {
    display: none;
  }

  .node,
  .node.is-portal {
    position: relative;
    left: auto !important;
    top: auto !important;
    width: 100%;
    transform: none;
    cursor: pointer;
    touch-action: pan-y;
  }

  .node:hover,
  .node:active,
  .node.is-dragging {
    transform: none;
  }

  .node.is-dim {
    opacity: 1;
  }

  .node-grip {
    display: none;
  }

  .map-tools {
    justify-content: space-between;
    width: 100%;
  }

  .legend {
    grid-template-columns: 1fr;
  }
}

@media (prefers-reduced-motion: reduce) {
  .signal {
    display: none;
  }

  .node.is-active::after {
    animation: none;
  }
}
</style>
