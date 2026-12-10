import { z } from 'zod'
import { pageSchema } from '@/shared/api/schemas'

/** 17.4 备忘对象（docs/05 §2.1 增补 archivedAt/purgedAt）。 */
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
  archivedAt: z.string().nullable(),
  purgedAt: z.string().nullable(),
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

export const memoRevisionSchema = z.object({
  id: z.uuid(),
  /** docs/05 §2.3 评审批次：修订自身的独立标识（不是业务版本号）。 */
  revisionNo: z.number().int(),
  documentId: z.uuid(),
  version: z.number().int(),
  content: z.string(),
  kind: z.string().nullable(),
  validFrom: z.string().nullable(),
  validUntil: z.string().nullable(),
  changeType: z.string(),
  changeNote: z.string().nullable(),
  createdAt: z.string(),
})

export type MemoRevision = z.infer<typeof memoRevisionSchema>
