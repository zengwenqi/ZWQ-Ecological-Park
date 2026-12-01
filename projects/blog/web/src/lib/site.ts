// 站点级常量：构建时用 PUBLIC_SITE_URL 指定正式域名，未配置时按本地预览地址
export const SITE_URL = (import.meta.env.PUBLIC_SITE_URL ?? 'http://localhost:4323').replace(/\/$/, '');
export const SITE_NAME = '小站';
export const SITE_DESC = '一个可爱的个人空间，写技术，也写生活。';
export const SITE_IMAGE = '/images/hero.jpg';
