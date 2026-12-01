<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import LikeButton from '@/components/islands/LikeButton.vue';
import CommentSection from '@/components/islands/CommentSection.vue';
import { day, fetchArticle, padNo, typeLabel, type ArticleSummary } from '@/lib/posts';
import { coverOf } from '@/lib/cover';
import { renderMarkdown, type Heading } from '@/lib/markdown';

const route = useRoute();

const article = ref<ArticleSummary | null>(null);
const html = ref('');
const headings = ref<Heading[]>([]);
const loading = ref(true);
const progress = ref(0);
/** 移动端目录面板（≤1060 时 TOC 折叠，由右下角按钮展开） */
const tocOpen = ref(false);

const toc = computed(() => headings.value.filter((h) => h.depth === 2 || h.depth === 3));
const targetId = computed(() => article.value?.slug || article.value?.id || String(route.params.slug ?? ''));
const iso = computed(() => (article.value ? day(article.value.publishedAt ?? article.value.createdAt) : ''));
const label = computed(() => (article.value ? typeLabel(article.value.type) : '文章'));
const coverSrc = computed(() => (article.value ? coverOf(article.value, `${label.value} · ${iso.value}`) : ''));

async function load() {
  loading.value = true;
  tocOpen.value = false;
  html.value = '';
  headings.value = [];
  progress.value = 0;
  const slug = String(route.params.slug ?? '');
  const detail = await fetchArticle(slug);
  if (detail) {
    article.value = detail.article;
    const rendered = renderMarkdown(detail.contentMd);
    html.value = rendered.html;
    headings.value = rendered.headings;
  } else {
    article.value = null;
  }
  loading.value = false;
}

function toTop() {
  window.scrollTo({ top: 0, behavior: 'smooth' });
}

/** 目录跳转：手动滚动而不是依赖哈希导航，避免路由滚回顶部 */
function jumpTo(slug: string) {
  tocOpen.value = false;
  const el = document.getElementById(slug);
  if (!el) return;
  const header =
    parseFloat(getComputedStyle(document.documentElement).getPropertyValue('--header-h')) || 60;
  const top = el.getBoundingClientRect().top + window.scrollY - header - 24;
  window.scrollTo({ top: Math.max(0, top), behavior: 'smooth' });
  history.replaceState(history.state, '', `#${slug}`);
}

/** 顶部阅读进度条 */
function onScroll() {
  const max = document.documentElement.scrollHeight - window.innerHeight;
  progress.value = max > 0 ? Math.min(1, Math.max(0, window.scrollY / max)) : 0;
}

onMounted(() => {
  load();
  onScroll();
  addEventListener('scroll', onScroll, { passive: true });
  addEventListener('resize', onScroll);
});

onBeforeUnmount(() => {
  removeEventListener('scroll', onScroll);
  removeEventListener('resize', onScroll);
});

watch(() => route.params.slug, load);
</script>

