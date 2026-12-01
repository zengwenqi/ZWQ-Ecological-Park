import { API_BASE } from './api';

/**
 * 敏感字段前端 RSA 加密，与 Agent 身份中心协议保持一致：
 * 密文形如 {@code AH1.<段1>.<段2>}，明文按 UTF-8 每 245 字节一段独立加密后 Base64 拼接，
 * 后端（Agent）用私钥分段解密。
 */

const PREFIX = 'AH1.';
/** RSA-2048 + PKCS#1 v1.5 单段明文上限（256 - 11） */
const SEGMENT_BYTES = 245;

let publicKeyCache: string | null = null;

async function getPublicKey(): Promise<string> {
  if (publicKeyCache) return publicKeyCache;
  const res = await fetch(`${API_BASE}/blog/v1/auth/public-key`);
  const body = await res.json().catch(() => ({}));
  if (!res.ok || body.code !== 0 || typeof body.data !== 'string') {
    throw new Error(body.message || '获取加密公钥失败，请刷新页面重试');
  }
  publicKeyCache = body.data;
  return body.data;
}

function segmentPlain(plain: string): string[] {
  const encoder = new TextEncoder();
  const segments: string[] = [];
  let buffer = '';
  let bufferBytes = 0;
  for (const ch of plain) {
    const chBytes = encoder.encode(ch).length;
    if (bufferBytes + chBytes > SEGMENT_BYTES && buffer) {
      segments.push(buffer);
      buffer = ch;
      bufferBytes = chBytes;
    } else {
      buffer += ch;
      bufferBytes += chBytes;
    }
  }
  if (buffer) segments.push(buffer);
  return segments;
}

/** 加密单个敏感字段；空串原样返回，保留「未修改」语义 */
export async function rsaEncrypt(plain: string): Promise<string> {
  if (!plain) return plain;
  // jsencrypt 在模块顶层访问 window，必须等进入浏览器后再加载
  const { default: JSEncrypt } = await import('jsencrypt');
  const publicKey = await getPublicKey();
  const encryptor = new JSEncrypt();
  encryptor.setPublicKey(publicKey);
  const segments: string[] = [];
  for (const segment of segmentPlain(plain)) {
    const cipher = encryptor.encrypt(segment);
    if (cipher === false) {
      throw new Error('数据加密失败，请刷新页面重试');
    }
    segments.push(cipher);
  }
  return `${PREFIX}${segments.join('.')}`;
}
