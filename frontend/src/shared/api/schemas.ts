import { z } from 'zod'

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
