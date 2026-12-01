import type { APIRoute } from 'astro';
import { getCollection } from 'astro:content';
import { SITE_URL, SITE_NAME, SITE_DESC } from '@/lib/site';

const escapeXml = (value: string) =>
  value.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

/** 已发布文章的 RSS 2.0 订阅源 */
export const GET: APIRoute = async () => {
  const posts = (await getCollection('posts', ({ data }) => data.status === 'published')).sort(
    (a, b) => b.data.date.getTime() - a.data.date.getTime()
  );

  const items = posts
    .map((post) => {
      const link = `${SITE_URL}/posts/${post.id}/`;
      const categories = post.data.tags
        .map((tag) => `      <category>${escapeXml(tag)}</category>`)
        .join('\n');
      return [
        '    <item>',
        `      <title>${escapeXml(post.data.title)}</title>`,
        `      <link>${link}</link>`,
        `      <guid isPermaLink="true">${link}</guid>`,
        `      <description>${escapeXml(post.data.description ?? '')}</description>`,
        `      <pubDate>${post.data.date.toUTCString()}</pubDate>`,
        categories,
        '    </item>'
      ]
        .filter(Boolean)
        .join('\n');
    })
    .join('\n');

  const xml = [
    '<?xml version="1.0" encoding="UTF-8"?>',
    '<rss version="2.0">',
    '  <channel>',
    `    <title>${escapeXml(SITE_NAME)}</title>`,
    `    <link>${SITE_URL}/</link>`,
    `    <description>${escapeXml(SITE_DESC)}</description>`,
    '    <language>zh-cn</language>',
    `    <lastBuildDate>${new Date().toUTCString()}</lastBuildDate>`,
    items,
    '  </channel>',
    '</rss>'
  ].join('\n');

  return new Response(`${xml}\n`, {
    headers: { 'Content-Type': 'application/rss+xml; charset=utf-8' }
  });
};
