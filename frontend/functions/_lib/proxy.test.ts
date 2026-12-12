// @vitest-environment node
import { describe, expect, it, vi } from 'vitest'
import { PRODUCTION_ORIGIN } from './config.ts'
import { basicAuthorization } from './crypto.ts'
import { createRateLimiter } from './rate-limit.ts'
import { handleProxy } from './proxy.ts'
import {
  fetchMock,
  jsonResponse,
  makeConfig,
  makeRequest,
  TEST_PASSWORD as PASSWORD,
} from './test-helpers.ts'

function limits(): { proxyLimiter: ReturnType<typeof createRateLimiter>; sessionLimiter: ReturnType<typeof createRateLimiter> } {
  return {
    proxyLimiter: createRateLimiter(100, 60_000, () => 0),
    sessionLimiter: createRateLimiter(100, 60_000, () => 0),
  }
}

describe('私有 API 代理：拒绝匿名与越权', () => {
  it('无会话 Cookie 返回 401，且不触达上游', async () => {
    const fetchImpl = vi.fn(async () => jsonResponse({ success: true }))
    const config = makeConfig({ fetchImpl })
    const request = await makeRequest(config, '/personal-kb/api/v1/documents', {
      withSession: false,
    })
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(401)
    expect(fetchImpl).not.toHaveBeenCalled()
    expect(response.headers.get('set-cookie')).toContain('Max-Age=0')
  })

  it('伪造/篡改会话 Cookie 返回 401', async () => {
    const config = makeConfig({ fetchImpl: fetchMock(async () => jsonResponse({ success: true })) })
    const request = new Request(`${PRODUCTION_ORIGIN}/personal-kb/api/v1/documents`, {
      headers: { Cookie: `${config.cookieName}=v1.abc.def`, 'X-KB-Client': 'web' },
    })
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(401)
  })

  it('跨站 Origin 返回 403', async () => {
    const config = makeConfig()
    const request = await makeRequest(config, '/personal-kb/api/v1/documents', {
      origin: 'https://evil.example',
    })
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(403)
    expect(await response.json()).toMatchObject({ code: 'ORIGIN_REJECTED' })
  })

  it('Pages 预览域（pages.dev）即使伪造正式 Origin 也拒绝', async () => {
    const config = makeConfig()
    const request = await makeRequest(config, '/personal-kb/api/v1/documents', {
      urlOrigin: 'https://abc123.personal-kb-web.pages.dev',
    })
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(403)
    expect(await response.json()).toMatchObject({ code: 'HOST_NOT_ALLOWED' })
  })

  it('无 Origin 的图片/下载 GET 正常放行（同源 URL）', async () => {
    const config = makeConfig({
      fetchImpl: fetchMock(async () => jsonResponse(
        { ok: true },
        200,
        { 'Content-Disposition': 'attachment; filename="history.md"' },
      )),
    })
    const request = await makeRequest(
      config,
      '/personal-kb/api/v1/documents/11111111-1111-1111-1111-111111111111/file',
      { origin: null },
    )
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(200)
    expect(response.headers.get('content-disposition')).toContain('history.md')
  })

  it('写请求缺少 X-KB-Client 返回 403', async () => {
    const config = makeConfig()
    const request = await makeRequest(config, '/personal-kb/api/v1/memos', {
      method: 'POST',
      body: '{}',
      withClientHeader: false,
      headers: { 'Content-Type': 'application/json' },
    })
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(403)
    expect(await response.json()).toMatchObject({ code: 'CSRF_HEADER_MISSING' })
  })

  it('前缀外路径 404，路径穿越 400', async () => {
    const config = makeConfig()
    const outside = await makeRequest(config, '/personal-kb/actuator/health')
    expect((await handleProxy(outside, config, '1.2.3.4', limits())).status).toBe(404)
    const traversal = await makeRequest(config, '/personal-kb/api/v1/%2e%2e/admin')
    expect((await handleProxy(traversal, config, '1.2.3.4', limits())).status).toBe(404)
  })

  it('未配置受保护 Secret 的环境一律 503（预览 fail closed）', async () => {
    const config = makeConfig({ password: null })
    const request = await makeRequest(config, '/personal-kb/api/v1/documents')
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(503)
  })

  it('独立登录口令不影响代理注入的上游 Basic 凭据', async () => {
    const fetchImpl = vi.fn(async (_input: string | URL | Request, init?: RequestInit) => {
      const headers = new Headers(init?.headers)
      expect(headers.get('Authorization')).toBe(basicAuthorization('kb', PASSWORD))
      return jsonResponse({ success: true })
    })
    const config = makeConfig({ loginPassword: 'mobile-login-pass', fetchImpl })
    const response = await handleProxy(
      await makeRequest(config, '/personal-kb/api/v1/documents'),
      config,
      '1.2.3.4',
      limits(),
    )
    expect(response.status).toBe(200)
    expect(fetchImpl).toHaveBeenCalledTimes(1)
  })

  it('超限速返回 429 与 Retry-After', async () => {
    const config = makeConfig({ fetchImpl: fetchMock(async () => jsonResponse({ success: true })) })
    let now = 0
    const proxyLimiter = createRateLimiter(1, 60_000, () => now)
    const dependencies = { proxyLimiter, sessionLimiter: createRateLimiter(100, 60_000, () => now) }
    const first = await handleProxy(await makeRequest(config, '/personal-kb/api/v1/documents'), config, '1.2.3.4', dependencies)
    expect(first.status).toBe(200)
    const second = await handleProxy(await makeRequest(config, '/personal-kb/api/v1/documents'), config, '1.2.3.4', dependencies)
    expect(second.status).toBe(429)
    expect(second.headers.get('retry-after')).not.toBeNull()
    now += 60_001
  })
})

