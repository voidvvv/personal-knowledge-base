/**
 * 固定上游访问层：只有 UPSTREAM_ORIGIN 一个目标，Basic 凭据只在此处注入。
 * 客户端无法通过任何请求头/查询参数改变 host；上游跳转不回传浏览器。
 */
import {
  UPSTREAM_ORIGIN,
  UPSTREAM_TIMEOUT_MS,
  type ServerConfig,
} from './config.ts'
import { basicAuthorization } from './crypto.ts'

export interface UpstreamRequest {
  readonly method: string
  readonly headers: Headers
  readonly body?: ReadableStream<Uint8Array> | null
  readonly timeoutMs?: number
  /** SSE 长连接不设总超时，由客户端断开或上游结束。 */
  readonly streaming?: boolean
  readonly signal?: AbortSignal | null
}

function combineSignals(signals: readonly (AbortSignal | null | undefined)[]): AbortSignal | undefined {
  const present = signals.filter((signal): signal is AbortSignal => signal instanceof AbortSignal)
  if (present.length === 0) return undefined
  if (typeof AbortSignal.any === 'function') return AbortSignal.any(present)
  return present[0]
}

/** 判断是否为可注入 Basic 凭据的客户端（所有真实请求都走这里）。 */
export function isUpstreamConfigured(config: ServerConfig): boolean {
  return config.upstreamPassword !== null && config.sessionSecret !== null
}

/** 调用固定后端；target 必须是 /personal-kb/api/v1/ 开头的路径（调用方已校验）。 */
export async function callUpstream(
  config: ServerConfig,
  target: string,
  init: UpstreamRequest,
): Promise<Response> {
  if (!isUpstreamConfigured(config)) {
    throw new Error('UPSTREAM_NOT_CONFIGURED')
  }
  const url = new URL(target, UPSTREAM_ORIGIN)
  if (url.origin !== UPSTREAM_ORIGIN) {
    throw new Error('UPSTREAM_ORIGIN_MISMATCH')
  }
  const headers = new Headers(init.headers)
  headers.set(
    'Authorization',
    basicAuthorization(config.upstreamUser, config.upstreamPassword ?? ''),
  )
  const timeout =
    init.streaming === true
      ? undefined
      : AbortSignal.timeout(init.timeoutMs ?? UPSTREAM_TIMEOUT_MS)
  const signal = combineSignals([init.signal ?? undefined, timeout])
  const upstreamInit: RequestInit & { duplex?: 'half' } = {
    method: init.method,
    headers,
    body: init.body ?? undefined,
    redirect: 'manual',
    signal,
    // Node 24 的 undici 对流式请求体要求 duplex；Workers 忽略该字段。
    duplex: 'half',
  }
  return config.fetchImpl(url, upstreamInit)
}
