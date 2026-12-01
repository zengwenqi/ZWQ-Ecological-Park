<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import PostCard from '@/components/PostCard.vue';
import Sidebar from '@/components/Sidebar.vue';
import FloatingParticles from '@/components/FloatingParticles.vue';
import MomentHighlights from '@/components/islands/MomentHighlights.vue';
import { collectTags, day, currentArticles, fetchArticles, POSTS_REFRESHED_EVENT, type ArticleSummary } from '@/lib/posts';
import { openSearch } from '@/lib/headerSearch';

const posts = ref<ArticleSummary[]>([]);
const loading = ref(true);

const tags = computed(() => collectTags(posts.value));
const since = computed(() => (posts.value.length ? day(posts.value[posts.value.length - 1].publishedAt ?? posts.value[posts.value.length - 1].createdAt) : ''));
const updatedAt = computed(() => (posts.value.length ? day(posts.value[0].publishedAt ?? posts.value[0].createdAt) : ''));

/** 热榜：按阅读量（点赞量并列参考）排 TOP 5 */
const hot = computed(() =>
  [...posts.value]
    .sort((a, b) => (b.viewCount ?? 0) - (a.viewCount ?? 0) || (b.likeCount ?? 0) - (a.likeCount ?? 0))
    .slice(0, 5)
);

/** 主题专栏：按标签/标题/摘要归类，空专栏也保留版面，方便后续投稿成长 */
interface ColumnDef {
  id: string;
  name: string;
  en: string;
  desc: string;
  keywords: string[];
}

const COLUMNS: ColumnDef[] = [
  { id: 'tech', name: '技术手记', en: 'CODE', desc: '工程实践、调试记录与架构取舍', keywords: ['技术', '前端', '后端', '代码', '架构', '调试', '工程', 'vue', 'java', 'python'] },
  { id: 'life', name: '生活随笔', en: 'LIFE', desc: '日常、通勤与那些细小的经历', keywords: ['生活', '日常', '随笔', '经历', '记录', '碎念'] },
  { id: 'read', name: '读书观影', en: 'READ', desc: '书页、银幕与摘抄下来的句子', keywords: ['读书', '书', '电影', '观影', '摘抄', '影评'] },
  { id: 'food', name: '城市食记', en: 'FOOD', desc: '一人食、街角小店与城市味道', keywords: ['食记', '美食', '探店', '吃', '餐厅', '咖啡'] },
  { id: 'music', name: '音乐心情', en: 'MUSIC', desc: '单曲循环、歌单与听歌时的念头', keywords: ['音乐', '歌单', '歌曲', '听歌'] },
  { id: 'idea', name: '灵感碎片', en: 'IDEA', desc: '短想、吐槽和还没成形的念头', keywords: ['灵感', '想法', '吐槽', '思考', '杂谈'] }
];

const columns = computed(() =>
  COLUMNS.map((col) => {
    const items = posts.value.filter((post) => {
      const hay = `${post.title} ${post.description} ${post.tags.join(' ')}`.toLowerCase();
      return col.keywords.some((kw) => hay.includes(kw.toLowerCase()));
    });
    return { ...col, items };
  })
);

/** 专栏入口优先指向该专栏第一篇文章的标签页 */
function columnLink(items: ArticleSummary[]): string {
  const tag = items.find((item) => item.tags.length)?.tags[0];
  return tag ? `/tags/${encodeURIComponent(tag)}` : '/tags';
}

const titleChars = '相信记录的力量'.split('');
const keyword = ref('');

function submitSearch() {
  // 搜索统一走顶栏搜索浮层：带回车词直接进入智能推荐
  openSearch(keyword.value.trim());
}

/** 后端恢复后种子数据热替换成真实文章 */
function onPostsRefreshed() {
  posts.value = currentArticles();
  loading.value = false;
}

