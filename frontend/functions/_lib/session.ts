/**
 * 无状态签名会话：HMAC-SHA256 防篡改 + 绝对过期时间。
 *
 * Cookie 里只有版本、主体、签发/过期时间与随机 jti，没有任何口令或上游凭据。
 * 线上 Cookie 名 __Host-pkb_session：强制 Secure、Path=/、无 Domain（host-only）。
 * 退出登录清除 Cookie；无服务端会话存储，因此不保存可被拖库的会话表。
 */
import { base64UrlDecode, base64UrlEncode, hmacSha256, randomToken, textEncoder, timingSafeEqualString } from './crypto.ts'

export interface SessionPayload {
  readonly v: 1
  readonly sub: string
  readonly iat: number
  readonly exp: number
  readonly jti: string
}

export interface IssuedSession {
  readonly token: string
  readonly payload: SessionPayload
}

const SESSION_VERSION = 'v1'

function signable(payloadPart: string): string {
  return `${SESSION_VERSION}.${payloadPart}`
}

/** 签发会话；now 为毫秒时间戳，ttlSeconds 为绝对有效期。 */
export async function issueSession(
  secret: string,
  subject: string,
  ttlSeconds: number,
  nowMs: number,
): Promise<IssuedSession> {
  const issuedAt = Math.floor(nowMs / 1000)
  const payload: SessionPayload = {
    v: 1,
    sub: subject,
    iat: issuedAt,
    exp: issuedAt + ttlSeconds,
    jti: randomToken(16),
  }
  const payloadPart = base64UrlEncode(textEncoder.encode(JSON.stringify(payload)))
  const signature = await hmacSha256(secret, signable(payloadPart))
  return { token: `${SESSION_VERSION}.${payloadPart}.${base64UrlEncode(signature)}`, payload }
}

function isSessionPayload(value: unknown): value is SessionPayload {
  if (typeof value !== 'object' || value === null) return false
  const record = value as Record<string, unknown>
  return (
    record.v === 1 &&
    typeof record.sub === 'string' &&
    record.sub.length > 0 &&
    record.sub.length <= 64 &&
    typeof record.iat === 'number' &&
    Number.isFinite(record.iat) &&
    typeof record.exp === 'number' &&
    Number.isFinite(record.exp) &&
    typeof record.jti === 'string' &&
    record.jti.length > 0 &&
    record.jti.length <= 64
  )
}

/** 校验签名与有效期；任何异常都返回 null（不区分原因，避免给攻击者提示）。 */
export async function verifySession(
  secret: string,
  token: string,
  nowMs: number,
): Promise<SessionPayload | null> {
  const parts = token.split('.')
  if (parts.length !== 3) return null
  const [version, payloadPart, signaturePart] = parts
  if (version !== SESSION_VERSION || !payloadPart || !signaturePart) return null
  const expected = await hmacSha256(secret, signable(payloadPart))
  const expectedPart = base64UrlEncode(expected)
  if (!timingSafeEqualString(signaturePart, expectedPart)) return null
  const payloadBytes = base64UrlDecode(payloadPart)
  if (payloadBytes === null) return null
  let parsed: unknown
  try {
    parsed = JSON.parse(new TextDecoder().decode(payloadBytes))
  } catch {
    return null
  }
  if (!isSessionPayload(parsed)) return null
  const nowSeconds = Math.floor(nowMs / 1000)
  if (parsed.exp <= nowSeconds) return null
  if (parsed.iat > nowSeconds + 60) return null
  return parsed
}

/** 线上/本地会话 Cookie 字符串；Secure 由调用方按部署协议决定。 */
export function buildSessionCookie(
  name: string,
  token: string,
  ttlSeconds: number,
  secure: boolean,
): string {
  const attributes = [
    `${name}=${token}`,
    'Path=/',
    'HttpOnly',
    'SameSite=Strict',
    `Max-Age=${ttlSeconds}`,
  ]
  if (secure) attributes.push('Secure')
  return attributes.join('; ')
}

/** 失效 Cookie：Max-Age=0 立即过期，属性与签发时一致。 */
export function buildClearedSessionCookie(name: string, secure: boolean): string {
  const attributes = [`${name}=`, 'Path=/', 'HttpOnly', 'SameSite=Strict', 'Max-Age=0']
  if (secure) attributes.push('Secure')
  return attributes.join('; ')
}

/** 从 Cookie 头读取指定 Cookie；同名多值取最后一个（浏览器实际只发一个）。 */
export function readSessionCookie(cookieHeader: string | null, name: string): string | null {
  if (!cookieHeader) return null
  let found: string | null = null
  for (const part of cookieHeader.split(';')) {
    const separator = part.indexOf('=')
    if (separator < 0) continue
    const key = part.slice(0, separator).trim()
    if (key !== name) continue
    found = part.slice(separator + 1).trim()
  }
  return found && found.length > 0 ? found : null
}