<template>
  <article class="post">
    <div class="reading-progress" :style="{ transform: `scaleX(${progress})` }" aria-hidden="true"></div>

    <p v-if="loading" class="hint container">正在展开文章…</p>

    <template v-else-if="article">
      <header class="container post-head">
        <nav class="crumb" aria-label="面包屑">
          <RouterLink to="/">首页</RouterLink>
          <span aria-hidden="true">/</span>
          <RouterLink to="/archive">文章</RouterLink>
          <span aria-hidden="true">/</span>
          <span class="crumb-now">{{ article.title }}</span>
        </nav>

        <p class="kicker">
          <span class="kicker-type">{{ label }}</span>
          <span aria-hidden="true">·</span>
          <time :datetime="iso">{{ iso }}</time>
          <template v-if="article.no">
            <span aria-hidden="true">·</span>
            <span class="no">{{ padNo(article.no) }}</span>
          </template>
        </p>

        <h1>{{ article.title }}</h1>
        <p v-if="article.description" class="lede">{{ article.description }}</p>

        <div class="meta-row">
          <RouterLink v-if="article.authorUserId" class="author" :to="`/u/${article.authorUserId}`">
            <span class="avatar" aria-hidden="true">{{ (article.authorName || '站').slice(0, 1) }}</span>
            <span>{{ article.authorName || '站长' }}</span>
          </RouterLink>
          <span v-else class="author">
            <span class="avatar" aria-hidden="true">{{ (article.authorName || '站').slice(0, 1) }}</span>
            <span>{{ article.authorName || '站长' }}</span>
          </span>
          <span class="sep" aria-hidden="true">·</span>
          <span class="views">◐ {{ article.viewCount ?? 0 }} 次阅读</span>
          <LikeButton :target-id="targetId" target-type="article" :initial-count="article.likeCount ?? 0" />
        </div>

        <div v-if="article.tags.length" class="pills">
          <RouterLink v-for="tag in article.tags" :key="tag" :to="`/tags/${encodeURIComponent(tag)}`">#{{ tag }}</RouterLink>
        </div>
      </header>

      <figure class="container post-cover">
        <img :src="coverSrc" :alt="article.cover ? article.title : `${article.title}（文字封面）`" />
      </figure>

      <div class="container post-layout">
        <div class="post-main">
          <!-- eslint-disable-next-line vue/no-v-html -->
          <div class="prose" v-html="html"></div>

          <div class="actions">
            <p class="actions-tip">读完了，留个痕迹</p>
            <LikeButton :target-id="targetId" target-type="article" :initial-count="article.likeCount ?? 0" />
            <div v-if="article.tags.length" class="actions-tags">
              <RouterLink v-for="tag in article.tags" :key="tag" :to="`/tags/${encodeURIComponent(tag)}`">{{ tag }}</RouterLink>
            </div>
          </div>

          <div class="comments-wrap" id="comments">
            <CommentSection target-type="article" :target-id="targetId" />
          </div>
        </div>

        <nav v-if="toc.length" class="toc" :class="{ open: tocOpen }" id="toc" aria-label="目录">
          <p class="toc-title">
            目录
            <button type="button" class="toc-close" @click="tocOpen = false">关闭</button>
          </p>
          <ol>
            <li v-for="item in toc" :key="item.slug" :class="{ lv3: item.depth === 3 }">
              <a :href="`#${item.slug}`" @click.prevent="jumpTo(item.slug)">{{ item.text }}</a>
            </li>
          </ol>
        </nav>
      </div>

      <div class="dock">
        <button
          v-if="toc.length"
          type="button"
          class="dock-btn"
          :class="{ on: tocOpen }"
          title="目录"
          aria-label="目录"
          :aria-expanded="tocOpen"
          @click="tocOpen = !tocOpen"
        >☰</button>
        <a href="#" title="回到顶部" aria-label="回到顶部" @click.prevent="toTop">↑</a>
      </div>
    </template>

    <section v-else class="container missing">
      <h1>文章不见了</h1>
      <p>没有找到这篇文章，它可能还没发布。<RouterLink to="/">返回首页</RouterLink></p>
    </section>
  </article>
</template>

<style scoped>
/* 阅读进度：贴在顶栏下沿，滚多少走多少 */
.reading-progress {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  height: 2px;
  background: var(--brand);
  transform-origin: left center;
  z-index: 70;
  transition: transform 80ms linear;
}
.hint,
.missing {
  padding: calc(var(--header-h) + 60px) 0 60px;
  color: var(--ink-3);
  font-family: var(--font-ui);
}

