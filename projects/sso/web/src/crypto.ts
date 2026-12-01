import JSEncrypt from 'jsencrypt';
import { api } from '@/api';

/**
 * 敏感字段（密码）前端 RSA 加密传输，与 Agent 控制台同一套协议。
 *
 * <p>密文形如 {@code AH1.<base64段1>.<base64段2>...}：明文按 UTF-8 每 245 字节一段
 * （RSA-2048 PKCS#1 v1.5 上限），每段独立加密后 Base64，点号拼接。
 * 后端用私钥分段解密还原，明文密码不进入网络请求体。</p>
 */

const PREFIX = 'AH1.';
/** RSA-2048 + PKCS#1 v1.5 单段明文上限（256 - 11） */
const SEGMENT_BYTES = 245;

let publicKeyCache: string | null = null;

async function getPublicKey(): Promise<string> {
  if (publicKeyCache) return publicKeyCache;
  const data = await api<{ publicKey: string }>('/api/auth/public-key');
  if (!data?.publicKey) {
    throw new Error('获取加密公钥失败，请刷新页面重试');
  }
  publicKeyCache = data.publicKey;
  return publicKeyCache;
}

/** 按「UTF-8 编码后每段 ≤245 字节」切分，避免 jsencrypt 内部再次编码导致超长 */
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

/** 加密单个敏感字段；空串原样返回，公钥拉取失败或加密失败直接抛错 */
export async function rsaEncrypt(plain: string): Promise<string> {
  if (!plain) return plain;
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

/** 预取公钥：页面挂载时预热，点击登录时少一个往返 */
export async function warmPublicKey(): Promise<void> {
  try {
    await getPublicKey();
  } catch {
    // 预热失败不阻塞页面，提交时会再试一次并给出明确报错
  }
}
