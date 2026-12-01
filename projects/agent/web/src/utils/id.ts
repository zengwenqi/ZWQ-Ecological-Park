/**
 * ULID：26 位 Crockford Base32，前 10 位为毫秒时间戳，后 16 位为随机数。
 */
const ENCODING = '0123456789ABCDEFGHJKMNPQRSTVWXYZ'
const TIME_LENGTH = 10
const RANDOM_LENGTH = 16

function encodeTime(time: number, length: number): string {
  let result = ''
  let rest = time
  for (let i = 0; i < length; i += 1) {
    result = ENCODING[rest % 32] + result
    rest = Math.floor(rest / 32)
  }
  return result
}

function randomBytes(size: number): Uint8Array {
  const bytes = new Uint8Array(size)
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    crypto.getRandomValues(bytes)
  } else {
    for (let i = 0; i < size; i += 1) {
      bytes[i] = Math.floor(Math.random() * 256)
    }
  }
  return bytes
}

function encodeRandom(length: number): string {
  const bytes = randomBytes(length)
  let result = ''
  for (let i = 0; i < length; i += 1) {
    result += ENCODING[bytes[i] % 32]
  }
  return result
}

export function ulid(): string {
  return encodeTime(Date.now(), TIME_LENGTH) + encodeRandom(RANDOM_LENGTH)
}