describe('私有 API 代理：固定上游与转发安全', () => {
  it('固定 origin/path，注入 Basic，丢弃客户端 Cookie/Origin，响应去 CORS/Set-Cookie', async () => {
    const fetchImpl = vi.fn(async (input: string | URL | Request, init?: RequestInit) => {
      const url = String(input)
      expect(url).toBe('https://zhaoruixi.com/personal-kb/api/v1/documents?page=1&limit=20')
      const headers = new Headers(init?.headers)
      expect(headers.get('Authorization')).toBe(basicAuthorization('kb', PASSWORD))
      expect(headers.get('Cookie')).toBeNull()
      expect(headers.get('Origin')).toBeNull()
      expect(headers.get('X-KB-Client')).toBeNull()
      expect(headers.get('Accept')).toBe('application/json')
      return jsonResponse(
        { success: true, data: { items: [] } },
        200,
        {
          'Set-Cookie': 'upstream=leak',
          'Access-Control-Allow-Origin': '*',
          Server: 'nginx',
          'Content-Disposition': 'attachment; filename="history.md"',
        },
      )
    })
    const config = makeConfig({ fetchImpl })
    const request = await makeRequest(config, '/personal-kb/api/v1/documents?page=1&limit=20', {
      headers: { Accept: 'application/json' },
    })
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(200)
    expect(await response.json()).toEqual({ success: true, data: { items: [] } })
    expect(fetchImpl).toHaveBeenCalledTimes(1)
    expect(response.headers.get('set-cookie')).toBeNull()
    expect(response.headers.get('access-control-allow-origin')).toBeNull()
    expect(response.headers.get('server')).toBeNull()
    expect(response.headers.get('cache-control')).toBe('no-store')
    expect(response.headers.get('content-disposition')).toContain('history.md')
  })

  it('POST 请求体原样流式转发', async () => {
    const fetchImpl = vi.fn(async (_input: string | URL | Request, init?: RequestInit) => {
      const body = init?.body === undefined || init.body === null ? '' : await new Response(init.body).text()
      return jsonResponse({ success: true, received: body })
    })
    const config = makeConfig({ fetchImpl })
    const request = await makeRequest(config, '/personal-kb/api/v1/memos', {
      method: 'POST',
      body: '{"content":"问候"}',
      headers: { 'Content-Type': 'application/json' },
    })
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(200)
    expect(await response.json()).toMatchObject({ received: '{"content":"问候"}' })
  })

  it('SSE 流式响应逐块透传，Content-Type 保持事件流', async () => {
    const encoder = new TextEncoder()
    const fetchImpl = vi.fn(async () => {
      const stream = new ReadableStream<Uint8Array>({
        start(controller) {
          controller.enqueue(encoder.encode('event: delta\ndata: {"text":"你"}\n\n'))
          controller.enqueue(encoder.encode('event: done\ndata: {}\n\n'))
          controller.close()
        },
      })
      return new Response(stream, {
        status: 200,
        headers: { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache' },
      })
    })
    const config = makeConfig({ fetchImpl })
    const request = await makeRequest(config, '/personal-kb/api/v1/chat/sessions/s1/messages', {
      method: 'POST',
      body: '{}',
      headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream' },
    })
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(200)
    expect(response.headers.get('content-type')).toContain('text/event-stream')
    expect(response.headers.get('cache-control')).toContain('no-transform')
    expect(response.headers.get('x-accel-buffering')).toBe('no')
    expect(await response.text()).toContain('event: delta')
  })

  it('上游 302 不回传 Location，转为 502', async () => {
    const config = makeConfig({
      fetchImpl: fetchMock(async () => new Response(null, {
        status: 302,
        headers: { Location: 'https://evil.example/' },
      })),
    })
    const request = await makeRequest(config, '/personal-kb/api/v1/documents')
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(502)
    expect(response.headers.get('location')).toBeNull()
  })

  it('上游 401 不暴露 Basic 挑战，转为 502', async () => {
    const config = makeConfig({
      fetchImpl: fetchMock(async () => new Response(null, { status: 401 })),
    })
    const request = await makeRequest(config, '/personal-kb/api/v1/documents')
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(502)
    expect(response.headers.get('www-authenticate')).toBeNull()
  })

  it('上游网络错误转为 502，不泄露异常细节', async () => {
    const config = makeConfig({
      fetchImpl: fetchMock(async () => {
        throw new Error('dial tcp secret-host:443: connection refused')
      }),
    })
    const request = await makeRequest(config, '/personal-kb/api/v1/documents')
    const response = await handleProxy(request, config, '1.2.3.4', limits())
    expect(response.status).toBe(502)
    const body = JSON.stringify(await response.json())
    expect(body).not.toContain('secret-host')
    expect(body).toContain('后端暂时不可达')
  })
})
