/**
 * 登录会话端点（同域 /api/session）：
 * GET 查询状态、POST 登录、DELETE 退出。
 *
 * 网页登录口令优先取 Cloudflare Secret `PKB_LOGIN_PASSWORD`（加密存储、可自行轮换），
 * 未设置时回退到与 nginx Basic 同一份的上游凭据 `PKB_UPSTREAM_PASSWORD`。POST 只在
 * Worker 内存里做常量时间比较，成功后只签发 HMAC 会话 Cookie；口令不入 Cookie/日志/
 * 存储，也不转交上游。代理请求始终使用 `PKB_UPSTREAM_PASSWORD`，与登录口令解耦。
 */
import {
  LOGIN_RATE_LIMIT,
  LOGIN_RATE_WINDOW_MS,
  MAX_LOGIN_BODY_BYTES,
  SESSION_RATE_LIMIT,
  SESSION_RATE_WINDOW_MS,
  type ServerConfig,
} from './config.ts'
import {
  hasClientHeader,
  isAllowedRequestTarget,
  isJsonContentType,
  isMutating,
  isSameOriginRequest,
  jsonResponse,
  methodNotAllowed,
  readBodyWithLimit,
  type HeaderInput,
} from './http.ts'
import { createRateLimiter, type RateLimiter } from './rate-limit.ts'
import {
  buildClearedSessionCookie,
  buildSessionCookie,
  issueSession,
  readSessionCookie,
  verifySession,
} from './session.ts'
import { timingSafeEqualString } from './crypto.ts'
import { isUpstreamConfigured } from './upstream.ts'

export interface AuthDependencies {
  readonly loginLimiter?: RateLimiter
  readonly sessionLimiter?: RateLimiter
}

const defaultLoginLimiter = createRateLimiter(LOGIN_RATE_LIMIT, LOGIN_RATE_WINDOW_MS, () => Date.now())
const defaultSessionLimiter = createRateLimiter(
  SESSION_RATE_LIMIT,
  SESSION_RATE_WINDOW_MS,
  () => Date.now(),
)

interface LoginInput {
  readonly username: string
  readonly password: string
}

function parseLoginInput(raw: string): LoginInput | null {
  let value: unknown
  try {
    value = JSON.parse(raw)
  } catch {
    return null
  }
  if (typeof value !== 'object' || value === null) return null
  const record = value as Record<string, unknown>
  const { username, password } = record
  if (typeof username !== 'string' || typeof password !== 'string') return null
  const trimmedUsername = username.trim()
  if (trimmedUsername.length < 1 || trimmedUsername.length > 64) return null
  if (password.length < 1 || password.length > 256) return null
  return { username: trimmedUsername, password }
}

async function handleLogin(
  request: Request,
  config: ServerConfig,
  ip: string,
  limiter: RateLimiter,
): Promise<Response> {
  if (!isSameOriginRequest(request, config.allowedOrigins)) {
    return jsonResponse(403, {
      success: false,
      code: 'ORIGIN_REJECTED',
      message: '跨站请求被拒绝',
    })
  }
  if (!hasClientHeader(request)) {
    return jsonResponse(403, {
      success: false,
      code: 'CSRF_HEADER_MISSING',
      message: '缺少客户端校验头',
    })
  }
  if (!isJsonContentType(request)) {
    return jsonResponse(415, {
      success: false,
      code: 'UNSUPPORTED_MEDIA_TYPE',
      message: '登录请求必须为 JSON',
    })
  }
  const loginPassword = config.loginPassword
  if (!isUpstreamConfigured(config) || loginPassword === null) {
    return jsonResponse(503, {
      success: false,
      code: 'SERVICE_UNAVAILABLE',
      message: '服务未完成安全配置，暂不可用',
    })
  }

  const limit = limiter.take(`login:${ip}`)
  if (!limit.allowed) {
    return jsonResponse(
      429,
      { success: false, code: 'RATE_LIMITED', message: '尝试过于频繁，请稍后再试' },
      { 'Retry-After': String(limit.retryAfterSeconds) },
    )
  }

  const body = await readBodyWithLimit(request, MAX_LOGIN_BODY_BYTES)
  if (!body.ok) {
    if (body.reason === 'too_large') {
      return jsonResponse(413, {
        success: false,
        code: 'PAYLOAD_TOO_LARGE',
        message: '登录请求体过大',
      })
    }
    return jsonResponse(400, {
      success: false,
      code: 'INVALID_REQUEST',
      message: '请输入用户名和密码',
    })
  }
  const input = parseLoginInput(body.text)
  if (input === null) {
    return jsonResponse(400, {
      success: false,
      code: 'INVALID_REQUEST',
      message: '请输入用户名和密码',
    })
  }

  // 认证口令：设置 PKB_LOGIN_PASSWORD 后只认新口令，旧的上游口令不能再登录；
  // 未设置时回退上游口令。只做常量时间比较，不把用户口令再发往上游、不写入任何存储。
  const usernameMatches = timingSafeEqualString(input.username, config.upstreamUser)
  const passwordMatches = timingSafeEqualString(input.password, loginPassword)
  if (!usernameMatches || !passwordMatches) {
    return jsonResponse(401, {
      success: false,
      code: 'INVALID_CREDENTIALS',
      message: '用户名或密码不正确',
    })
  }

  const session = await issueSession(
    config.sessionSecret ?? '',
    input.username,
    config.ttlSeconds,
    config.now(),
  )
  const expiresAt = new Date(session.payload.exp * 1000).toISOString()
  return jsonResponse(
    200,
    { success: true, code: 'OK', message: '登录成功', authenticated: true, expiresAt },
    {
      'Set-Cookie': buildSessionCookie(
        config.cookieName,
        session.token,
        config.ttlSeconds,
        config.secureCookies,
      ),
    },
  )
}