/* ---------- 文章头部：编辑式排版，不再用整块图片当背景 ---------- */
.post-head {
  max-width: 900px;
  padding-top: calc(var(--header-h) + 44px);
}
.crumb {
  display: flex;
  align-items: center;
  gap: 8px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-3);
}
.crumb a {
  color: var(--ink-3);
  text-decoration: none;
  transition: color 150ms linear;
}
.crumb a:hover {
  color: var(--ink);
}
.crumb-now {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 42ch;
}
.kicker {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 26px 0 12px;
  font-family: var(--font-mono);
  font-size: 11px;
  letter-spacing: 2px;
  color: var(--ink-3);
}
.kicker-type {
  color: var(--brand);
  font-family: var(--font-ui);
  font-weight: 600;
  letter-spacing: 1px;
}
.no {
  font-family: var(--font-mono);
  color: var(--ink-3);
}
h1 {
  margin: 0;
  font-family: var(--font-title);
  font-size: clamp(30px, 4vw, 44px);
  line-height: 1.28;
  letter-spacing: 0.5px;
}
.lede {
  margin: 16px 0 0;
  max-width: 58ch;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 15px;
  line-height: 1.9;
}
.meta-row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 20px;
  font-family: var(--font-ui);
  font-size: 12px;
  color: var(--ink-3);
}
.author {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--ink-2);
  text-decoration: none;
}
.author:hover {
  color: var(--ink);
}
.avatar {
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: var(--surface-2);
  color: var(--ink-2);
  font-family: var(--font-title);
  font-size: 12px;
}
.sep {
  color: var(--line-dash);
}
.pills {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 16px;
}
.pills a {
  padding: 3px 11px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11px;
  text-decoration: none;
  transition: border-color 150ms linear, color 150ms linear;
}
.pills a:hover {
  border-color: var(--ink-3);
  color: var(--ink);
}

/* ---------- 封面：真实图或按标题生成的文字图 ---------- */
.post-cover {
  max-width: 900px;
  margin: 28px auto 0;
}
.post-cover img {
  display: block;
  width: 100%;
  border: 1px solid var(--line);
  border-radius: var(--radius-md);
  background: var(--surface-2);
}

/* ---------- 正文：窄栏、宽行距，目录独立成列 ---------- */
.post-layout {
  display: flex;
  gap: 44px;
  max-width: 1120px;
  align-items: flex-start;
  padding-block: 34px 64px;
}
.post-main {
  flex: 1;
  min-width: 0;
  max-width: 760px;
  margin-inline: auto;
}
.prose {
  font-size: 17px;
  line-height: 1.95;
}
.prose :deep(> p:first-of-type) {
  font-size: 18px;
}
.prose :deep(p) {
  margin-block: 0 1.2em;
}
.prose :deep(h2) {
  margin-block: 2.2em 0.7em;
  padding-left: 12px;
  border-left-width: 2px;
  font-size: 23px;
  line-height: 1.5;
}
.prose :deep(h3) {
  margin-block: 1.8em 0.6em;
  font-size: 18px;
}
.prose :deep(h2),
.prose :deep(h3) {
  scroll-margin-top: calc(var(--header-h) + 24px);
}
.prose :deep(blockquote) {
  margin: 1.6em 0;
  padding: 6px 0 6px 18px;
  border-left: 3px solid var(--ink);
  color: var(--ink-2);
}
.prose :deep(ul),
.prose :deep(ol) {
  padding-left: 1.4em;
}
.prose :deep(li) {
  margin-block: 0.35em;
}
.prose :deep(img) {
  max-width: 100%;
  border-radius: var(--radius-sm);
  border: 1px solid var(--line);
}
.prose :deep(pre) {
  margin-block: 1.4em;
  padding: 14px 16px;
  border: 1px solid var(--line);
  border-radius: var(--radius-sm);
  background: var(--code-bg);
  overflow-x: auto;
  font-size: 13px;
  line-height: 1.75;
}
.prose :deep(code) {
  font-family: var(--font-mono);
  font-size: 0.92em;
}
.prose :deep(hr) {
  margin-block: 2.4em;
  border: 0;
  border-top: 1px dashed var(--line-dash);
}

/* ---------- 文末互动 ---------- */
.actions {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14px;
  margin: 44px 0 8px;
  padding: 28px 0;
  border-top: 1px dashed var(--line-dash);
  border-bottom: 1px dashed var(--line-dash);
}
.actions-tip {
  margin: 0;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
  letter-spacing: 1px;
}
.actions-tags {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: center;
}
.actions-tags a {
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 12px;
  text-decoration: none;
}
.actions-tags a:hover {
  color: var(--ink);
}
.comments-wrap {
  margin-top: 12px;
}

