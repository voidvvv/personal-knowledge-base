// @vitest-environment node
import { describe, expect, it } from 'vitest'
import { handleSession } from './auth.ts'
import { PRODUCTION_ORIGIN, type ServerConfig } from './config.ts'
import { createRateLimiter } from './rate-limit.ts'
import { readSessionCookie, verifySession } from './session.ts'
import {
  makeConfig,
  makeRequest,
  sessionCookieHeader,
  TEST_NOW,
  TEST_PASSWORD,
  TEST_SECRET,
} from './test-helpers.ts'

const LOGIN_PATH = '/api/session'
const NEW_LOGIN_PASSWORD = 'mobile-friendly-pass'

function loginBody(username: string, password: string): string {
  return JSON.stringify({ username, password })
}

function loginDependencies(): {
  loginLimiter: ReturnType<typeof createRateLimiter>
  sessionLimiter: ReturnType<typeof createRateLimiter>
} {
  return {
    loginLimiter: createRateLimiter(100, 60_000, () => 0),
    sessionLimiter: createRateLimiter(100, 60_000, () => 0),
  }
}

async function postLogin(
  config: ServerConfig,
  password: string,
  ip = '1.2.3.4',
): Promise<Response> {
  const request = await makeRequest(config, LOGIN_PATH, {
    method: 'POST',
    body: loginBody('kb', password),
    headers: { 'Content-Type': 'application/json' },
    withSession: false,
  })
  return handleSession(request, config, ip, loginDependencies())
}