// ---------- 首屏动态：滚动视差 + 轮播短句（鼠标柔光已升级为全站 CursorGlow） ----------
const scrollY = ref(0);
const heroStyle = computed(() => ({
  '--parallax': `${Math.min(scrollY.value * 0.22, 140)}px`
}));
const taglines = [
  '把技术写成故事，把日子过成喜欢的样子',
  '记录每一次心动与灵光乍现',
  '慢慢生活，认真记录，偶尔发光'
];
const tagIndex = ref(0);
let tagTimer: ReturnType<typeof setInterval> | undefined;

function onScroll() {
  scrollY.value = window.scrollY;
}

onMounted(async () => {
  addEventListener(POSTS_REFRESHED_EVENT, onPostsRefreshed);
  posts.value = await fetchArticles();
  loading.value = false;
  addEventListener('scroll', onScroll, { passive: true });
  tagTimer = setInterval(() => {
    tagIndex.value = (tagIndex.value + 1) % taglines.length;
  }, 4200);
});

onBeforeUnmount(() => {
  removeEventListener(POSTS_REFRESHED_EVENT, onPostsRefreshed);
  removeEventListener('scroll', onScroll);
  if (tagTimer) clearInterval(tagTimer);
});
</script>

<template>
  <section class="hero" :style="heroStyle">
    <FloatingParticles :count="22" />
    <div class="hero-inner" :style="{ transform: `translate3d(0, calc(var(--parallax) * 0.32), 0)` }">
      <p class="eyebrow">RECORD · SHARE · LIVE</p>
      <h1 class="hero-title" aria-label="相信记录的力量">
        <span
          v-for="(ch, index) in titleChars"
          :key="index"
          class="ch"
          :style="{ '--i': index }"
          aria-hidden="true"
        >{{ ch }}</span>
      </h1>
      <p class="sub">
        <Transition name="tagline" mode="out-in">
          <span :key="tagIndex">{{ taglines[tagIndex] }}</span>
        </Transition>
      </p>

      <form class="quick" role="search" @submit.prevent="submitSearch">
        <svg class="quick-ico" viewBox="0 0 24 24" width="17" height="17" aria-hidden="true">
          <circle cx="11" cy="11" r="7" fill="none" stroke="currentColor" stroke-width="1.7"></circle>
          <path d="m16.5 16.5 4 4" stroke="currentColor" stroke-width="1.7" stroke-linecap="round"></path>
        </svg>
        <input v-model="keyword" type="search" name="q" placeholder="搜一搜小站里的文字…" aria-label="站内搜索" autocomplete="off" />
        <kbd class="quick-key" aria-hidden="true">↵</kbd>
      </form>
      <div class="hero-links">
        <RouterLink class="wall-link" to="/wall">去留言墙看看 <span aria-hidden="true">↗</span></RouterLink>
        <RouterLink class="moments-link" to="/moments">看看最近动态 <span aria-hidden="true">→</span></RouterLink>
      </div>
    </div>
    <div class="scroll-cue" aria-hidden="true">
      <span class="scroll-cue-text">SCROLL</span>
      <span class="scroll-cue-line"></span>
    </div>
  </section>

  <div class="container layout">
    <main class="main-col">
      <div class="notice" data-reveal>
        <span class="notice-label">NOTE</span>
        <p>这里已经能评论、点赞、搜索，还会慢慢长出打卡和弹幕 —— 随便逛逛吧。</p>
        <RouterLink to="/about">关于本站 <span aria-hidden="true">→</span></RouterLink>
      </div>

      <section id="latest" data-reveal>
        <div class="section-head">
          <h2>最新文章</h2>
          <span class="rule" aria-hidden="true"></span>
          <RouterLink to="/archive">查看全部 <span aria-hidden="true">→</span></RouterLink>
        </div>
        <p v-if="loading" class="hint">正在翻找文章…</p>
        <p v-else-if="!posts.length" class="hint">还没有文章。</p>
        <div v-else class="cards">
          <PostCard
            v-for="(post, index) in posts"
            :key="post.id || post.slug"
            :post="post"
            :featured="index === 0 && posts.length > 2"
          />
        </div>
      </section>

      <section data-reveal>
        <div class="section-head">
          <h2>主题专栏</h2>
          <span class="rule" aria-hidden="true"></span>
          <RouterLink to="/tags">按标签浏览 <span aria-hidden="true">→</span></RouterLink>
        </div>
        <div class="column-grid">
          <article v-for="col in columns" :key="col.id" class="column-card" :class="{ empty: !col.items.length }">
            <p class="col-en">{{ col.en }}</p>
            <h3 class="col-name">{{ col.name }}</h3>
            <p class="col-desc">{{ col.desc }}</p>
            <ul v-if="col.items.length" class="col-list">
              <li v-for="item in col.items.slice(0, 2)" :key="item.id || item.slug">
                <RouterLink :to="`/posts/${item.slug || item.id}`">{{ item.title }}</RouterLink>
              </li>
            </ul>
            <p v-else class="col-empty">专栏筹备中，等你来投稿</p>
            <div class="col-foot">
              <span>{{ col.items.length }} 篇</span>
              <RouterLink v-if="col.items.length" :to="columnLink(col.items)">进入专栏 <span aria-hidden="true">→</span></RouterLink>
              <RouterLink v-else to="/write">去投稿 <span aria-hidden="true">→</span></RouterLink>
            </div>
          </article>
        </div>
      </section>

      <section data-reveal>
        <div class="section-head">
          <h2>生活倒影</h2>
          <span class="rule" aria-hidden="true"></span>
          <RouterLink to="/moments">查看全部 <span aria-hidden="true">→</span></RouterLink>
        </div>
        <div class="moments">
          <MomentHighlights />
        </div>
      </section>
    </main>

    <Sidebar :post-count="posts.length" :tags="tags" :since="since" :updated-at="updatedAt" :recent="posts.slice(0, 2)" :hot="hot" />
  </div>
