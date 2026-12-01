#!/usr/bin/env node
/**
 * 构建期文章快照：从 blog 后端拉取已发布文章，写成 Astro content markdown。
 *
 * 失败 / 超时 / 空数组时保留本地文章并继续构建（退出码 0），
 * 避免后端不可用阻断前端发布；BLOG_CONTENT_SOURCE=md 可强制跳过同步。
 */
import { mkdir, readdir, readFile, rm, writeFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const postsDir = path.join(root, 'src/content/posts');
const outDir = path.join(postsDir, 'generated');

const api = (process.env.BLOG_CONTENT_API || 'http://localhost:8090').replace(/\/$/, '');
const token = process.env.BLOG_BUILD_TOKEN || '';
const source = (process.env.BLOG_CONTENT_SOURCE || 'api').toLowerCase();

/** YAML 双引号标量与 JSON 字符串兼容，转义更安全 */
const quote = (value) => JSON.stringify(String(value ?? ''));

function log(message) {
  console.log(`[sync-posts] ${message}`);
}

/** 本地根目录文章文件名，生成的快照不能与它们重名（否则 content id 冲突） */
async function localSlugs() {
  const files = await readdir(postsDir).catch(() => []);
  return new Set(
    files
      .filter((name) => /\.mdx?$/i.test(name))
      .map((name) => name.replace(/\.mdx?$/i, ''))
  );
}

async function clearGenerated() {
  const files = await readdir(outDir).catch(() => []);
  await Promise.all(
    files.filter((name) => /\.mdx?$/i.test(name)).map((name) => rm(path.join(outDir, name), { force: true }))
  );
}

function frontmatter(article) {
  const date = String(article.publishedAt || article.createdAt || '').slice(0, 10);
  const lines = [
    '---',
    `title: ${quote(article.title)}`,
    `description: ${quote(article.description || '')}`,
    `date: ${date || new Date().toISOString().slice(0, 10)}`,
    'status: published',
    `type: ${quote(article.type || 'article')}`,
    article.no != null ? `no: ${Number(article.no)}` : '',
    `tags: [${(article.tags || []).map(quote).join(', ')}]`,
    article.cover ? `cover: ${quote(article.cover)}` : '',
    '---',
    ''
  ];
  return lines.filter(Boolean).join('\n');
}

async function main() {
  if (source === 'md') {
    log('BLOG_CONTENT_SOURCE=md，跳过远程快照，使用本地文章');
    return;
  }

  const headers = token ? { 'X-Build-Token': token } : {};
  const res = await fetch(`${api}/blog/v1/articles/internal/snapshot`, {
    headers,
    signal: AbortSignal.timeout(5000)
  });
  if (!res.ok) {
    throw new Error(`HTTP ${res.status}`);
  }
  const body = await res.json();
  if (body.code !== 0 || !Array.isArray(body.data)) {
    throw new Error(body.message || '响应格式异常');
  }

  const items = body.data.filter((item) => item && item.article && item.article.slug && item.contentMd);
  if (!items.length) {
    log('后端暂无已发布文章，保留本地文章');
    return;
  }

  await mkdir(outDir, { recursive: true });
  await clearGenerated();

  const locals = await localSlugs();
  const used = new Set();
  let written = 0;
  let skipped = 0;

  for (const item of items) {
    const article = item.article;
    const slug = String(article.slug).replace(/[\\/]/g, '-').trim();
    if (!slug) {
      skipped += 1;
      continue;
    }
    // 与本地 md 同名时本地优先，避免 content collection id 冲突
    if (locals.has(slug) || used.has(slug)) {
      skipped += 1;
      continue;
    }
    used.add(slug);
    const markdown = `${frontmatter(article)}${String(item.contentMd).trim()}\n`;
    await writeFile(path.join(outDir, `${slug}.md`), markdown, 'utf8');
    written += 1;
  }

  log(`写入 ${written} 篇快照${skipped ? `，跳过 ${skipped} 篇重名文章` : ''}`);
}

try {
  await main();
} catch (error) {
  console.warn(`[sync-posts] 快照失败（${error.message}），保留本地文章并继续构建`);
  // 清掉上次可能残留的过期快照，避免旧文章混入本次构建
  await clearGenerated().catch(() => {});
}
process.exit(0);
