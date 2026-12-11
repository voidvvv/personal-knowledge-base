import { z } from 'zod'
import { pageSchema } from '@/shared/api/schemas'

/**
 * 20.5 / 17.9 备忘对象里的 images 数组项：识别状态、AI 文字、是否改过、失败原因。
 * recState 取值 PENDING（待识别）/PROCESSING（识别中）/DONE/FAILED/DISABLED。
 */
export const memoImageSchema = z.object({
  imageId: z.uuid(),
  seq: z.number().int(),
  mimeType: z.string(),
  byteSize: z.number(),
  recState: z.string(),
  recText: z.string().nullable(),
  recEdited: z.boolean(),
  /** 里程碑六：失败原因，界面提示用；旧夹具缺字段按空处理。 */
  recError: z.string().nullable().optional(),
})

export type MemoImage = z.infer<typeof memoImageSchema>

/** 17.8.3 一项整理建议：三类共用，未用到的字段为空；state 由采纳/忽略改写。 */
export const memoSuggestionSchema = z.object({
  type: z.enum(['kind', 'validity', 'supersede']),
  state: z.enum(['PENDING', 'ADOPTED', 'IGNORED']),
  value: z.string().nullable().optional(),
  validFrom: z.string().nullable().optional(),
  validUntil: z.string().nullable().optional(),
  evidence: z.string().nullable().optional(),
  targetMemoId: z.uuid().nullable().optional(),
  /** 目标正文前 30 字；目标已删除时后端给空串。 */
  targetPreview: z.string().nullable().optional(),
  reason: z.string().nullable().optional(),
})

export type MemoSuggestion = z.infer<typeof memoSuggestionSchema>

export type MemoSuggestionType = MemoSuggestion['type']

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
  /** 17.8.3：空/旧数据缺字段时按空数组处理，保持数组语义。 */
  suggestions: z.array(memoSuggestionSchema).optional().default([]),
  /** V18/20.5：列表、详情、保存与修改的响应都带；旧接口夹具缺失时按空数组处理。 */
  images: z.array(memoImageSchema).optional(),
  /** 17.9.3 按条识别开关；旧夹具缺失时按默认开处理。 */
  imageRecognitionEnabled: z.boolean().optional(),
  /** 17.9.3 备忘一级识别状态：NONE/DISABLED/PENDING/DONE/FAILED。 */
  imageRecognitionStatus: z.string().optional(),
})

export type Memo = z.infer<typeof memoSchema>

/** 列表「待整理」记号看建议项自己的 state，不看 organizeStatus（那是整理任务状态）。 */
export function hasPendingSuggestion(memo: Pick<Memo, 'suggestions'>): boolean {
  return (memo.suggestions ?? []).some((suggestion) => suggestion.state === 'PENDING')
}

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
