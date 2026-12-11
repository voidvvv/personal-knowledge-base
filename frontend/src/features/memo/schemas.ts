import { z } from 'zod'
import { pageSchema } from '@/shared/api/schemas'

/** 20.5 备忘对象里的 images 数组项（rec_error 不出接口，识别留给里程碑六）。 */
export const memoImageSchema = z.object({
  imageId: z.uuid(),
  seq: z.number().int(),
  mimeType: z.string(),
  byteSize: z.number(),
  recState: z.string(),
  recText: z.string().nullable(),
  recEdited: z.boolean(),
})

export type MemoImage = z.infer<typeof memoImageSchema>

export const memoSchema = z.object({
  id: z.uuid(),
  categoryId: z.uuid(),
  categoryName: z.string(),
  content: z.string(),
  recordedAt: z.string(),
  updatedAt: z.string(),
  version: z.number().int(),
  kind: z.string().nullable(),
  validFrom: z.string().nullable(),
  validUntil: z.string().nullable(),
  /** docs/05 §8：事件发生时间；老数据为空表示未知。 */
  occurredAt: z.string().nullable().optional(),
  supersededBy: z.uuid().nullable(),
  supersededAt: z.string().nullable(),
  validity: z.enum(['VALID', 'EXPIRED', 'SUPERSEDED', 'NOT_STARTED']),
  processingStatus: z.string().nullable(),
  errorCode: z.string().nullable(),
  errorMessage: z.string().nullable(),
  chunkCount: z.number(),
  organizeStatus: z.string(),
  suggestions: z.unknown(),
  /** V18/20.5：列表、详情、保存与修改的响应都带；旧接口夹具缺失时按空数组处理。 */
  images: z.array(memoImageSchema).optional(),
})

export type Memo = z.infer<typeof memoSchema>

export const memoPageSchema = pageSchema(memoSchema)

/** docs/05 §2.4 事实版本。 */
export const memoFactSchema = z.object({
  id: z.uuid(),
  documentId: z.uuid(),
  categoryId: z.uuid(),
  subjectKey: z.string(),
  attributeKey: z.string(),
  valueType: z.string(),
  valueText: z.string(),
  validFrom: z.string(),
  validUntil: z.string().nullable(),
  recordedAt: z.string(),
  sourceRevision: z.number().int(),
  evidenceStart: z.number().int(),
  evidenceEnd: z.number().int().nullable(),
  evidenceText: z.string().nullable(),
  status: z.enum(['CANDIDATE', 'CONFIRMED', 'RETRACTED']),
  supersededBy: z.uuid().nullable(),
})

export type MemoFact = z.infer<typeof memoFactSchema>
