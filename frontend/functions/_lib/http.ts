/**
 * HTTP 边界工具：JSON 响应、来源/CSRF 判定、路径白名单、请求/响应头过滤。
 * 所有判断都在服务端完成，客户端无法改写远端 origin 或目标路径。
 */
import {
  BLOCKED_PATH_SEGMENTS,
  CLIENT_HEADER,
  CLIENT_HEADER_VALUE,
  UPSTREAM_API_PREFIX,
} from './config.ts'

export const ALLOWED_METHODS: ReadonlySet<string> = new Set([
  'GET',
  'HEAD',
  'POST',
  'PUT',
  'PATCH',
  'DELETE',
])

const MUTATING_METHODS: ReadonlySet<string> = new Set(['POST', 'PUT', 'PATCH', 'DELETE'])

/** 转发给上游的请求头白名单；Cookie、Authorization、Origin、转发头一律不转发。 */
export const FORWARDED_REQUEST_HEADERS: readonly string[] = [
  'accept',
  'accept-language',
  'cache-control',
  'content-type',
  'if-modified-since',
  'if-none-match',
  'last-event-id',
  'range',
  'x-request-id',
]

/** 允许回传给浏览器的上游响应头白名单；Set-Cookie、CORS、Server 等全部丢弃。 */
const FORWARDED_RESPONSE_HEADERS: readonly string[] = [
  'accept-ranges',
  'content-disposition',
  'content-range',
  'content-type',
  'etag',
  'last-modified',
  'retry-after',
  'x-request-id',
]

export interface JsonBody {
  readonly success: boolean
  readonly code: string
  readonly message: string
  readonly authenticated?: boolean
  readonly expiresAt?: string
  readonly mode?: 'session' | 'local'
}

export type HeaderInput = Headers | Record<string, string>

export function jsonResponse(
  status: number,
  body: JsonBody,
  extraHeaders?: HeaderInput,
): Response {
  const headers = new Headers(extraHeaders)
  headers.set('Content-Type', 'application/json; charset=utf-8')
  headers.set('Cache-Control', 'no-store')
  headers.set('X-Content-Type-Options', 'nosniff')
  headers.set('Referrer-Policy', 'no-referrer')
  return new Response(JSON.stringify(body), { status, headers })
}

export function methodNotAllowed(allow = 'GET, HEAD, POST, PUT, PATCH, DELETE'): Response {
  return jsonResponse(
    405,
    { success: false, code: 'METHOD_NOT_ALLOWED', message: '请求方法不被允许' },
    { Allow: allow },
  )
}

/** 客户端 IP：Workers 由 Cloudflare 注入；本地 dev 由 Node socket 传入。 */
export function clientIp(request: Request, fallback = 'unknown'): string {
  const header = request.headers.get('CF-Connecting-IP')?.trim()
  if (header && /^[0-9a-fA-F:.]{2,64}$/u.test(header)) return header
  return fallback
}

export function isMutating(method: string): boolean {
  return MUTATING_METHODS.has(method)
}

/** 写请求必须带自定义头（跨站表单无法伪造；跨源 fetch 预检我们不应答 CORS）。 */
export function hasClientHeader(request: Request): boolean {
  return request.headers.get(CLIENT_HEADER) === CLIENT_HEADER_VALUE
}

/**
 * 同源判定：
 * - Origin 存在时必须精确等于允许来源（scheme + host + port）；
 * - Sec-Fetch-Site 存在时只接受 same-origin/none（跨站请求直接拒绝）；
 * - 两者都不存在按非浏览器客户端处理（仍受会话 Cookie 与自定义头约束）。
 */
export function isSameOriginRequest(request: Request, allowedOrigins: readonly string[]): boolean {
  const origin = request.headers.get('Origin')
  if (origin !== null && !allowedOrigins.includes(origin)) return false
  const fetchSite = request.headers.get('Sec-Fetch-Site')
  if (fetchSite !== null && fetchSite !== 'same-origin' && fetchSite !== 'none') return false
  return true
}

export function isJsonContentType(request: Request): boolean {
  const contentType = request.headers.get('Content-Type') ?? ''
  return contentType.toLowerCase().split(';')[0]?.trim() === 'application/json'
}

/**
 * 请求 URL 的 origin 必须属于允许列表。
 * 生产只允许 https://kb.zhaoruixi.com；Pages 预览域（*.pages.dev）与任意绑定域
 * 都不能登录或代理，即使 Origin 头被伪造成正式域也会在这里被拒。
 */
export function isAllowedRequestTarget(
  request: Request,
  allowedOrigins: readonly string[],
): boolean {
  try {
    return allowedOrigins.includes(new URL(request.url).origin)
  } catch {
    return false
  }
}

export type BodyReadResult =
  | { readonly ok: true; readonly text: string }
  | { readonly ok: false; readonly reason: 'too_large' | 'read_error' }

/**
 * 流式读取请求体并在超过 maxBytes 的瞬间停止（不先完整读入内存）。
 * Content-Length 只能作为提前拒绝的快路径，不能替代实际字节计数。
 */
