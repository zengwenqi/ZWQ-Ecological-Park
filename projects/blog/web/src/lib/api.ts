/** 后端 API 基址：所有 island 统一从这里取，避免各文件重复硬编码 */
export const API_BASE = (import.meta.env.PUBLIC_BLOG_API ?? 'http://localhost:8090').replace(/\/$/, '');
