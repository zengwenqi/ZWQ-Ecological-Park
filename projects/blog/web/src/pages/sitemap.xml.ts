import type { APIRoute } from 'astro';
import { getCollection } from 'astro:content';
import { SITE_URL } from '@/lib/site';

const escapeXml = (value: string) =>
  value.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');

/** 静态站点地图：固定页面 + 已发布文章 + 标签页 */
export const GET: APIRoute = async () => {
  const posts = await getCollection('posts', ({ data }) => data.status === 'published');
  const tags = [...new Set(posts.flatMap((post) => post.data.tags))];
  const updated = posts.reduce(
    (latest, post) => (post.data.date > latest ? post.data.date : latest),
    new Date(0)
  );
  const lastmod = updated.getTime() > 0 ? updated.toISOString() : undefined;

  const paths = ['/', '/moments/', '/archive/', '/tags/', '/search/', '/about/', '/wall/'];
  const urls = [
    ...paths.map((path) => ({ loc: `${SITE_URL}${path}`, lastmod })),
    ...posts.map((post) => ({ loc: `${SITE_URL}/posts/${post.id}/`, lastmod: post.data.date.toISOString() })),
    ...tags.map((tag) => ({ loc: `${SITE_URL}/tags/${encodeURIComponent(tag)}/`, lastmod }))
  ];

  const body = urls
    .map(
      (url) =>
        `  <url><loc>${escapeXml(url.loc)}</loc>${url.lastmod ? `<lastmod>${url.lastmod}</lastmod>` : ''}</url>`
    )
    .join('\n');

  return new Response(
    `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n${body}\n</urlset>\n`,
    { headers: { 'Content-Type': 'application/xml; charset=utf-8' } }
  );
};
