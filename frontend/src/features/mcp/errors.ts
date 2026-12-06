import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 16.12 错误提示：401/403/网络错误按设计文案；其余按状态码给可读文案；
 * JSON-RPC 错误转可读提示（invalid-params 时服务端中文说明已可读，直接透传）。
 */

/** HTTP 状态码 → 可读文案。 */
export function describeHttpError(status: number): string {
  if (status === 401) {
    return MESSAGES.mcp.errTokenInvalid
  }
  if (status === 403) {
    return MESSAGES.mcp.errOriginNotAllowed
  }
  if (status === 429) {
    return MESSAGES.mcp.errTooManyRequests
  }
  if (status === 405) {
    return MESSAGES.mcp.errMethodNotAllowed
  }
  if (status === 404) {
    return MESSAGES.mcp.errNotFound
  }
  if (status === 400) {
    return MESSAGES.mcp.errBadRequest
  }
  if (status >= 500) {
    return MESSAGES.mcp.errServer
  }
  return MESSAGES.mcp.errHttpOther.replace('{code}', String(status))
}

/** JSON-RPC 错误 → 可读文案。 */
export function formatJsonRpcError(code: number, message: string): string {
  const INVALID_PARAMS = -32602
  if (code === INVALID_PARAMS) {
    return stripSdkInvalidParamsPrefix(message)
  }
  return MESSAGES.mcp.errRpcOther
    .replace('{code}', String(code))
    .replace('{message}', message)
}

/** SDK 的参数校验错误带英文前缀，剥掉后透传服务端中文说明。 */
function stripSdkInvalidParamsPrefix(message: string): string {
  const match = /^Input validation error: Invalid arguments for tool [^:]+: (.*)$/s.exec(message)
  return match === null ? message : match[1]
}
