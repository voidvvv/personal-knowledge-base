/**
 * 同域会话 API（/api/session）。
 * 口令只随本次 POST 提交，不写 localStorage、不写 Cookie（Cookie 由服务端 HttpOnly 写入）。
 */
export const SESSION_ENDPOINT = '/api/session'
export const CLIENT_HEADER = 'X-KB-Client'
export const CLIENT_HEADER_VALUE = 'web'

export interface SessionState {
  readonly authenticated: boolean
  readonly expiresAt?: string
  /** local：pnpm dev 的本地直连模式（无登录门禁）；缺省为真实签名会话。 */
  readonly mode?: 'session' | 'local'
}

export class SessionError extends Error {
  readonly status: number
  readonly code: string

  constructor(status: number, code: string, message: string) {
    super(message)
    this.status = status
    this.code = code
  }
}

interface SessionResponseBody {
  authenticated?: unknown
  expiresAt?: unknown
  success?: unknown
  code?: unknown
  message?: unknown
  mode?: unknown
}

function parseSessionBody(body: SessionResponseBody): SessionState {
  const authenticated = body.authenticated === true
  const expiresAt = typeof body.expiresAt === 'string' ? body.expiresAt : undefined
  const mode = body.mode === 'local' ? 'local' : 'session'
  return { authenticated, expiresAt, mode }
}

async function readJson(response: Response): Promise<SessionResponseBody> {
  try {
    const value: unknown = await response.json()
    return typeof value === 'object' && value !== null ? (value as SessionResponseBody) : {}
  } catch {
    return {}
  }
}

function errorFrom(response: Response, body: SessionResponseBody): SessionError {
  const message =
    typeof body.message === 'string' && body.message !== ''
      ? body.message
      : `请求失败（${response.status}）`
  const code = typeof body.code === 'string' ? body.code : 'UNKNOWN'
  return new SessionError(response.status, code, message)
}

export async function fetchSession(signal?: AbortSignal): Promise<SessionState> {
  const response = await fetch(SESSION_ENDPOINT, {
    method: 'GET',
    credentials: 'same-origin',
    cache: 'no-store',
    headers: { Accept: 'application/json', [CLIENT_HEADER]: CLIENT_HEADER_VALUE },
    signal,
  })
  const body = await readJson(response)
  if (!response.ok) throw errorFrom(response, body)
  return parseSessionBody(body)
}

export async function login(username: string, password: string): Promise<SessionState> {
  const response = await fetch(SESSION_ENDPOINT, {
    method: 'POST',
    credentials: 'same-origin',
    cache: 'no-store',
    headers: {
      Accept: 'application/json',
      'Content-Type': 'application/json',
      [CLIENT_HEADER]: CLIENT_HEADER_VALUE,
    },
    body: JSON.stringify({ username, password }),
  })
  const body = await readJson(response)
  if (!response.ok) throw errorFrom(response, body)
  return parseSessionBody(body)
}

export interface LogoutResult {
  readonly ok: boolean
  readonly status: number | null
}

/**
 * 请求服务端注销。返回结果而不是静默吞掉失败：
 * 网络异常或非 2xx 时，HttpOnly 会话 Cookie 可能仍然有效，调用方必须告知用户。
 */
export async function logoutSession(): Promise<LogoutResult> {
  try {
    const response = await fetch(SESSION_ENDPOINT, {
      method: 'DELETE',
      credentials: 'same-origin',
      cache: 'no-store',
      keepalive: true,
      headers: { Accept: 'application/json', [CLIENT_HEADER]: CLIENT_HEADER_VALUE },
    })
    return { ok: response.ok, status: response.status }
  } catch {
    return { ok: false, status: null }
  }
}
