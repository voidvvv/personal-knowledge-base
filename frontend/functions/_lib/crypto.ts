/**
 * WebCrypto 小工具：Base64URL、HMAC-SHA256、常量时间比较、Basic 头。
 * 只用标准 Web API（Workers 与 Node 24 都内置），不依赖 Node Buffer。
 */

const BASE64_ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/'

export const textEncoder = new TextEncoder()

export function base64Encode(bytes: Uint8Array): string {
  let output = ''
  for (let index = 0; index < bytes.length; index += 3) {
    const first = bytes[index] ?? 0
    const second = index + 1 < bytes.length ? (bytes[index + 1] ?? 0) : null
    const third = index + 2 < bytes.length ? (bytes[index + 2] ?? 0) : null
    output += BASE64_ALPHABET[first >> 2]
    output += BASE64_ALPHABET[((first & 0x03) << 4) | ((second ?? 0) >> 4)]
    output += second === null ? '=' : BASE64_ALPHABET[((second & 0x0f) << 2) | ((third ?? 0) >> 6)]
    output += third === null ? '=' : BASE64_ALPHABET[third & 0x3f]
  }
  return output
}

export function base64UrlEncode(bytes: Uint8Array): string {
  return base64Encode(bytes).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/u, '')
}

/** 解码 Base64URL；非法字符或长度异常返回 null，由调用方按无效处理。 */
export function base64UrlDecode(input: string): Uint8Array | null {
  if (input.length === 0 || !/^[A-Za-z0-9_-]+$/u.test(input)) return null
  const padded = input.replace(/-/g, '+').replace(/_/g, '/')
  const remainder = padded.length % 4
  if (remainder === 1) return null
  const normalized = padded + '='.repeat(remainder === 0 ? 0 : 4 - remainder)
  const bytes: number[] = []
  for (let index = 0; index < normalized.length; index += 4) {
    const chunk = normalized.slice(index, index + 4)
    const paddingAt = chunk.indexOf('=')
    const data = paddingAt === -1 ? chunk : chunk.slice(0, paddingAt)
    if (data.length < 2 || data.length > 4) return null
    const values = [...data].map((character) => BASE64_ALPHABET.indexOf(character))
    if (values.some((value) => value < 0)) return null
    const [a, b, c, d] = values
    if (a === undefined || b === undefined) return null
    bytes.push(((a << 2) | (b >> 4)) & 0xff)
    if (c !== undefined) bytes.push((((b & 0x0f) << 4) | (c >> 2)) & 0xff)
    if (c !== undefined && d !== undefined) bytes.push((((c & 0x03) << 6) | d) & 0xff)
  }
  return Uint8Array.from(bytes)
}

export async function hmacSha256(secret: string, message: string): Promise<Uint8Array> {
  const key = await crypto.subtle.importKey(
    'raw',
    textEncoder.encode(secret),
    { name: 'HMAC', hash: 'SHA-256' },
    false,
    ['sign'],
  )
  const signature = await crypto.subtle.sign('HMAC', key, textEncoder.encode(message))
  return new Uint8Array(signature)
}

/** 常量时间比较：先比长度，再逐字符异或累计，避免按字符提前返回。 */
export function timingSafeEqualString(left: string, right: string): boolean {
  if (left.length !== right.length) return false
  let diff = 0
  for (let index = 0; index < left.length; index += 1) {
    diff |= left.charCodeAt(index) ^ right.charCodeAt(index)
  }
  return diff === 0
}

export function randomToken(byteLength = 32): string {
  const bytes = new Uint8Array(byteLength)
  crypto.getRandomValues(bytes)
  return base64UrlEncode(bytes)
}

/** Basic 认证头值；仅用于服务端注入上游，绝不返回给客户端。 */
export function basicAuthorization(user: string, password: string): string {
  return `Basic ${base64Encode(textEncoder.encode(`${user}:${password}`))}`
}
