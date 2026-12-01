/**
 * 文章数据层：公开 API 优先，失败时回退到构建期内嵌的本地文章种子。
 *
 * 与 Astro 版的差异：
 * - Astro 用 content collections 在构建期把文章编译成静态页；
 * - SPA 运行时读 /blog/v1/articles，后端不可用时用 seeds 兜底，
 *   保证首屏、归档、标签、详情在纯前端预览时也有内容。
 */
import { API_BASE } from './api';
import { marked } from 'marked';

export interface ArticleSummary {
  id: string;
  slug: string;
  title: string;
  description: string;
  type: string;
  tags: string[];
  cover: string | null;
  no: number | null;
  /** 阅读量/点赞量：榜单与卡片展示用 */
  viewCount?: number;
  likeCount?: number;
  authorUserId?: number | null;
  authorName: string;
  publishedAt: string | null;
  createdAt: string | null;
  updatedAt: string | null;
}

export interface ArticleDetail {
  article: ArticleSummary;
  contentMd: string;
}

interface ArticlePage {
  total: number;
  page: number;
  size: number;
  items: ArticleSummary[];
}

/** 本地文章种子：构建期把 src/content/posts/*.md 原文内联进包 */
const seedModules = import.meta.glob('../content/posts/*.md', {
  query: '?raw',
  import: 'default',
  eager: true
}) as Record<string, string>;

const TYPE_LABEL: Record<string, string> = { article: '文章', note: '笔记', log: '日志' };

/** 只解析 frontmatter 里用到的字段，正文原样返回 */
function parseSeed(raw: string, file: string) {
  const match = raw.match(/^---\s*\n([\s\S]*?)\n---\s*\n?([\s\S]*)$/);
  const meta: Record<string, string> = {};
  let body = raw;
  if (match) {
    for (const line of match[1].split('\n')) {
      const at = line.indexOf(':');
      if (at < 0) continue;
      const key = line.slice(0, at).trim();
      let value = line.slice(at + 1).trim();
      if ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'"))) {
        value = value.slice(1, -1);
      }
      meta[key] = value;
    }
    body = match[2];
  }
  const slug = file.split('/').pop()!.replace(/\.(md|mdx)$/i, '');
  const date = meta.date || new Date(0).toISOString();
  const tags = meta.tags
    ? meta.tags
        .replace(/^\[|\]$/g, '')
        .split(',')
        .map((tag) => tag.trim().replace(/^["']|["']$/g, ''))
        .filter(Boolean)
    : [];
  const article: ArticleSummary = {
    id: slug,
    slug,
    title: meta.title ?? slug,
    description: meta.description ?? '',
    type: meta.type || 'article',
    tags,
    cover: meta.cover || null,
    no: meta.no ? Number(meta.no) : null,
    viewCount: 0,
    likeCount: 0,
    authorName: '站长',
    publishedAt: meta.status === 'draft' ? null : date,
    createdAt: date,
    updatedAt: date
  };
  return { article, contentMd: body.trim(), status: meta.status || 'published' };
}

const seedDetails: ArticleDetail[] = Object.entries(seedModules)
  .map(([file, raw]) => parseSeed(raw, file))
  .filter((item) => item.status !== 'draft')
  .map(({ article, contentMd }) => ({ article, contentMd }));

function byDateDesc(a: ArticleSummary, b: ArticleSummary) {
  const ta = new Date(a.publishedAt ?? a.createdAt ?? 0).getTime();
  const tb = new Date(b.publishedAt ?? b.createdAt ?? 0).getTime();
  return tb - ta;
}

/** 统一解包后端 Result 信封（带超时：后端/数据库异常时快速失败，不让首屏干等） */
async function getJson<T>(path: string, timeoutMs = 5000): Promise<T> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(`${API_BASE}${path}`, { signal: controller.signal });
    const body = await response.json().catch(() => ({}));
    if (!response.ok || body.code !== 0) {
      throw new Error(body.message || '请求失败');
    }
    return body.data as T;
  } finally {
    clearTimeout(timer);
  }
}

/** 模块级缓存：同一会话内文章列表只加载一次，供多个组件共享 */
let articlesCache: ArticleSummary[] | null = null;
let backgroundRetry = false;

/** 文章缓存更新后通知页面热替换（window 事件，避免层层透传） */
export const POSTS_REFRESHED_EVENT = 'posts:refreshed';

