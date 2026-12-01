/**
 * 浏览器访客标识。
 *
 * 注意：crypto.randomUUID() 只在安全上下文（HTTPS 或 localhost）可用。
 * 站点用 http://IP:端口 访问时它是 undefined，直接调用会抛异常，
 * 导致评论、点赞、留言墙等 island 的 onMounted 中断，连请求都发不出去。
 * 这里统一降级到 crypto.getRandomValues()（非安全上下文也可用）。
 */

const VISITOR_KEY = 'blog_visitor_id';
let cached = '';

function randomUuid(): string {
  const bytes = new Uint8Array(16);
  if (globalThis.crypto?.getRandomValues) {
    globalThis.crypto.getRandomValues(bytes);
  } else {
    for (let i = 0; i < bytes.length; i += 1) bytes[i] = Math.floor(Math.random() * 256);
  }
  // UUID v4 版本/变体位
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
  return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}

export function visitorId(): string {
  if (cached) return cached;
  let value = '';
  try {
    value = localStorage.getItem(VISITOR_KEY) ?? '';
  } catch {
    // 隐私模式下 localStorage 可能不可用，退化为本页内存标识
  }
  if (!value) {
    value = typeof globalThis.crypto?.randomUUID === 'function'
      ? globalThis.crypto.randomUUID()
      : randomUuid();
    try {
      localStorage.setItem(VISITOR_KEY, value);
    } catch {
      // 忽略写入失败
    }
  }
  cached = value;
  return value;
}
