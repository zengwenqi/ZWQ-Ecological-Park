/**
 * 后端 API 基址：默认走同源相对路径，开发时由 vite server.proxy 将 /blog/v1
 * 转发到 8090；部署到其他域时可用 VITE_BLOG_API 指定直连地址。
 */
export const API_BASE = (import.meta.env.VITE_BLOG_API ?? '').replace(/\/$/, '');
