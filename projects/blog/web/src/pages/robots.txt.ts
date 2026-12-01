import type { APIRoute } from 'astro';
import { SITE_URL } from '@/lib/site';

/** 站长审核页不收录，其余放开；末尾给出站点地图地址 */
export const GET: APIRoute = () =>
  new Response(
    `User-agent: *\nAllow: /\nDisallow: /admin\n\nSitemap: ${SITE_URL}/sitemap.xml\n`,
    { headers: { 'Content-Type': 'text/plain; charset=utf-8' } }
  );
