import JSEncrypt from 'jsencrypt'
import { fetchPublicKey } from '@/api/modules/auth'

/**
 * 敏感字段（密码、API Key、MCP secret 参数）前端 RSA 加密传输。
 *
 * <p>密文协议 {@code AH1.<base64段1>.<base64段2>...}：明文按 UTF-8 每 245 字节一段
 * （RSA-2048 PKCS#1 v1.5 上限），每段独立加密后 Base64，点号拼接，支持任意长度明文；
 * 后端用私钥分段解密还原。公钥来自 {@code GET /auth/public-key}，内存缓存。</p>
 */

const PREFIX = 'AH1.'
/** RSA-2048 + PKCS#1 v1.5 单段明文上限（256 - 11） */
const SEGMENT_BYTES = 245

let publicKeyCache: string | null = null

async function getPublicKey(): Promise<string> {
  if (publicKeyCache) {
    return publicKeyCache
  }
  const key = await fetchPublicKey()
  if (!key) {
    throw new Error('获取加密公钥失败，请刷新页面重试')
  }
  publicKeyCache = key
  return key
}

/** 按「UTF-8 编码后每段 ≤245 字节」对明文分段，避免 jsencrypt 内部二次编码导致超长。 */
function segmentPlain(plain: string): string[] {
  const encoder = new TextEncoder()
  const segments: string[] = []
  let buffer = ''
  let bufferBytes = 0
  for (const ch of plain) {
    const chBytes = encoder.encode(ch).length
    if (bufferBytes + chBytes > SEGMENT_BYTES && buffer) {
      segments.push(buffer)
      buffer = ch
      bufferBytes = chBytes
    } else {
      buffer += ch
      bufferBytes += chBytes
    }
  }
  if (buffer) {
    segments.push(buffer)
  }
  return segments
}

/**
 * 加密单个敏感字段。空串原样返回（保留「未修改」语义），公钥拉取失败或加密失败时抛错。
 */
export async function rsaEncrypt(plain: string): Promise<string> {
  if (!plain) {
    return plain
  }
  const publicKey = await getPublicKey()
  const encryptor = new JSEncrypt()
  encryptor.setPublicKey(publicKey)
  const segments: string[] = []
  for (const segment of segmentPlain(plain)) {
    const cipher = encryptor.encrypt(segment)
    if (cipher === false) {
      throw new Error('数据加密失败，请刷新页面重试')
    }
    segments.push(cipher)
  }
  return `${PREFIX}${segments.join('.')}`
}