describe('登录会话端点：登录', () => {
  it('正确凭据：常量时间比较通过，签发 __Host- HttpOnly Secure 会话 Cookie', async () => {
    const config = makeConfig()
    const request = await makeRequest(config, LOGIN_PATH, {
      method: 'POST',
      body: loginBody('kb', TEST_PASSWORD),
      headers: { 'Content-Type': 'application/json' },
      withSession: false,
    })
    const response = await handleSession(request, config, '1.2.3.4', {
      loginLimiter: createRateLimiter(5, 60_000, () => 0),
      sessionLimiter: createRateLimiter(60, 60_000, () => 0),
    })
    expect(response.status).toBe(200)
    const body = await response.json()
    expect(body).toMatchObject({ authenticated: true, success: true })
    expect(JSON.stringify(body)).not.toContain(TEST_PASSWORD)
    const cookies = response.headers.getSetCookie()
    expect(cookies).toHaveLength(1)
    const cookie = cookies[0] ?? ''
    expect(cookie).toContain('__Host-pkb_session=')
    expect(cookie).toContain('HttpOnly')
    expect(cookie).toContain('Secure')
    expect(cookie).toContain('SameSite=Strict')
    expect(cookie).toContain('Path=/')
    const token = readSessionCookie(cookie, config.cookieName)
    expect(token).not.toBeNull()
    const verified = token === null ? null : await verifySession(TEST_SECRET, token, TEST_NOW)
    expect(verified?.sub).toBe('kb')
  })

  it('错误口令或错误用户名：401，不签发 Cookie，不回显口令', async () => {
    const config = makeConfig()
    for (const body of [loginBody('kb', 'wrong-password'), loginBody('other', TEST_PASSWORD)]) {
      const request = await makeRequest(config, LOGIN_PATH, {
        method: 'POST',
        body,
        headers: { 'Content-Type': 'application/json' },
        withSession: false,
      })
      const response = await handleSession(request, config, '1.2.3.4', {
        loginLimiter: createRateLimiter(5, 60_000, () => 0),
        sessionLimiter: createRateLimiter(60, 60_000, () => 0),
      })
      expect(response.status).toBe(401)
      expect(response.headers.getSetCookie()).toHaveLength(0)
      const responseBody = JSON.stringify(await response.json())
      expect(responseBody).toContain('用户名或密码不正确')
      expect(responseBody).not.toContain('wrong-password')
    }
  })

  it('未配置 Secret/口令：503 fail closed', async () => {
    const config = makeConfig({ secret: null, password: null })
    const request = await makeRequest(config, LOGIN_PATH, {
      method: 'POST',
      body: loginBody('kb', TEST_PASSWORD),
      headers: { 'Content-Type': 'application/json' },
      withSession: false,
    })
    const response = await handleSession(request, config, '1.2.3.4')
    expect(response.status).toBe(503)
  })

  it('非 JSON / 缺自定义头 / 跨站 Origin / 超大请求体全部拒绝', async () => {
    const config = makeConfig()
    const base = {
      method: 'POST',
      body: loginBody('kb', TEST_PASSWORD),
      withSession: false,
    }
    const form = await makeRequest(config, LOGIN_PATH, {
      ...base,
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    })
    expect((await handleSession(form, config, '1.2.3.4')).status).toBe(415)

    const noHeader = await makeRequest(config, LOGIN_PATH, {
      ...base,
      headers: { 'Content-Type': 'application/json' },
      withClientHeader: false,
    })
    expect((await handleSession(noHeader, config, '1.2.3.4')).status).toBe(403)

    const crossSite = await makeRequest(config, LOGIN_PATH, {
      ...base,
      headers: { 'Content-Type': 'application/json' },
      origin: 'https://evil.example',
    })
    expect((await handleSession(crossSite, config, '1.2.3.4')).status).toBe(403)

    const huge = await makeRequest(config, LOGIN_PATH, {
      method: 'POST',
      body: 'x'.repeat(5000),
      headers: { 'Content-Type': 'application/json' },
      withSession: false,
    })
    expect((await handleSession(huge, config, '1.2.3.4')).status).toBe(413)
  })

  it('未声明 Content-Length 的流式请求体超过 4096 字节：413', async () => {
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new Uint8Array(4096).fill(65))
        controller.enqueue(new Uint8Array(4096).fill(66))
        controller.close()
      },
    })
    const request = new Request(`${PRODUCTION_ORIGIN}${LOGIN_PATH}`, {
      method: 'POST',
      headers: {
        Origin: PRODUCTION_ORIGIN,
        'Sec-Fetch-Site': 'same-origin',
        'X-KB-Client': 'web',
        'Content-Type': 'application/json',
      },
      body: stream,
      duplex: 'half',
    } as RequestInit & { duplex: 'half' })
    const config = makeConfig()
    const response = await handleSession(request, config, '1.2.3.4')
    expect(response.status).toBe(413)
  })

  it('Pages 预览域（pages.dev）不能登录或读会话，即使伪造成正式 Origin', async () => {
    const config = makeConfig()
    const preview = 'https://abc123.personal-kb-web.pages.dev'
    const login = await makeRequest(config, LOGIN_PATH, {
      method: 'POST',
      body: loginBody('kb', TEST_PASSWORD),
      headers: { 'Content-Type': 'application/json' },
      withSession: false,
      urlOrigin: preview,
    })
    const loginResponse = await handleSession(login, config, '1.2.3.4')
    expect(loginResponse.status).toBe(403)
    expect(await loginResponse.json()).toMatchObject({ code: 'HOST_NOT_ALLOWED' })

    const status = await makeRequest(config, LOGIN_PATH, {
      withSession: false,
      urlOrigin: preview,
    })
    expect((await handleSession(status, config, '1.2.3.4')).status).toBe(403)
  })

  it('登录限速：超过窗口后 429', async () => {
    const config = makeConfig()
    const loginLimiter = createRateLimiter(1, 60_000, () => 0)
    const dependencies = { loginLimiter, sessionLimiter: createRateLimiter(60, 60_000, () => 0) }
    const first = await handleSession(
      await makeRequest(config, LOGIN_PATH, {
        method: 'POST',
        body: loginBody('kb', 'wrong'),
        headers: { 'Content-Type': 'application/json' },
        withSession: false,
      }),
      config,
      '9.9.9.9',
      dependencies,
    )
    expect(first.status).toBe(401)
    const second = await handleSession(
      await makeRequest(config, LOGIN_PATH, {
        method: 'POST',
        body: loginBody('kb', 'wrong'),
        headers: { 'Content-Type': 'application/json' },
        withSession: false,
      }),
      config,
      '9.9.9.9',
      dependencies,
    )
    expect(second.status).toBe(429)
    expect(second.headers.get('retry-after')).not.toBeNull()
  })
})

