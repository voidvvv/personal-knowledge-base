import { describe, expect, it } from 'vitest'
import { MESSAGES } from '@/i18n/zh-CN'
import { describeHttpError, formatJsonRpcError } from './errors'

/** 16.12 错误提示映射测试。 */
describe('describeHttpError', () => {
  it('maps401_403_429_405_400_404_500_andOther', () => {
    expect(describeHttpError(401)).toBe(MESSAGES.mcp.errTokenInvalid)
    expect(describeHttpError(403)).toBe(MESSAGES.mcp.errOriginNotAllowed)
    expect(describeHttpError(429)).toBe(MESSAGES.mcp.errTooManyRequests)
    expect(describeHttpError(405)).toBe(MESSAGES.mcp.errMethodNotAllowed)
    expect(describeHttpError(400)).toBe(MESSAGES.mcp.errBadRequest)
    expect(describeHttpError(404)).toBe(MESSAGES.mcp.errNotFound)
    expect(describeHttpError(500)).toBe(MESSAGES.mcp.errServer)
    expect(describeHttpError(502)).toBe(MESSAGES.mcp.errServer)
    expect(describeHttpError(418)).toBe(MESSAGES.mcp.errHttpOther.replace('{code}', '418'))
  })
})

describe('formatJsonRpcError', () => {
  it('stripsSdkInvalidParamsPrefix', () => {
    const serverText = 'question: question 参数非法：必填，长度须为 1-4000 字符'
    const formatted = formatJsonRpcError(-32602, `Input validation error: Invalid arguments for tool search_knowledge_base: ${serverText}`)
    expect(formatted).toBe(serverText)
  })

  it('otherRpcError_wrapsWithReadablePrefix', () => {
    expect(formatJsonRpcError(-32601, 'Method not found')).toBe(
      MESSAGES.mcp.errRpcOther.replace('{code}', '-32601').replace('{message}', 'Method not found'),
    )
  })
})
