// @vitest-environment node
import { describe, expect, it } from 'vitest'
import { PRODUCTION_ORIGIN } from './config.ts'
import {
  forwardedRequestHeaders,
  isAllowedRequestTarget,
  isSameOriginRequest,
  parseProxyTarget,
  proxyResponseHeaders,
  readBodyWithLimit,
} from './http.ts'

function target(path: string): ReturnType<typeof parseProxyTarget> {
  return parseProxyTarget(new URL(`${PRODUCTION_ORIGIN}${path}`))
}

describe('代理路径白名单', () => {
  it('允许固定 /personal-kb/api/v1/ 路径与查询串', () => {
    const result = target('/personal-kb/api/v1/documents?page=1&limit=20')
    expect(result.ok).toBe(true)
    if (result.ok) {
      expect(result.pathAndQuery).toBe('/personal-kb/api/v1/documents?page=1&limit=20')
    }
  })

  it('拒绝前缀外路径（actuator、根、静态页、MCP）', () => {
    for (const path of [
      '/personal-kb/actuator/health',
      '/personal-kb/',
      '/personal-kb/index.html',
      '/personal-kb/api/v2/documents',
      '/mcp',
      '/api/v1/documents',
    ]) {
      const result = target(path)
      expect(result.ok, path).toBe(false)
      if (!result.ok) expect(result.status).toBe(404)
    }
  })

  it('拒绝编码斜杠、反斜杠与双斜杠；点段经 URL 规范化后不会逃出 API 前缀', () => {
    for (const path of [
      '/personal-kb/api/v1/%2e%2e/admin',
      '/personal-kb/api/v1/documents%2f..%2fadmin',
      '/personal-kb/api/v1/docs%5c..%5cadmin',
      '/personal-kb/api/v1//actuator',
    ]) {
      const result = target(path)
      expect(result.ok, path).toBe(false)
    }
    // URL 规范化把 /./ 折叠掉，最终仍在 API 前缀内，属于安全放行
    const normalized = target('/personal-kb/api/v1/./documents')
    expect(normalized.ok).toBe(true)
    // .. 规范化后跑出 /api/v1/ 前缀，被前缀检查拒绝
    expect(target('/personal-kb/api/v1/../admin').ok).toBe(false)
  })

  it('拒绝受限段名（管理端/actuator/swagger）', () => {
    for (const path of [
      '/personal-kb/api/v1/admin/users',
      '/personal-kb/api/v1/actuator',
      '/personal-kb/api/v1/swagger/index.html',
      '/personal-kb/api/v1/internal/status',
    ]) {
      const result = target(path)
      expect(result.ok, path).toBe(false)
      if (!result.ok) expect(result.status).toBe(403)
    }
  })

  it('拒绝超长路径与超长查询', () => {
    const longPath = `/personal-kb/api/v1/${'a'.repeat(2100)}`
    expect(target(longPath).ok).toBe(false)
    const longQuery = `/personal-kb/api/v1/documents?q=${'a'.repeat(4200)}`
    expect(target(longQuery).ok).toBe(false)
  })
})

describe('请求头过滤', () => {
  it('只转发白名单头，丢弃 Cookie/Authorization/Origin/Host/转发头', () => {
    const source = new Headers({
      Accept: 'application/json',
      'Content-Type': 'application/json',
      Cookie: '__Host-pkb_session=secret',
      Authorization: 'Basic from-client',
      Origin: 'https://evil.example',
      Host: 'evil.example',
      'X-Forwarded-For': '1.2.3.4',
      'X-Request-Id': 'req-123',
      'X-KB-Client': 'web',
    })
    const forwarded = forwardedRequestHeaders(source)
    expect(forwarded.get('Accept')).toBe('application/json')
    expect(forwarded.get('Content-Type')).toBe('application/json')
    expect(forwarded.get('X-Request-Id')).toBe('req-123')
    expect(forwarded.get('Cookie')).toBeNull()
    expect(forwarded.get('Authorization')).toBeNull()
    expect(forwarded.get('Origin')).toBeNull()
    expect(forwarded.get('Host')).toBeNull()
    expect(forwarded.get('X-Forwarded-For')).toBeNull()
    expect(forwarded.get('X-KB-Client')).toBeNull()
  })

  it('非法 X-Request-Id 丢弃', () => {
    const headers = forwardedRequestHeaders(new Headers({ 'X-Request-Id': 'bad id with spaces' }))
    expect(headers.get('X-Request-Id')).toBeNull()
  })
})

