import { z } from 'zod'

/**
 * 7.6 网页采集结果（Zod 边界校验）。
 */
export const webPageResultSchema = z.object({
  documentId: z.uuid(),
  status: z.enum(['PENDING', 'PROCESSING', 'READY', 'FAILED']),
  errorCode: z.string().nullable(),
  errorMessage: z.string().nullable(),
  title: z.string(),
  changed: z.boolean(),
})

export type WebPageResult = z.infer<typeof webPageResultSchema>
