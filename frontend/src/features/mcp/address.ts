import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 16.12 地址解析表。解析结果带 /mcp 端点与 /admin/logs（同一 origin）；
 * 解析失败回可读文案、不发起连接。
 */
export type ParsedMcpAddress =
  | { ok: true; endpointUrl: string; logsUrl: string }
  | { ok: false; errorText: string }

/** 16.12：记住上次地址（只记地址，令牌不持久化）。 */
export const LAST_ADDRESS_STORAGE_KEY = 'kb.mcpAdmin.lastAddress'

const SCHEME_PATTERN = /^([a-zA-Z][a-zA-Z\d+.-]*):\/\//

const BARE_HOST_PATTERN = /^(?:\[[:0-9a-fA-F]+\]|localhost|[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)*)(?::(\d{1,5}))?$/

const IPV4_PATTERN = /^\d{1,3}(?:\.\d{1,3}){3}$/

/** 校验裸 host[:port] 写法；返回原串（合法）或 null（不合法）。 */
function normalizeBareForm(raw: string): string | null {
  const match = BARE_HOST_PATTERN.exec(raw)
  if (match === null) {
    return null
  }
  const port = match[1]
  if (port !== undefined && (Number(port) < 1 || Number(port) > 65535)) {
    return null
  }
  return raw
}

/** 判断裸主机名是否属于本地/内网形态（IP、localhost、无点号主机名）。 */
function isLocalLikeHost(host: string): boolean {
  if (host === 'localhost' || host === '[::1]') {
    return true
  }
  if (IPV4_PATTERN.test(host)) {
    return host.split('.').every((part) => Number(part) < 256)
  }
  return !host.includes('.')
}

/** 组装解析成功的返回值；logsUrl 取端点的同源 /admin/logs。 */
function parsedAddress(rawUrl: string): ParsedMcpAddress {
  const origin = new URL(rawUrl).origin
  return {
    ok: true,
    endpointUrl: rawUrl,
    logsUrl: `${origin}/admin/logs`,
  }
}

/** 从裸 host[:port] 里取 host 部分（方括号 IPv6 含括号整体算 host）。 */
function hostOf(hostPort: string): string {
  if (hostPort.startsWith('[')) {
    const end = hostPort.indexOf(']')
    return hostPort.slice(0, end + 1)
  }
  const colon = hostPort.indexOf(':')
  return colon < 0 ? hostPort : hostPort.slice(0, colon)
}

/** 16.12 地址解析（表格逐行）。 */
export function parseMcpAddress(input: string): ParsedMcpAddress {
  const trimmed = input.trim()
  if (trimmed === '') {
    return { ok: false, errorText: MESSAGES.mcp.addressEmpty }
  }
  const schemeMatch = SCHEME_PATTERN.exec(trimmed)
  if (schemeMatch === null) {
    const hostPort = normalizeBareForm(trimmed)
    if (hostPort === null) {
      return { ok: false, errorText: MESSAGES.mcp.addressInvalid }
    }
    const scheme = isLocalLikeHost(hostOf(hostPort)) ? 'http' : 'https'
    return parsedAddress(`${scheme}://${hostPort}/mcp`)
  }
  const scheme = schemeMatch[1].toLowerCase()
  if (scheme !== 'http' && scheme !== 'https') {
    return { ok: false, errorText: MESSAGES.mcp.addressInvalid }
  }
  return parseFullUrl(trimmed)
}

/** 完整网址分支：无路径（含只有查询串/锚点）补 /mcp 并保留查询串；有路径原样保留（评审 C-2）。 */
function parseFullUrl(raw: string): ParsedMcpAddress {
  let url: URL
  try {
    url = new URL(raw)
  } catch {
    return { ok: false, errorText: MESSAGES.mcp.addressInvalid }
  }
  if (url.pathname !== '/') {
    return parsedAddress(url.href)
  }
  return parsedAddress(`${url.protocol}//${url.host}/mcp${url.search}${url.hash}`)
}