export async function readBodyWithLimit(
  request: Request,
  maxBytes: number,
): Promise<BodyReadResult> {
  const declared = request.headers.get('Content-Length')
  if (declared !== null) {
    const length = Number(declared)
    if (Number.isFinite(length) && length > maxBytes) {
      return { ok: false, reason: 'too_large' }
    }
  }
  const body = request.body
  if (body === null) return { ok: true, text: '' }
  const reader = body.getReader()
  const chunks: Uint8Array[] = []
  let total = 0
  try {
    for (;;) {
      const next = await reader.read()
      if (next.done) break
      const value = next.value
      if (!(value instanceof Uint8Array)) continue
      total += value.byteLength
      if (total > maxBytes) {
        try {
          await reader.cancel()
        } catch {
          // 取消失败也按超限处理
        }
        return { ok: false, reason: 'too_large' }
      }
      chunks.push(value)
    }
  } catch {
    return { ok: false, reason: 'read_error' }
  }
  const merged = new Uint8Array(total)
  let offset = 0
  for (const chunk of chunks) {
    merged.set(chunk, offset)
    offset += chunk.byteLength
  }
  return { ok: true, text: new TextDecoder().decode(merged) }
}

export interface ProxyTarget {
  readonly ok: true
  readonly pathAndQuery: string
}

export interface ProxyTargetError {
  readonly ok: false
  readonly status: number
  readonly code: string
  readonly message: string
}

function invalidTarget(status: number, code: string, message: string): ProxyTargetError {
  return { ok: false, status, code, message }
}

/** 控制字符检查（不用带 \x00 的正则，避免 lint 的 no-control-regex）。 */
function hasControlCharacters(value: string): boolean {
  for (let index = 0; index < value.length; index += 1) {
    const code = value.charCodeAt(index)
    if (code <= 0x1f || code === 0x7f) return true
  }
  return false
}

/**
 * 严格路径白名单：
 * - 必须以 /personal-kb/api/v1/ 开头（actuator、管理端、静态页、MCP 都不在范围内）；
 * - 拒绝点段、编码斜杠/反斜杠、控制字符、超长路径与受限段名；
 * - 查询串原样转发（属于业务参数，不能改变目标 host/path）。
 */
export function parseProxyTarget(url: URL): ProxyTarget | ProxyTargetError {
  const rawPath = url.pathname
  if (!rawPath.startsWith(UPSTREAM_API_PREFIX)) {
    return invalidTarget(404, 'NOT_ALLOWED', '代理只允许访问固定后端 API 路径')
  }
  if (rawPath.length > 2048) {
    return invalidTarget(414, 'URI_TOO_LONG', '请求路径过长')
  }
  if (rawPath.includes('\\') || rawPath.includes('//')) {
    return invalidTarget(400, 'INVALID_PATH', '请求路径不合法')
  }
  if (/%(?:2f|5c)/iu.test(rawPath)) {
    return invalidTarget(400, 'INVALID_PATH', '请求路径不合法')
  }
  let decodedPath: string
  try {
    decodedPath = decodeURIComponent(rawPath)
  } catch {
    return invalidTarget(400, 'INVALID_PATH', '请求路径不合法')
  }
  const segments = decodedPath.split('/')
  for (const segment of segments) {
    if (segment === '.' || segment === '..') {
      return invalidTarget(400, 'INVALID_PATH', '请求路径不合法')
    }
    if (segment.includes('\\') || segment.includes('/')) {
      return invalidTarget(400, 'INVALID_PATH', '请求路径不合法')
    }
    if (hasControlCharacters(segment)) {
      return invalidTarget(400, 'INVALID_PATH', '请求路径不合法')
    }
    if (BLOCKED_PATH_SEGMENTS.has(segment.toLowerCase())) {
      return invalidTarget(403, 'FORBIDDEN_PATH', '该后端路径不对外代理')
    }
  }
  const search = url.search
  if (search.length > 4096) {
    return invalidTarget(414, 'URI_TOO_LONG', '查询参数过长')
  }
  if (hasControlCharacters(search)) {
    return invalidTarget(400, 'INVALID_PATH', '查询参数不合法')
  }
  return { ok: true, pathAndQuery: rawPath + search }
}

/** 按白名单复制客户端请求头；禁止伪造 Host/Origin/Authorization/Cookie/转发头。 */
export function forwardedRequestHeaders(source: Headers): Headers {
  const headers = new Headers()
  for (const name of FORWARDED_REQUEST_HEADERS) {
    const value = source.get(name)
    if (value === null) continue
    if (value.length > 8192) continue
    try {
      headers.set(name, value)
    } catch {
      // Request 构造后一般是合法 ByteString；异常值直接丢弃
    }
  }
  const requestId = headers.get('x-request-id')
  if (requestId !== null && !/^[A-Za-z0-9._:-]{1,100}$/u.test(requestId)) {
    headers.delete('x-request-id')
  }
  return headers
}

/** 按白名单构造回传响应头；永远不出现 Set-Cookie / Access-Control-* / Server。 */
export function proxyResponseHeaders(
  upstream: Headers,
  isEventStream: boolean,
): Headers {
  const headers = new Headers()
  for (const name of FORWARDED_RESPONSE_HEADERS) {
    const value = upstream.get(name)
    if (value === null) continue
    if (value.length > 8192) continue
    if (/[\r\n]/u.test(value)) continue
    try {
      headers.set(name, value)
    } catch {
      // 上游头必须是合法 ByteString；非 ASCII 原样中文等异常值不转发
    }
  }
  headers.set('Cache-Control', isEventStream ? 'no-cache, no-store, no-transform' : 'no-store')
  headers.set('X-Content-Type-Options', 'nosniff')
  headers.set('Referrer-Policy', 'no-referrer')
  headers.set('X-Frame-Options', 'DENY')
  headers.set('Cross-Origin-Resource-Policy', 'same-origin')
  if (isEventStream) {
    headers.set('X-Accel-Buffering', 'no')
  }
  return headers
}

export function isEventStreamResponse(upstream: Response): boolean {
  const contentType = upstream.headers.get('Content-Type') ?? ''
  return contentType.toLowerCase().includes('text/event-stream')
}
