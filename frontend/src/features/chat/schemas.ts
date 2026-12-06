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
})

export type ChatCitation = z.infer<typeof chatCitationSchema>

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
