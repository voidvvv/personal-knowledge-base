import { z } from 'zod'
import { pageSchema } from '@/shared/api/schemas'

/**
 * 7.7 会话与消息对象（Zod 边界校验）。
 */
export const chatSessionSchema = z.object({
  id: z.uuid(),
  categoryIds: z.array(z.uuid()).min(1).max(10),
  title: z.string(),
  createdAt: z.string(),
  updatedAt: z.string(),
})

export type ChatSession = z.infer<typeof chatSessionSchema>

export const chatCitationSchema = z.object({
  rank: z.number().int(),
  chunkId: z.uuid(),
  documentId: z.uuid(),
  documentTitle: z.string(),
  categoryName: z.string().nullable(),
  chunkIndex: z.number().int(),
  content: z.string(),
  similarity: z.number(),
  documentExists: z.boolean(),
  fileState: z.string().nullable().optional(),
  fileRevision: z.number().nullable().optional(),
  fileCategory: z.uuid().nullable().optional(),
  /** 17.2.4：新引用带来源类型与记录时间；老引用（两列为空）为 null，界面按文档处理。 */
  sourceType: z.string().nullable(),
  recordedAt: z.string().nullable(),
  /** docs/05 §3：是否在回答里实际引用；老消息缺省按未标记处理。 */
  referenced: z.boolean().optional(),
})

export type ChatCitation = z.infer<typeof chatCitationSchema>

/**
 * FR-N6 引用缩略图的最小发现项：只含编号/顺序/类型/字节数，不含存储键或图片文字。
 * 老引用没有图片字段时，按 citation 的现存 MEMO id 懒加载这个列表。
 */
export const memoImageSummarySchema = z.object({
  imageId: z.uuid(),
  seq: z.number().int(),
  mimeType: z.string(),
  byteSize: z.number(),
})

export type MemoImageSummary = z.infer<typeof memoImageSummarySchema>

export const chatMessageSchema = z.object({
  id: z.uuid(),
  sessionId: z.uuid(),
  role: z.enum(['USER', 'ASSISTANT']),
  content: z.string(),
  status: z.enum(['COMPLETE', 'ABORTED', 'ERROR']),
  errorMessage: z.string().nullable(),
  model: z.string().nullable(),
  usage: z.object({ promptTokens: z.number().int(), completionTokens: z.number().int() }).nullable(),
  citations: z.array(chatCitationSchema),
  createdAt: z.string(),
})

export type ChatMessage = z.infer<typeof chatMessageSchema>

export const chatMessagePageSchema = pageSchema(chatMessageSchema)
