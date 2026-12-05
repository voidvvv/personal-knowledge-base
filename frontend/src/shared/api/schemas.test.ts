import { describe, expect, it } from 'vitest'
import { responseBodySchema, systemStatusSchema } from './schemas'

/** 统一响应体外层结构与 7.8 状态 schema 的边界校验。 */
describe('api schemas', () => {
  it('responseBody_acceptsUnifiedShape', () => {
    const result = responseBodySchema.safeParse({
      success: true,
      code: 'OK',
      message: null,
      details: null,
      data: { any: 'thing' },
      requestId: 'rid',
    })
    expect(result.success).toBe(true)
  })

  it('responseBody_rejectsMissingCode', () => {
    const result = responseBodySchema.safeParse({ success: true })
    expect(result.success).toBe(false)
  })

  it('systemStatus_acceptsFullShape', () => {
    const result = systemStatusSchema.safeParse({
      version: '0.0.1',
      chatModel: 'deepseek-flash',
      embeddingModel: 'embedding-3',
      embeddingDimensions: 1024,
      deepseekApiKeyConfigured: true,
      zhipuApiKeyConfigured: true,
      storageDirConfigured: true,
    })
    expect(result.success).toBe(true)
  })
})