async function handleStatus(
  request: Request,
  config: ServerConfig,
  ip: string,
  limiter: RateLimiter,
): Promise<Response> {
  const limit = limiter.take(`session:${ip}`)
  if (!limit.allowed) {
    return jsonResponse(
      429,
      { success: false, code: 'RATE_LIMITED', message: '请求过于频繁，请稍后再试' },
      { 'Retry-After': String(limit.retryAfterSeconds) },
    )
  }
  const secret = config.sessionSecret
  const token = readSessionCookie(request.headers.get('Cookie'), config.cookieName)
  const session = secret === null || token === null ? null : await verifySession(secret, token, config.now())
  if (session === null) {
    const headers: HeaderInput =
      token === null
        ? {}
        : { 'Set-Cookie': buildClearedSessionCookie(config.cookieName, config.secureCookies) }
    return jsonResponse(
      200,
      { success: true, code: 'OK', message: '', authenticated: false },
      headers,
    )
  }
  return jsonResponse(200, {
    success: true,
    code: 'OK',
    message: '',
    authenticated: true,
    expiresAt: new Date(session.exp * 1000).toISOString(),
  })
}

async function handleLogout(config: ServerConfig): Promise<Response> {
  return jsonResponse(
    200,
    { success: true, code: 'OK', message: '已退出登录', authenticated: false },
    {
      'Set-Cookie': buildClearedSessionCookie(config.cookieName, config.secureCookies),
      // 浏览器侧同时清缓存与本地存储（不含 cookies 指令，会话 Cookie 由 Set-Cookie 清）。
      'Clear-Site-Data': '"cache", "storage"',
    },
  )
}

export async function handleSession(
  request: Request,
  config: ServerConfig,
  ip: string,
  dependencies: AuthDependencies = {},
): Promise<Response> {
  const method = request.method
  if (method !== 'GET' && method !== 'POST' && method !== 'DELETE') {
    return methodNotAllowed('GET, POST, DELETE')
  }
  // 生产只允许正式域名；Pages 预览域即便能调用 Functions 也不能登录/读会话。
  if (!isAllowedRequestTarget(request, config.allowedOrigins)) {
    return jsonResponse(403, {
      success: false,
      code: 'HOST_NOT_ALLOWED',
      message: '非授权域名',
    })
  }
  if (isMutating(method) && !isSameOriginRequest(request, config.allowedOrigins)) {
    return jsonResponse(403, {
      success: false,
      code: 'ORIGIN_REJECTED',
      message: '跨站请求被拒绝',
    })
  }
  if (method === 'GET') {
    return handleStatus(
      request,
      config,
      ip,
      dependencies.sessionLimiter ?? defaultSessionLimiter,
    )
  }
  if (method === 'DELETE') {
    if (!hasClientHeader(request)) {
      return jsonResponse(403, {
        success: false,
        code: 'CSRF_HEADER_MISSING',
        message: '缺少客户端校验头',
      })
    }
    return handleLogout(config)
  }
  return handleLogin(
    request,
    config,
    ip,
    dependencies.loginLimiter ?? defaultLoginLimiter,
  )
}