/* ---------- 目录：细线分隔，不做卡片 ---------- */
.toc {
  flex: 0 0 200px;
  position: sticky;
  top: calc(var(--header-h) + 24px);
  padding: 4px 0 4px 18px;
  border-left: 1px solid var(--line);
  max-height: 68vh;
  overflow: auto;
}
.toc-title {
  margin: 0 0 10px;
  color: var(--ink-3);
  font-family: var(--font-ui);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 2px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.toc-close {
  display: none;
  padding: 4px 10px;
  border: 1px solid var(--line);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 11px;
  font-weight: 400;
  letter-spacing: 0;
  cursor: pointer;
}
.toc ol {
  list-style: none;
  margin: 0;
  padding: 0;
}
.toc li a {
  display: block;
  padding: 4px 0;
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 12.5px;
  line-height: 1.6;
  text-decoration: none;
  border-bottom: 1px solid transparent;
  transition: color 150ms linear, border-color 150ms linear;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.toc li a:hover {
  color: var(--ink);
  border-bottom-color: var(--line-dash);
}
.toc li.lv3 a {
  padding-left: 12px;
  font-size: 12px;
  color: var(--ink-3);
}
@media (max-width: 1060px) {
  .toc {
    display: none;
  }
  /* 移动端/窄屏：目录改为底部面板，由右下角「目录」按钮开合 */
  .toc.open {
    display: block;
    position: fixed;
    left: 12px;
    right: 12px;
    /* 基础样式里的 sticky + top 必须重置，否则面板会被顶到页面上半部 */
    top: auto;
    bottom: calc(12px + env(safe-area-inset-bottom));
    z-index: 46;
    flex: none;
    max-height: 62vh;
    margin: 0;
    padding: 14px 16px 16px;
    border: 1px solid var(--line);
    border-radius: var(--radius-md);
    background: var(--surface);
    box-shadow: var(--shadow-2);
    overflow: auto;
  }
  .toc.open li a {
    display: flex;
    align-items: center;
    min-height: 44px;
    padding: 6px 0;
    white-space: normal;
    font-size: 14px;
  }
  .toc.open li.lv3 a {
    padding-left: 14px;
    font-size: 13px;
  }
  .toc.open .toc-close {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    min-height: 44px;
    padding-inline: 16px;
  }
  .post-main {
    max-width: 100%;
  }
}
@media (max-width: 640px) {
  .post-head {
    padding-top: calc(var(--header-h) + 26px);
  }
  .lede {
    font-size: 14px;
  }
  .post-cover {
    margin-top: 20px;
  }
  .post-layout {
    padding-block: 24px 48px;
  }
  .prose {
    font-size: 16.5px;
  }
}

/* ---------- 右下角快捷操作 ---------- */
.dock {
  position: fixed;
  right: 18px;
  bottom: 9vh;
  z-index: 30;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.dock a,
.dock button {
  width: 32px;
  height: 32px;
  display: grid;
  place-items: center;
  padding: 0;
  border: 0;
  border-radius: var(--radius-full);
  background: var(--surface);
  box-shadow: var(--shadow-1);
  color: var(--ink-2);
  font-family: var(--font-ui);
  font-size: 14px;
  text-decoration: none;
  cursor: pointer;
}
.dock a:hover,
.dock button:hover {
  color: var(--brand-text);
  box-shadow: var(--shadow-2);
}
.dock button.on {
  color: var(--brand-text);
  box-shadow: var(--shadow-2);
}

@media (max-width: 768px) {
  .dock {
    right: 12px;
    bottom: calc(104px + env(safe-area-inset-bottom));
  }
  .dock a,
  .dock button {
    width: 44px;
    height: 44px;
    font-size: 17px;
  }
}
</style>