/** 读取当前缓存快照（无缓存时返回种子），供事件监听方同步视图 */
export function currentArticles(): ArticleSummary[] {
  return articlesCache ?? seedDetails.map((item) => item.article).sort(byDateDesc);
}

/** 后台静默重试：首屏拿种子兜底后，等后端恢复再把真实数据换进来 */
function scheduleBackgroundRefresh() {
  if (backgroundRetry) return;
  backgroundRetry = true;
  setTimeout(async () => {
    try {
      const page = await getJson<ArticlePage>('/blog/v1/articles?page=1&size=50', 8000);
      if (Array.isArray(page.items) && page.items.length) {
        const fresh = [...page.items].sort(byDateDesc);
        const wasSeed = !articlesCache || articlesCache.some((item) => item.id === item.slug);
        articlesCache = fresh;
        // 只有从种子切到真实数据（或旧数据明显过期）时才广播，避免无谓刷新
        if (wasSeed) {
          window.dispatchEvent(new CustomEvent(POSTS_REFRESHED_EVENT));
        }
      }
    } catch {
      // 后端仍不可用，保持种子展示
    }
  }, 1500);
}

/** 已发布文章列表（一次取足，按时间倒序）；超时/失败先回退种子，再后台热替换 */
export async function fetchArticles(): Promise<ArticleSummary[]> {
  if (articlesCache) return articlesCache;
  try {
    const page = await getJson<ArticlePage>('/blog/v1/articles?page=1&size=50');
    if (Array.isArray(page.items) && page.items.length) {
      articlesCache = [...page.items].sort(byDateDesc);
      return articlesCache;
    }
  } catch {
    // 后端不可用时静默回退
  }
  articlesCache = seedDetails.map((item) => item.article).sort(byDateDesc);
  scheduleBackgroundRefresh();
  return articlesCache;
}

/** 清空文章缓存（投稿/审核后刷新用） */
export function clearArticlesCache() {
  articlesCache = null;
}

/** 按 slug 取文章详情；失败回退种子 */
export async function fetchArticle(slug: string): Promise<ArticleDetail | null> {
  try {
    return await getJson<ArticleDetail>(`/blog/v1/articles/${encodeURIComponent(slug)}`);
  } catch {
    return seedDetails.find((item) => item.article.slug === slug) ?? null;
  }
}

/** 标签 -> 文章列表，按文章数降序、标签名升序 */
export function groupByTag(articles: ArticleSummary[]): [string, ArticleSummary[]][] {
  const groups = new Map<string, ArticleSummary[]>();
  for (const post of articles) {
    for (const tag of post.tags) {
      groups.set(tag, [...(groups.get(tag) ?? []), post]);
    }
  }
  return [...groups.entries()].sort(
    (a, b) => b[1].length - a[1].length || a[0].localeCompare(b[0], 'zh-CN')
  );
}

/** 所有不重复标签 */
export function collectTags(articles: ArticleSummary[]): string[] {
  return [...new Set(articles.flatMap((post) => post.tags))];
}

/** 本地全文搜索：标题权重最高，其次描述与标签 */
export function searchArticles(articles: ArticleSummary[], keyword: string): ArticleSummary[] {
  const term = keyword.trim().toLocaleLowerCase();
  if (!term) return [];
  return articles
    .map((post) => {
      const title = post.title.toLocaleLowerCase();
      const desc = post.description.toLocaleLowerCase();
      const tags = post.tags.join(' ').toLocaleLowerCase();
      let score = 0;
      if (title.includes(term)) score += 3;
      if (desc.includes(term)) score += 2;
      if (tags.includes(term)) score += 1;
      return { post, score };
    })
    .filter((item) => item.score > 0)
    .sort((a, b) => b.score - a.score || byDateDesc(a.post, b.post))
    .map((item) => item.post);
}

/** 本地日期（避免 toISOString 的时区偏移） */
export function day(value: string | null | undefined): string {
  if (!value) return '';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value.slice(0, 10);
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const dateOfMonth = String(date.getDate()).padStart(2, '0');
  return `${date.getFullYear()}-${month}-${dateOfMonth}`;
}

export function typeLabel(type: string): string {
  return TYPE_LABEL[type] ?? type;
}

export function padNo(no: number | null | undefined): string {
  return no == null ? '' : `No.${String(no).padStart(3, '0')}`;
}
