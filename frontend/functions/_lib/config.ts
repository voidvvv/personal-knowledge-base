/**
 * 同域安全代理与登录会话的固定配置（只读常量，不从请求或客户端读取）。
 *
 * 远端后端只有一个固定来源：https://zhaoruixi.com/personal-kb。
 * 代理只放行该来源下的 /personal-kb/api/v1/，不存在任意转发能力。
 */

/** 后端正式 origin（固定值，禁止由环境变量或客户端改写，防 SSRF）。 */
export const UPSTREAM_ORIGIN = 'https://zhaoruixi.com'

/** 后端 API 固定前缀；请求路径必须以此开头。 */
export const UPSTREAM_API_PREFIX = '/personal-kb/api/v1/'
/** 线上应用正式来源；Pages 自定义域名绑定后只接受这个来源的写请求。 */
export const PRODUCTION_ORIGIN = 'https://kb.zhaoruixi.com'

/** 线上会话 Cookie：__Host- 前缀强制 Secure + Path=/ + 无 Domain（host-only）。 */
export const PRODUCTION_SESSION_COOKIE = '__Host-pkb_session'

/** 本地 dev:remote 走 http 回环，__Host- 前缀在该协议下会被浏览器拒绝，故用普通名。 */
export const DEV_SESSION_COOKIE = 'pkb_session'

/** 所有写请求必须带的自定义请求头：跨站表单无法伪造，跨源 fetch 会触发预检且我们不应答 CORS。 */
export const CLIENT_HEADER = 'X-KB-Client'
export const CLIENT_HEADER_VALUE = 'web'

/** 会话绝对有效期：12 小时（可用 SESSION_TTL_SECONDS 在 5 分钟～24 小时之间收紧或放宽）。 */
export const DEFAULT_SESSION_TTL_SECONDS = 12 * 60 * 60
export const MIN_SESSION_TTL_SECONDS = 5 * 60
export const MAX_SESSION_TTL_SECONDS = 24 * 60 * 60

/** 上游普通请求超时；跨境/冷连接偶尔 10s+，留 45s 余量。SSE 不设总时长超时。 */
export const UPSTREAM_TIMEOUT_MS = 45_000

/** 登录请求体上限与并发保护参数。 */
export const MAX_LOGIN_BODY_BYTES = 4096
export const LOGIN_RATE_LIMIT = 5
export const LOGIN_RATE_WINDOW_MS = 5 * 60 * 1000
export const PROXY_RATE_LIMIT = 1200
export const PROXY_RATE_WINDOW_MS = 60 * 1000
export const SESSION_RATE_LIMIT = 600
export const SESSION_RATE_WINDOW_MS = 60 * 1000

/** 前缀外的路径（actuator、管理端、文档站等）一律拒绝。 */
export const BLOCKED_PATH_SEGMENTS: ReadonlySet<string> = new Set([
  'admin',
  'actuator',
  'internal',
  'management',
  'swagger',
  'api-docs',
])

/** Pages Functions 运行时环境变量/绑定。 */
export interface WorkerEnv {
  /** 32 字节以上随机会话签名密钥，仅 Production 环境配置。 */
  readonly SESSION_SECRET?: string
  /** 上游 Basic 认证用户名，默认 kb。 */
  readonly PKB_UPSTREAM_USER?: string
  /** 上游 Basic 认证口令，仅 Production 环境配置，绝不下发客户端。 */
  readonly PKB_UPSTREAM_PASSWORD?: string
  /** 可选：会话秒数，越界值回退默认。 */
  readonly SESSION_TTL_SECONDS?: string
}

/** Node 与 Workers 都接受的 fetch 实现签名（避免依赖 DOM 的 RequestInfo 别名）。 */
export type FetchLike = (input: string | URL | Request, init?: RequestInit) => Promise<Response>

/** 服务端运行配置；secret 为空表示当前环境未安全配置，调用方应拒绝服务。 */
export interface ServerConfig {
  readonly allowedOrigins: readonly string[]
  readonly cookieName: string
  readonly secureCookies: boolean
  readonly sessionSecret: string | null
  readonly upstreamUser: string
  readonly upstreamPassword: string | null
  readonly ttlSeconds: number
  readonly now: () => number
  readonly fetchImpl: FetchLike
}

export interface ConfigOverrides {
  readonly allowedOrigins: readonly string[]
  readonly cookieName: string
  readonly secureCookies: boolean
  readonly sessionSecret: string | null
  readonly upstreamUser?: string
  readonly upstreamPassword: string | null
  readonly ttlSeconds?: number
  readonly now?: () => number
  readonly fetchImpl?: FetchLike
}

/** 解析 SESSION_TTL_SECONDS：非数字/越界回退默认，防止被环境变量放大成永不过期。 */
export function parseSessionTtl(raw: string | undefined): number {
  if (raw === undefined || raw.trim() === '') return DEFAULT_SESSION_TTL_SECONDS
  const value = Number(raw)
  if (!Number.isFinite(value)) return DEFAULT_SESSION_TTL_SECONDS
  const seconds = Math.floor(value)
  if (seconds < MIN_SESSION_TTL_SECONDS || seconds > MAX_SESSION_TTL_SECONDS) {
    return DEFAULT_SESSION_TTL_SECONDS
  }
  return seconds
}

/** 线上配置：所有固定值来自代码常量，只有密钥与 TTL 来自受保护的 Production 环境。 */
export function configFromEnv(env: WorkerEnv): ServerConfig {
  const secret = env.SESSION_SECRET?.trim()
  const password = env.PKB_UPSTREAM_PASSWORD
  const user = env.PKB_UPSTREAM_USER?.trim() || 'kb'
  return {
    allowedOrigins: [PRODUCTION_ORIGIN],
    cookieName: PRODUCTION_SESSION_COOKIE,
    secureCookies: true,
    sessionSecret: secret && secret.length >= 32 ? secret : null,
    upstreamUser: user,
    upstreamPassword: password && password.length > 0 ? password : null,
    ttlSeconds: parseSessionTtl(env.SESSION_TTL_SECONDS),
    now: () => Date.now(),
    fetchImpl: (input: string | URL | Request, init?: RequestInit) => fetch(input, init),
  }
}

/** 本地 dev:remote 配置：http 回环 + 非 __Host- Cookie；密钥只在进程内存。 */
export function createDevConfig(overrides: ConfigOverrides): ServerConfig {
  return {
    allowedOrigins: overrides.allowedOrigins,
    cookieName: overrides.cookieName,
    secureCookies: overrides.secureCookies,
    sessionSecret: overrides.sessionSecret,
    upstreamUser: overrides.upstreamUser ?? 'kb',
    upstreamPassword: overrides.upstreamPassword,
    ttlSeconds: overrides.ttlSeconds ?? DEFAULT_SESSION_TTL_SECONDS,
    now: overrides.now ?? (() => Date.now()),
    fetchImpl: overrides.fetchImpl ?? ((input: string | URL | Request, init?: RequestInit) => fetch(input, init)),
  }
}