describe('登录会话端点：独立登录口令', () => {
  it('设置 PKB_LOGIN_PASSWORD 后只接受新口令，旧上游口令 401，且不回显口令', async () => {
    const config = makeConfig({ loginPassword: NEW_LOGIN_PASSWORD })
    const accepted = await postLogin(config, NEW_LOGIN_PASSWORD)
    expect(accepted.status).toBe(200)
    const cookies = accepted.headers.getSetCookie()
    expect(cookies).toHaveLength(1)
    const cookie = cookies[0] ?? ''
    expect(cookie).toContain('__Host-pkb_session=')
    expect(cookie).not.toContain(NEW_LOGIN_PASSWORD)
    const acceptedBody = JSON.stringify(await accepted.json())
    expect(acceptedBody).not.toContain(NEW_LOGIN_PASSWORD)
    expect(acceptedBody).not.toContain(TEST_PASSWORD)

    const old = await postLogin(config, TEST_PASSWORD)
    expect(old.status).toBe(401)
    expect(old.headers.getSetCookie()).toHaveLength(0)
    expect(JSON.stringify(await old.json())).toContain('用户名或密码不正确')
  })

  it('未设置或仅空白独立口令时继续使用现有上游口令', async () => {
    const configs = [
      makeConfig(),
      makeConfig({ loginPassword: '' }),
      makeConfig({ loginPassword: '   ' }),
      makeConfig({ loginPassword: '\t\r\n' }),
    ]
    for (const config of configs) {
      const response = await postLogin(config, TEST_PASSWORD)
      expect(response.status).toBe(200)
    }
  })

  it('独立口令首尾空白被忽略；空/纯空白输入不能登录', async () => {
    const config = makeConfig({ loginPassword: '  mobile-pass  ' })
    expect((await postLogin(config, 'mobile-pass')).status).toBe(200)
    expect((await postLogin(config, '  mobile-pass  ')).status).toBe(401)
    expect((await postLogin(config, '')).status).toBe(400)

    const blankConfig = makeConfig({ loginPassword: '   ' })
    expect((await postLogin(blankConfig, '   ')).status).toBe(401)
    expect((await postLogin(blankConfig, '')).status).toBe(400)
    expect((await postLogin(blankConfig, TEST_PASSWORD)).status).toBe(200)
  })

  it('只有独立登录口令、上游凭据缺失：503 fail closed', async () => {
    const config = makeConfig({ password: null, loginPassword: NEW_LOGIN_PASSWORD })
    const response = await postLogin(config, NEW_LOGIN_PASSWORD)
    expect(response.status).toBe(503)
  })
})

describe('登录会话端点：状态与退出', () => {
  it('未登录 GET 返回 authenticated=false，且没有 Cookie 时不重复下发清除头', async () => {
    const config = makeConfig()
    const request = await makeRequest(config, LOGIN_PATH, { withSession: false })
    const response = await handleSession(request, config, '1.2.3.4')
    expect(response.status).toBe(200)
    expect(await response.json()).toMatchObject({ authenticated: false })
    expect(response.headers.getSetCookie()).toHaveLength(0)
  })

  it('有效会话 GET 返回 authenticated=true 与过期时间', async () => {
    const config = makeConfig()
    const request = await makeRequest(config, LOGIN_PATH)
    const response = await handleSession(request, config, '1.2.3.4')
    expect(response.status).toBe(200)
    const body = (await response.json()) as { authenticated?: boolean; expiresAt?: unknown }
    expect(body.authenticated).toBe(true)
    expect(typeof body.expiresAt).toBe('string')
  })

  it('篡改会话 GET 返回 false 并清除 Cookie', async () => {
    const config = makeConfig()
    const cookie = await sessionCookieHeader(config)
    const request = new Request('https://kb.zhaoruixi.com/api/session', {
      headers: { Cookie: `${cookie}x` },
    })
    const response = await handleSession(request, config, '1.2.3.4')
    expect(await response.json()).toMatchObject({ authenticated: false })
    expect(response.headers.get('set-cookie')).toContain('Max-Age=0')
  })

  it('退出登录：清 Cookie + Clear-Site-Data', async () => {
    const config = makeConfig()
    const request = await makeRequest(config, LOGIN_PATH, { method: 'DELETE' })
    const response = await handleSession(request, config, '1.2.3.4')
    expect(response.status).toBe(200)
    expect(response.headers.get('set-cookie')).toContain('Max-Age=0')
    expect(response.headers.get('clear-site-data')).toContain('cache')
    expect(response.headers.get('clear-site-data')).toContain('storage')
  })

  it('退出登录缺自定义头 403', async () => {
    const config = makeConfig()
    const request = await makeRequest(config, LOGIN_PATH, {
      method: 'DELETE',
      withClientHeader: false,
    })
    const response = await handleSession(request, config, '1.2.3.4')
    expect(response.status).toBe(403)
  })
})
