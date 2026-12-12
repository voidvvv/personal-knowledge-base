/**
 * 单元测试辅助：固定时间、固定密钥、固定来源的 ServerConfig 与请求构造。
 * 该文件只被测试导入，不会进入 Pages Functions 运行时包。
 */
import { vi } from 'vitest'
import { createDevConfig, PRODUCTION_ORIGIN, PRODUCTION_SESSION_COOKIE, type ServerConfig } from './config.ts'
import { issueSession } from './session.ts'

export const TEST_NOW = Date.UTC(2026, 11, 12, 10, 0, 0)
export const TEST_SECRET = 'test-session-secret-0123456789abcdef0123456789abcdef'
export const TEST_PASSWORD = 'server-side-only-password'

export interface ConfigOptions {
  readonly fetchImpl?: ServerConfig['fetchImpl']
  readonly now?: () => number
  readonly password?: string | null
  readonly loginPassword?: string
  readonly secret?: string | null
  readonly ttlSeconds?: number
}

export function makeConfig(options: ConfigOptions = {}): ServerConfig {
  return createDevConfig({
    allowedOrigins: [PRODUCTION_ORIGIN],
    cookieName: PRODUCTION_SESSION_COOKIE,
    secureCookies: true,
    sessionSecret: options.secret === undefined ? TEST_SECRET : options.secret,
    upstreamUser: 'kb',
    upstreamPassword: options.password === undefined ? TEST_PASSWORD : options.password,
    loginPassword: options.loginPassword,
    ttlSeconds: options.ttlSeconds,
    now: options.now ?? (() => TEST_NOW),
    fetchImpl: options.fetchImpl,
  })
}

export async function sessionToken(
  config: ServerConfig,
  subject = 'kb',
  nowMs = TEST_NOW,
): Promise<string> {
  if (config.sessionSecret === null) throw new Error('测试配置缺少会话密钥')
  const session = await issueSession(config.sessionSecret, subject, config.ttlSeconds, nowMs)
  return session.token
}

export async function sessionCookieHeader(config: ServerConfig, nowMs = TEST_NOW): Promise<string> {
  return `${config.cookieName}=${await sessionToken(config, 'kb', nowMs)}`
}

export interface RequestOptions {
  readonly method?: string
  readonly headers?: Record<string, string>
  readonly body?: string
  readonly withSession?: boolean
  readonly withClientHeader?: boolean
  readonly origin?: string | null
  /** 请求 URL 的 origin；默认用配置里的第一个正式来源，测试预览域时覆盖。 */
  readonly urlOrigin?: string
}

export async function makeRequest(
  config: ServerConfig,
  path: string,
  options: RequestOptions = {},
): Promise<Request> {
  const headers = new Headers(options.headers)
  if (options.withSession !== false) {
    headers.set('Cookie', await sessionCookieHeader(config))
  }
  if (options.withClientHeader !== false) headers.set('X-KB-Client', 'web')
  const origin = options.origin === undefined ? config.allowedOrigins[0] : options.origin
  if (origin !== null) headers.set('Origin', origin)
  headers.set('Sec-Fetch-Site', 'same-origin')
  return new Request(`${options.urlOrigin ?? config.allowedOrigins[0]}${path}`, {
    method: options.method ?? 'GET',
    headers,
    body: options.body,
  })
}

export function jsonResponse(body: unknown, status = 200, headers?: Record<string, string>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json', ...headers },
  })
}

export function fetchMock(
  implementation: (input: string | URL | Request, init?: RequestInit) => Promise<Response>,
): ServerConfig['fetchImpl'] {
  return vi.fn(implementation)
}