</template>

<style scoped>
/* ---------- Hero：壁纸满屏，文字干净克制 ---------- */
.hero {
  position: relative;
  /* 减掉 sheet.with-hero 的首屏净偏移，hero 底边正好落在首屏线上，
     下一屏的侧栏卡片不会在首屏露头 */
  height: calc(100vh - var(--hero-reserve, 30px));
  min-height: 500px;
  display: grid;
  place-items: center;
  padding: 0 24px 90px;
  overflow: hidden;
}
.hero-inner {
  position: relative;
  z-index: 2;
  width: 100%;
  text-align: center;
  color: #fff;
  will-change: transform;
}
/* 文字背后加一层极淡暗晕，保证换成浅色壁纸时白字依然清晰 */
.hero-inner::before {
  content: '';
  position: absolute;
  inset: -48px -24px;
  z-index: -1;
  background: radial-gradient(ellipse at center, rgba(0, 0, 0, 0.3), rgba(0, 0, 0, 0) 72%);
  pointer-events: none;
}
.hero-links {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 26px;
  flex-wrap: wrap;
}
.moments-link {
  display: inline-block;
  margin-top: 22px;
  font-family: var(--font-ui);
  font-size: 12px;
  letter-spacing: 2px;
  color: rgba(255, 255, 255, 0.82);
  border-bottom: 1px solid transparent;
  padding-bottom: 3px;
  transition: color 200ms linear, border-color 200ms linear;
}
.moments-link:hover {
  color: #fff;
  border-bottom-color: rgba(255, 255, 255, 0.7);
}
.moments-link span {
  display: inline-block;
  transition: transform 180ms var(--ease-out);
}
.moments-link:hover span {
  transform: translateX(3px);
}
.scroll-cue {
  position: absolute;
  left: 50%;
  bottom: 28px;
  z-index: 2;
  transform: translateX(-50%);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  color: rgba(255, 255, 255, 0.55);
}
.scroll-cue-text {
  font-family: var(--font-mono);
  font-size: 9px;
  letter-spacing: 4px;
}
.scroll-cue-line {
  position: relative;
  width: 1px;
  height: 34px;
  background: rgba(255, 255, 255, 0.22);
  overflow: hidden;
}
.scroll-cue-line::after {
  content: '';
  position: absolute;
  top: -50%;
  left: 0;
  width: 1px;
  height: 50%;
  background: #fff;
  animation: scroll-cue 1.9s var(--ease-out) infinite;
}
@keyframes scroll-cue {
  0% { transform: translateY(0); }
  100% { transform: translateY(300%); }
}
.tagline-enter-active,
.tagline-leave-active {
  transition: opacity 380ms ease, transform 380ms var(--ease-out);
}
.tagline-enter-from {
  opacity: 0;
  transform: translateY(8px);
}
.tagline-leave-to {
  opacity: 0;
  transform: translateY(-8px);
}
.eyebrow {
  margin: 0 0 22px;
  font-family: var(--font-mono);
  font-size: 11px;
  letter-spacing: 5px;
  color: rgba(255, 255, 255, 0.6);
}
.hero-title {
  margin: 0 0 20px;
  font-size: clamp(40px, 7vw, 76px);
  font-weight: 700;
  letter-spacing: 6px;
  color: #fff;
  text-shadow: 0 6px 40px rgba(0, 0, 0, 0.45);
}
.hero-title .ch {
  display: inline-block;
}
.sub {
  margin: 0;
  font-family: var(--font-ui);
  font-size: 15px;
  letter-spacing: 3px;
  color: rgba(255, 255, 255, 0.82);
}
.quick {
  margin: 42px auto 0;
  width: min(480px, 82vw);
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 18px;
  border: 1px solid rgba(255, 255, 255, 0.28);
  border-radius: var(--radius-full);
  background: rgba(255, 255, 255, 0.08);
  backdrop-filter: blur(10px);
  transition: border-color 200ms linear, background 200ms linear;
}
.quick:focus-within {
  border-color: rgba(255, 255, 255, 0.7);
  background: rgba(255, 255, 255, 0.14);
}
.quick-ico {
  color: rgba(255, 255, 255, 0.75);
  flex: 0 0 auto;
}
.quick input {
  flex: 1;
  min-width: 0;
  border: 0;
  outline: none;
  background: transparent;
  color: #fff;
  font-family: var(--font-ui);
  font-size: 14px;
  letter-spacing: 1px;
  appearance: none;
}
.quick input::placeholder {
  color: rgba(255, 255, 255, 0.55);
  letter-spacing: 1px;
}
.quick-key {
  flex: 0 0 auto;
  min-width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border: 1px solid rgba(255, 255, 255, 0.3);
  border-radius: 5px;
  color: rgba(255, 255, 255, 0.6);
  font-family: var(--font-mono);
  font-size: 12px;
}
.wall-link {
  display: inline-block;
  margin-top: 22px;
  font-family: var(--font-ui);
  font-size: 12px;
  letter-spacing: 2px;
  color: rgba(255, 255, 255, 0.65);
  border-bottom: 1px solid rgba(255, 255, 255, 0.28);
  padding-bottom: 3px;
  text-decoration: none;
  transition: color 200ms linear, border-color 200ms linear;
}
.wall-link:hover {
  color: #fff;
  border-bottom-color: rgba(255, 255, 255, 0.7);
}
@media (prefers-reduced-motion: no-preference) {
  .eyebrow { animation: fade-up 620ms var(--ease-out) both; }
  .hero-title .ch {
    opacity: 0;
    transform: translateY(12px);
    animation: char-in 560ms var(--ease-out) forwards;
    animation-delay: calc(120ms + var(--i) * 70ms);
  }
  .sub { animation: fade-up 620ms var(--ease-out) 760ms both; }
  .quick { animation: fade-up 620ms var(--ease-out) 900ms both; }
  .wall-link { animation: fade-up 620ms var(--ease-out) 980ms both; }
  .moments-link { animation: fade-up 620ms var(--ease-out) 1060ms both; }
}
@keyframes fade-up {
  from { opacity: 0; transform: translateY(10px); }
  to { opacity: 1; transform: none; }
}
@keyframes char-in {
  to { opacity: 1; transform: none; }
}

