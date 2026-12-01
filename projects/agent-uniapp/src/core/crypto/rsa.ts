import JSEncrypt from 'jsencrypt'

/**
 * RSA 分段加密（与 Web 端一致）：明文按 UTF-8 每段 ≤245 字节切分，
 * 每段独立加密后 Base64，点号拼接并加 AH1 前缀，后端私钥分段解密还原。
 */
const PREFIX = 'AH1.'
const SEGMENT_BYTES = 245

function charBytes(char: string) {
  const code = char.codePointAt(0) || 0
  if (code <= 0x7f) return 1
  if (code <= 0x7ff) return 2
  if (code <= 0xffff) return 3
  return 4
}

function segmentPlain(plain: string) {
  const segments: string[] = []
  let buffer = ''
  let bytes = 0
  for (const char of plain) {
    const size = charBytes(char)
    if (bytes + size > SEGMENT_BYTES && buffer) {
      segments.push(buffer)
      buffer = char
      bytes = size
    } else {
      buffer += char
      bytes += size
    }
  }
  if (buffer) segments.push(buffer)
  return segments
}

export function rsaEncrypt(plain: string, publicKey: string) {
  if (!plain) return plain
  if (!publicKey) throw new Error('缺少加密公钥，请稍后重试')

  const encryptor = new JSEncrypt()
  encryptor.setPublicKey(publicKey)

  const cipherSegments = segmentPlain(plain).map((segment) => {
    const cipher = encryptor.encrypt(segment)
    if (cipher === false) throw new Error('密码加密失败，请重试')
    return cipher
  })

  return `${PREFIX}${cipherSegments.join('.')}`
}
