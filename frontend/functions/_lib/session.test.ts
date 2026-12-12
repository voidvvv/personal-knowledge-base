// @vitest-environment node
import { describe, expect, it } from 'vitest'
import {
  buildClearedSessionCookie,
  buildSessionCookie,
  issueSession,
  readSessionCookie,
  verifySession,
} from './session.ts'
import { PRODUCTION_SESSION_COOKIE, DEV_SESSION_COOKIE } from './config.ts'
import { TEST_NOW, TEST_SECRET } from './test-helpers.ts'

describe('session 签名与有效期', () => {
  it('签发后可验证，payload 字段完整', async () => {
    const issued = await issueSession(TEST_SECRET, 'kb', 3600, TEST_NOW)
    const verified = await verifySession(TEST_SECRET, issued.token, TEST_NOW + 1000)
    expect(verified).not.toBeNull()
    expect(verified?.sub).toBe('kb')
    expect(verified?.iat).toBe(Math.floor(TEST_NOW / 1000))
    expect(verified?.exp).toBe(Math.floor(TEST_NOW / 1000) + 3600)
    expect(verified?.jti.length).toBeGreaterThan(10)
  })

  it('篡改签名、payload 或用错密钥都验证失败', async () => {
    const issued = await issueSession(TEST_SECRET, 'kb', 3600, TEST_NOW)
    const [version, payload, signature] = issued.token.split('.')
    expect(await verifySession(TEST_SECRET, `${version}.${payload}.${signature}x`, TEST_NOW)).toBeNull()
    expect(await verifySession(TEST_SECRET, `${version}.${payload}x.${signature}`, TEST_NOW)).toBeNull()
    expect(await verifySession(`${TEST_SECRET}-other`, issued.token, TEST_NOW)).toBeNull()
    expect(await verifySession(TEST_SECRET, 'not-a-token', TEST_NOW)).toBeNull()
  })

  it('过期即失败，边界 exp 等于当前秒失败', async () => {
    const issued = await issueSession(TEST_SECRET, 'kb', 60, TEST_NOW)
    expect(await verifySession(TEST_SECRET, issued.token, TEST_NOW + 59_000)).not.toBeNull()
    expect(await verifySession(TEST_SECRET, issued.token, TEST_NOW + 60_000)).toBeNull()
  })

  it('拒绝未来签发时间（时钟回拨伪造）', async () => {
    const issued = await issueSession(TEST_SECRET, 'kb', 3600, TEST_NOW + 120_000)
    expect(await verifySession(TEST_SECRET, issued.token, TEST_NOW)).toBeNull()
  })
})

describe('会话 Cookie 属性', () => {
  it('线上 __Host- Cookie：Secure/HttpOnly/SameSite=Strict/Path=/，无 Domain', () => {
    const cookie = buildSessionCookie(PRODUCTION_SESSION_COOKIE, 'v1.a.b', 3600, true)
    expect(cookie.startsWith(`${PRODUCTION_SESSION_COOKIE}=`)).toBe(true)
    expect(cookie).toContain('Path=/')
    expect(cookie).toContain('HttpOnly')
    expect(cookie).toContain('SameSite=Strict')
    expect(cookie).toContain('Max-Age=3600')
    expect(cookie).toContain('Secure')
    expect(cookie.toLowerCase()).not.toContain('domain=')
  })

  it('本地 dev 使用普通 Cookie 名且不带 Secure', () => {
    const cookie = buildSessionCookie(DEV_SESSION_COOKIE, 'v1.a.b', 120, false)
    expect(cookie.startsWith(`${DEV_SESSION_COOKIE}=`)).toBe(true)
    expect(cookie).not.toContain('Secure')
  })

  it('清除 Cookie 立即过期且保留安全属性', () => {
    const cookie = buildClearedSessionCookie(PRODUCTION_SESSION_COOKIE, true)
    expect(cookie).toContain('Max-Age=0')
    expect(cookie).toContain('HttpOnly')
    expect(cookie).toContain('Secure')
  })

  it('只读取指定 Cookie 名，忽略其他值', () => {
    expect(readSessionCookie('a=1; pkb_session=token; b=2', 'pkb_session')).toBe('token')
    expect(readSessionCookie('pkb_session=token', 'other')).toBeNull()
    expect(readSessionCookie(null, 'pkb_session')).toBeNull()
    expect(readSessionCookie('pkb_session=', 'pkb_session')).toBeNull()
  })
})