/* ---------- 公告条 ---------- */
.notice {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 34px;
  padding: 15px 20px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-left: 3px solid var(--brand);
  border-radius: var(--radius-sm);
  font-family: var(--font-ui);
  font-size: 14px;
  color: var(--ink-2);
}
.notice-label {
  flex: 0 0 auto;
  font-family: var(--font-mono);
  font-size: 11px;
  letter-spacing: 2px;
  color: var(--brand);
}
.notice p {
  margin: 0;
  flex: 1;
}
.notice a {
  flex: 0 0 auto;
  font-size: 13px;
  color: var(--ink-2);
  white-space: nowrap;
}
.notice a:hover {
  color: var(--brand);
}

/* ---------- 分区标题：大字 + 细线 + 克制的“查看全部” ---------- */
.section-head {
  display: flex;
  align-items: center;
  gap: 20px;
  margin: 52px 0 26px;
}
.section-head h2 {
  margin: 0;
  font-size: clamp(22px, 2.4vw, 28px);
  letter-spacing: 1px;
  white-space: nowrap;
}
.section-head .rule {
  flex: 1;
  height: 1px;
  background: var(--line);
}
.section-head a {
  flex: 0 0 auto;
  font-size: 13px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  text-decoration: none;
  white-space: nowrap;
  transition: color 150ms linear;
}
.section-head a:hover {
  color: var(--brand);
}
.section-head a span {
  display: inline-block;
  transition: transform 150ms var(--ease-out);
}
.section-head a:hover span {
  transform: translateX(3px);
}

