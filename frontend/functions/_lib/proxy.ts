/**
 * 私有 API 同域代理：会话校验 → 路径/方法/来源白名单 → 注入上游 Basic → 流式回传。
 */
import {
  PROXY_RATE_LIMIT,
  PROXY_RATE_WINDOW_MS,
  SESSION_RATE_LIMIT,
  SESSION_RATE_WINDOW_MS,
  type ServerConfig,
} from './config.ts'
import {
  ALLOWED_METHODS,
  forwardedRequestHeaders,
  hasClientHeader,
  isAllowedRequestTarget,
  isEventStreamResponse,
  isMutating,
  isSameOriginRequest,
  jsonResponse,
  methodNotAllowed,
  parseProxyTarget,
  proxyResponseHeaders,
  type ProxyTargetError,
} from './http.ts'
import { createRateLimiter, type RateLimiter } from './rate-limit.ts'
import { buildClearedSessionCookie, readSessionCookie, verifySession } from './session.ts'
import { callUpstream, isUpstreamConfigured } from './upstream.ts'

export interface ProxyDependencies {
  readonly proxyLimiter?: RateLimiter
  readonly sessionLimiter?: RateLimiter
}

const defaultProxyLimiter = createRateLimiter(PROXY_RATE_LIMIT, PROXY_RATE_WINDOW_MS, () => Date.now())
const defaultSessionLimiter = createRateLimiter(
  SESSION_RATE_LIMIT,
  SESSION_RATE_WINDOW_MS,
  () => Date.now(),
)

function unauthorized(config: ServerConfig): Response {
  return jsonResponse(
    401,
    { success: false, code: 'UNAUTHORIZED', message: '登录已失效，请重新登录' },
    { 'Set-Cookie': buildClearedSessionCookie(config.cookieName, config.secureCookies) },
  )
}

function tooManyRequests(retryAfterSeconds: number): Response {
  return jsonResponse(
    429,
    { success: false, code: 'RATE_LIMITED', message: '请求过于频繁，请稍后再试' },
    { 'Retry-After': String(retryAfterSeconds) },
  )
}

function targetError(error: ProxyTargetError): Response {
  return jsonResponse(error.status, {
    success: false,
    code: error.code,
    message: error.message,
  })
}

/** 主入口：任何一步不通过都在到达上游前返回。 */
export async function handleProxy(
  request: Request,
  config: ServerConfig,
  ip: string,
  dependencies: ProxyDependencies = {},
): Promise<Response> {
  if (!ALLOWED_METHODS.has(request.method)) return methodNotAllowed()

  // 生产只允许正式域名；预览域/任意绑定域不能碰私有 API。
  if (!isAllowedRequestTarget(request, config.allowedOrigins)) {
    return jsonResponse(403, {
      success: false,
      code: 'HOST_NOT_ALLOWED',
      message: '非授权域名',
    })
  }

  // 未配置受保护 Secret 的环境（含预览）一律拒绝，避免半配置状态泄露或开放代理。
  if (!isUpstreamConfigured(config)) {
    return jsonResponse(503, {
      success: false,
      code: 'SERVICE_UNAVAILABLE',
      message: '服务未完成安全配置，暂不可用',
    })
  }

  if (!isSameOriginRequest(request, config.allowedOrigins)) {
    return jsonResponse(403, {
      success: false,
      code: 'ORIGIN_REJECTED',
      message: '跨站请求被拒绝',
    })
  }
  if (isMutating(request.method) && !hasClientHeader(request)) {
    return jsonResponse(403, {
      success: false,
      code: 'CSRF_HEADER_MISSING',
      message: '缺少客户端校验头',
    })
  }

  const target = parseProxyTarget(new URL(request.url))
  if (!target.ok) return targetError(target)

  const sessionLimiter = dependencies.sessionLimiter ?? defaultSessionLimiter
  const sessionLimit = sessionLimiter.take(`session:${ip}`)
  if (!sessionLimit.allowed) return tooManyRequests(sessionLimit.retryAfterSeconds)

  const token = readSessionCookie(request.headers.get('Cookie'), config.cookieName)
  const session = token === null ? null : await verifySession(config.sessionSecret ?? '', token, config.now())
  if (session === null) return unauthorized(config)

  const proxyLimiter = dependencies.proxyLimiter ?? defaultProxyLimiter
  const proxyLimit = proxyLimiter.take(`proxy:${ip}`)
  if (!proxyLimit.allowed) return tooManyRequests(proxyLimit.retryAfterSeconds)

  const isHead = request.method === 'HEAD'
  const hasBody = !isHead && request.method !== 'GET' && request.method !== 'DELETE'
  let upstream: Response
  try {
    upstream = await callUpstream(config, target.pathAndQuery, {
      method: request.method,
      headers: forwardedRequestHeaders(request.headers),
      body: hasBody ? request.body : null,
      streaming: (request.headers.get('Accept') ?? '').includes('text/event-stream'),
      signal: request.signal,
    })
  } catch {
    return jsonResponse(502, {
      success: false,
      code: 'UPSTREAM_UNAVAILABLE',
      message: '后端暂时不可达，请稍后重试',
    })
  }

  // 上游跳转不回传（避免开放重定向与把浏览器带离固定后端）。
  if (upstream.status >= 300 && upstream.status < 400) {
    if (upstream.body !== null) {
      try {
        await upstream.body.cancel()
      } catch {
        // 忽略释放失败
      }
    }
    return jsonResponse(502, {
      success: false,
      code: 'UPSTREAM_REDIRECT',
      message: '后端返回了不允许的跳转',
    })
  }

  // 上游 401/403 只可能是代理凭据失效或后端拒绝；不向浏览器暴露 Basic 挑战。
  if (upstream.status === 401 || upstream.status === 403) {
    if (upstream.body !== null) {
      try {
        await upstream.body.cancel()
      } catch {
        // 忽略释放失败
      }
    }
    return jsonResponse(502, {
      success: false,
      code: 'UPSTREAM_AUTH_FAILED',
      message: '后端鉴权失败，请联系维护者',
    })
  }

  const isEventStream = isEventStreamResponse(upstream)
  const headers = proxyResponseHeaders(upstream.headers, isEventStream)
  if (isEventStream) {
    headers.set('Content-Type', 'text/event-stream; charset=utf-8')
  }
  return new Response(upstream.body, { status: upstream.status, headers })
}