describe('响应头过滤', () => {
  it('丢弃 Set-Cookie/CORS/Server，加入 no-store 与安全头', () => {
    const upstream = new Headers({
      'Content-Type': 'application/json',
      'Set-Cookie': 'upstream=leak',
      'Access-Control-Allow-Origin': '*',
      Server: 'nginx/1.24.0',
      'Content-Disposition': 'attachment; filename="history.md"',
    })
    const headers = proxyResponseHeaders(upstream, false)
    expect(headers.get('Content-Type')).toBe('application/json')
    expect(headers.get('Content-Disposition')).toContain('history.md')
    expect(headers.get('Set-Cookie')).toBeNull()
    expect(headers.get('Access-Control-Allow-Origin')).toBeNull()
    expect(headers.get('Server')).toBeNull()
    expect(headers.get('Cache-Control')).toBe('no-store')
    expect(headers.get('X-Content-Type-Options')).toBe('nosniff')
    expect(headers.get('X-Frame-Options')).toBe('DENY')
  })

  it('SSE 使用 no-transform 与禁缓冲提示', () => {
    const headers = proxyResponseHeaders(new Headers({ 'Content-Type': 'text/event-stream' }), true)
    expect(headers.get('Cache-Control')).toContain('no-transform')
    expect(headers.get('X-Accel-Buffering')).toBe('no')
  })
})

describe('同源与 CSRF 判定', () => {
  it('Origin 精确匹配 + Sec-Fetch-Site same-origin 才放行', () => {
    const allowed = new Request(`${PRODUCTION_ORIGIN}/api/session`, {
      headers: { Origin: PRODUCTION_ORIGIN, 'Sec-Fetch-Site': 'same-origin' },
    })
    expect(isSameOriginRequest(allowed, [PRODUCTION_ORIGIN])).toBe(true)
  })

  it('拒绝其他 Origin 与 cross-site', () => {
    const badOrigin = new Request(`${PRODUCTION_ORIGIN}/api/session`, {
      headers: { Origin: 'https://evil.example' },
    })
    expect(isSameOriginRequest(badOrigin, [PRODUCTION_ORIGIN])).toBe(false)
    const crossSite = new Request(`${PRODUCTION_ORIGIN}/api/session`, {
      headers: { Origin: PRODUCTION_ORIGIN, 'Sec-Fetch-Site': 'cross-site' },
    })
    expect(isSameOriginRequest(crossSite, [PRODUCTION_ORIGIN])).toBe(false)
  })

  it('请求 URL origin 必须是正式域名：拒绝 pages.dev 预览域', () => {
    const production = new Request(`${PRODUCTION_ORIGIN}/api/session`)
    expect(isAllowedRequestTarget(production, [PRODUCTION_ORIGIN])).toBe(true)
    const preview = new Request('https://preview-123.personal-kb-web.pages.dev/api/session', {
      headers: { Origin: PRODUCTION_ORIGIN },
    })
    expect(isAllowedRequestTarget(preview, [PRODUCTION_ORIGIN])).toBe(false)
    const custom = new Request('https://evil.example/api/session')
    expect(isAllowedRequestTarget(custom, [PRODUCTION_ORIGIN])).toBe(false)
  })

  it('无 Origin 的同源 GET（图片/下载）仍按 URL origin 放行', () => {
    const image = new Request(`${PRODUCTION_ORIGIN}/personal-kb/api/v1/memos/m/images/i`, {
      headers: { 'Sec-Fetch-Site': 'same-origin' },
    })
    expect(isSameOriginRequest(image, [PRODUCTION_ORIGIN])).toBe(true)
    expect(isAllowedRequestTarget(image, [PRODUCTION_ORIGIN])).toBe(true)
  })
})

describe('登录请求体流式限长', () => {
  it('未声明 Content-Length 时按实际字节计数，超过 4096 即失败', async () => {
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new Uint8Array(4096).fill(65))
        controller.enqueue(new Uint8Array(4096).fill(66))
        controller.close()
      },
    })
    const request = new Request(`${PRODUCTION_ORIGIN}/api/session`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: stream,
      duplex: 'half',
    } as RequestInit & { duplex: 'half' })
    const result = await readBodyWithLimit(request, 4096)
    expect(result.ok).toBe(false)
    if (!result.ok) expect(result.reason).toBe('too_large')
  })

  it('超过上限后不等待流结束：保持打开的上游流也立即返回', async () => {
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new Uint8Array(4097).fill(65))
        // 故意不 close：若实现继续读到结束，本用例会超时失败
      },
    })
    const request = new Request(`${PRODUCTION_ORIGIN}/api/session`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: stream,
      duplex: 'half',
    } as RequestInit & { duplex: 'half' })
    const result = await readBodyWithLimit(request, 4096)
    expect(result.ok).toBe(false)
    if (!result.ok) expect(result.reason).toBe('too_large')
  })

  it('恰好 4096 字节不误判为超限', async () => {
    const stream = new ReadableStream<Uint8Array>({
      start(controller) {
        controller.enqueue(new Uint8Array(4096).fill(65))
        controller.close()
      },
    })
    const request = new Request(`${PRODUCTION_ORIGIN}/api/session`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: stream,
      duplex: 'half',
    } as RequestInit & { duplex: 'half' })
    const result = await readBodyWithLimit(request, 4096)
    expect(result.ok).toBe(true)
    if (result.ok) expect(result.text.length).toBe(4096)
  })

  it('声明的 Content-Length 超限时提前拒绝，不读取 body', async () => {
    const request = new Request(`${PRODUCTION_ORIGIN}/api/session`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Content-Length': '5000' },
    })
    const result = await readBodyWithLimit(request, 4096)
    expect(result.ok).toBe(false)
    if (!result.ok) expect(result.reason).toBe('too_large')
  })
})
