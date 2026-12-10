import { z, type ZodType } from 'zod'

/**
 * 7.2 统一响应体外层结构（Zod 边界校验）。
 */
export const responseBodySchema = z.object({
  success: z.boolean(),
  code: z.string(),
  message: z.string().nullable(),
  details: z
    .array(z.object({ field: z.string(), message: z.string() }))
    .nullable(),
  requestId: z.string().nullable().optional(),
  data: z.unknown().optional(),
})

/**
 * 7.2 分页数据的 data 形状（items/total/page/limit），item 形状由调用方注入。
 */
export interface Page<T> {
  items: T[]
  total: number
  page: number
  limit: number
}

export function pageSchema<T>(itemSchema: ZodType<T>) {
  return z.object({
    items: z.array(itemSchema),
    total: z.number(),
    page: z.number(),
    limit: z.number(),
  })
}

/**
 * 7.4 知识库类型。version 供前端乐观锁使用（方案字段之外的补充，已记入开发进度文档）。
 */
export const categorySchema = z.object({
  id: z.uuid(),
  name: z.string(),
  description: z.string().nullable(),
  descriptionPresent: z.boolean(),
  documentCount: z.number(),
  readyDocumentCount: z.number(),
  memoCount: z.number(),
  chunkCount: z.number(),
  version: z.number().int(),
  createdAt: z.string(),
  updatedAt: z.string(),
})

export type Category = z.infer<typeof categorySchema>

/**
 * 7.8 系统状态。
 */
export const systemStatusSchema = z.object({
  version: z.string(),
  chatModel: z.string(),
  embeddingModel: z.string(),
  embeddingDimensions: z.number(),
  deepseekApiKeyConfigured: z.boolean(),
  zhipuApiKeyConfigured: z.boolean(),
  storageDirConfigured: z.boolean(),
})

export type SystemStatus = z.infer<typeof systemStatusSchema>