/* ---------- 卡片栅格：宽屏 3 列，中等 2 列 ---------- */
.cards {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 26px;
}
@media (max-width: 1180px) {
  .cards { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
/* 头条文章横跨整行 */
.cards :deep(.post-card.featured) { grid-column: 1 / -1; }
@media (max-width: 640px) {
  .cards { grid-template-columns: 1fr; }
  .hero { min-height: 600px; }
  .notice { flex-wrap: wrap; gap: 8px 14px; }
  .hero-links { gap: 16px; }
  .moments-link { display: none; }
  .scroll-cue { bottom: 16px; }
}

/* ---------- 主题专栏：三列卡片，空专栏用虚线保留版面 ---------- */
.column-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 18px;
}
.column-card {
  display: flex;
  flex-direction: column;
  padding: 22px 22px 18px;
  background: var(--surface);
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  transition: border-color 180ms var(--ease-out), transform 180ms var(--ease-out), box-shadow 180ms var(--ease-out);
}
.column-card:hover {
  border-color: var(--ink-3);
  transform: translateY(-2px);
  box-shadow: var(--shadow-1);
}
.column-card.empty {
  background: transparent;
  border-style: dashed;
}
.col-en {
  margin: 0 0 6px;
  font-family: var(--font-mono);
  font-size: 10px;
  letter-spacing: 3px;
  color: var(--ink-3);
}
.col-name {
  margin: 0;
  font-family: var(--font-title);
  font-size: 19px;
  letter-spacing: 1px;
}
.col-desc {
  margin: 8px 0 0;
  min-height: 42px;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12.5px;
  line-height: 1.7;
}
.col-list {
  list-style: none;
  margin: 14px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.col-list a {
  display: block;
  color: var(--ink);
  font-size: 13px;
  line-height: 1.5;
  text-decoration: none;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.col-list a::before {
  content: '· ';
  color: var(--ink-3);
}
.col-list a:hover {
  color: var(--brand);
}
.col-empty {
  margin: 14px 0 0;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
}
.col-foot {
  margin-top: auto;
  padding-top: 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
}
.col-foot a {
  color: var(--ink-2);
  text-decoration: none;
  transition: color 150ms linear;
}
.col-foot a:hover {
  color: var(--brand);
}
@media (max-width: 1100px) {
  .column-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
@media (max-width: 640px) {
  .column-grid { grid-template-columns: 1fr; }
  .col-desc { min-height: 0; }
}
.moments { display: grid; gap: 14px; }
.hint { color: var(--ink-3); font-family: var(--font-ui); font-size: var(--fs-small); }
</style>
