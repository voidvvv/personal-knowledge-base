import { describe, expect, it } from 'vitest'
import { categorySchema, pageSchema, responseBodySchema, systemStatusSchema } from './schemas'

/** 7.4 知识库类型样本（JSON 合法字段）。 */
const categorySample = {
  id: '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f',
  name: '技术文档',
  description: '项目相关的技术资料',
  documentCount: 12,
  descriptionPresent: true,
  readyDocumentCount: 10,
  memoCount: 3,
  chunkCount: 1532,
  version: 2,
  createdAt: '2026-12-05T02:00:00Z',
  updatedAt: '2026-12-05T02:00:00Z',
}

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

describe('category schemas', () => {
  it('category_acceptsFullShape', () => {
    const result = categorySchema.safeParse(categorySample)
    expect(result.success).toBe(true)
  })

  it('category_rejectsMissingVersion', () => {
    const result = categorySchema.safeParse({ ...categorySample, version: undefined })
    expect(result.success).toBe(false)
  })

  it('pageSchema_parsesCategoryPage', () => {
    const result = pageSchema(categorySchema).safeParse({
      items: [categorySample],
      total: 1,
      page: 1,
      limit: 20,
    })
    expect(result.success).toBe(true)
    expect(result.success && result.data.total).toBe(1)
  })

  it('pageSchema_rejectsWrongCaseKey', () => {
    const result = pageSchema(categorySchema).safeParse({
      items: [categorySample],
      total: 1,
      Page: 1,
      limit: 20,
    })
    expect(result.success).toBe(false)
  })
})

describe('category schemas v2', () => {
  it('category_requiresDescriptionPresent', () => {
    const missing = { ...categorySample } as Record<string, unknown>
    delete missing.descriptionPresent
    expect(categorySchema.safeParse(missing).success).toBe(false)
  })
})
