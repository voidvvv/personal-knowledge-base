/**
 * Vite 本地服务端集成（仅 Node 侧，不进浏览器包）：
 *
 * - `pnpm dev`（mode=development）：/api/session 返回本地开发会话，保持原有的本地
 *   后端 8080 直连体验（不使用登录门禁）。
 * - `pnpm dev:remote`（mode=remote）：监听 127.0.0.1，/api/session 走真实登录，
 *   /personal-kb/* 经本进程同域代理到固定 https://zhaoruixi.com/personal-kb，
 *   Basic 凭据只从进程环境读取（由 scripts/dev-remote.ps1 从 Windows 凭据管理器注入），
 *   不写日志、不写磁盘、不下发客户端。
 */
import { randomBytes } from 'node:crypto'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { Readable } from 'node:stream'
import type { Plugin } from 'vite'
import { handleSession } from '../functions/_lib/auth.ts'
import {
  DEV_SESSION_COOKIE,
  createDevConfig,
  type ServerConfig,
} from '../functions/_lib/config.ts'
import { jsonResponse } from '../functions/_lib/http.ts'
import { handleProxy } from '../functions/_lib/proxy.ts'

export interface DevRemoteOptions {
  readonly remote: boolean
  readonly port: number
}

const REMOTE_HOST = '127.0.0.1'

function localOrigins(port: number): string[] {
  return [`http://${REMOTE_HOST}:${port}`, `http://localhost:${port}`]
}

function clientAddress(request: IncomingMessage): string {
  const remote = request.socket.remoteAddress
  return remote === undefined || remote === '' ? REMOTE_HOST : remote
}

function createRemoteConfig(port: number): ServerConfig {
  const secret = process.env.KB_DEV_SESSION_SECRET?.trim()
  const sessionSecret = secret && secret.length >= 32 ? secret : randomBytes(32).toString('hex')
  return createDevConfig({
    allowedOrigins: localOrigins(port),
    cookieName: DEV_SESSION_COOKIE,
    secureCookies: false,
    sessionSecret,
    upstreamUser: process.env.KB_REMOTE_USER?.trim() || 'kb',
    upstreamPassword: process.env.KB_REMOTE_PASSWORD ?? null,
  })
}

function headersFromNode(request: IncomingMessage): Headers {
  const headers = new Headers()
  for (const [name, value] of Object.entries(request.headers)) {
    if (value === undefined) continue
    if (Array.isArray(value)) {
      for (const item of value) headers.append(name, item)
    } else {
      headers.set(name, value)
    }
  }
  return headers
}

async function toWebRequest(request: IncomingMessage): Promise<Request> {
  const method = request.method ?? 'GET'
  const url = new URL(request.url ?? '/', `http://${request.headers.host ?? `${REMOTE_HOST}:5179`}`)
  const hasBody = method !== 'GET' && method !== 'HEAD'
  const body = hasBody ? (Readable.toWeb(request) as ReadableStream<Uint8Array>) : undefined
  const init: RequestInit & { duplex?: 'half' } = {
    method,
    headers: headersFromNode(request),
    body,
    duplex: 'half',
  }
  return new Request(url, init)
}

async function sendWebResponse(response: Response, target: ServerResponse): Promise<void> {
  target.statusCode = response.status
  const cookieApi = response.headers as Headers & { getSetCookie?: () => string[] }
  const cookies = cookieApi.getSetCookie?.() ?? []
  for (const [name, value] of response.headers) {
    if (name.toLowerCase() === 'set-cookie') continue
    target.setHeader(name, value)
  }
  if (cookies.length > 0) {
    target.setHeader('Set-Cookie', cookies)
  }
  target.flushHeaders()
  if (response.body === null) {
    target.end()
    return
  }
  const stream = Readable.fromWeb(response.body as never)
  stream.on('error', () => target.destroy())
  target.on('close', () => stream.destroy())
  stream.pipe(target)
}

const localSessionBody = (): Response =>
  jsonResponse(200, {
    success: true,
    code: 'OK',
    message: '',
    authenticated: true,
    mode: 'local',
  })

export function devServerPlugin(options: DevRemoteOptions): Plugin {
  return {
    name: 'pkb-dev-server',
    apply: 'serve',
    configureServer(server) {
      if (options.remote && process.env.KB_REMOTE_PASSWORD === undefined) {
        server.config.logger.warn(
          '[dev:remote] 未检测到 KB_REMOTE_PASSWORD：页面可打开，但登录会返回 503。' +
            '请用 scripts/dev-remote.ps1 启动以从 Windows 凭据管理器注入凭据。',
        )
      }
      const remoteConfig = options.remote ? createRemoteConfig(options.port) : null
      server.middlewares.use((request, response, next) => {
        const pathname = (request.url ?? '/').split('?')[0] ?? '/'
        const isSessionPath = pathname === '/api/session'
        const isProxyPath = pathname.startsWith('/personal-kb/')
        if (!isSessionPath && !isProxyPath) {
          next()
          return
        }
        const handle = async (): Promise<void> => {
          const webRequest = await toWebRequest(request)
          const ip = clientAddress(request)
          if (isSessionPath && !options.remote) {
            if (webRequest.method === 'GET' || webRequest.method === 'POST') {
              await sendWebResponse(localSessionBody(), response)
              return
            }
            if (webRequest.method === 'DELETE') {
              await sendWebResponse(jsonResponse(200, {
                success: true,
                code: 'OK',
                message: '已退出登录',
                authenticated: false,
              }), response)
              return
            }
          }
          if (remoteConfig === null) {
            next()
            return
          }
          const result = isSessionPath
            ? await handleSession(webRequest, remoteConfig, ip)
            : await handleProxy(webRequest, remoteConfig, ip)
          await sendWebResponse(result, response)
        }
        handle().catch((error: unknown) => {
          server.config.logger.error(
            `[dev:remote] 请求处理失败：${error instanceof Error ? error.message : '未知错误'}`,
          )
          if (!response.headersSent) {
            response.statusCode = 500
            response.setHeader('Content-Type', 'application/json; charset=utf-8')
            response.end(JSON.stringify({ success: false, code: 'DEV_PROXY_ERROR', message: '本地代理处理失败' }))
          } else {
            response.destroy()
          }
        })
      })
    },
  }
}
