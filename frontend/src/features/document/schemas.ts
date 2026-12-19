import { z } from 'zod'
import { pageSchema } from '@/shared/api/schemas'

/**
 * 7.5 文档对象（Zod 边界校验）。
 */
export const documentSchema = z.object({
  id: z.uuid(),
  categoryId: z.uuid(),
  categoryName: z.string(),
  sourceType: z.enum(['UPLOAD', 'WEB']),
  title: z.string(),
  status: z.enum(['PENDING', 'PROCESSING', 'READY', 'FAILED']),
  errorCode: z.string().nullable(),
  errorMessage: z.string().nullable(),
  fileName: z.string().nullable(),
  fileExtension: z.string().nullable(),
  mimeType: z.string().nullable(),
  fileSize: z.number().nullable(),
  sourceUrl: z.string().nullable(),
  finalUrl: z.string().nullable(),
  charCount: z.number(),
  chunkCount: z.number(),
  embeddingModel: z.string().nullable(),
  embeddingDimensions: z.number().nullable(),
  processingAttempts: z.number(),
  createdAt: z.string(),
  updatedAt: z.string(),
  processedAt: z.string().nullable(),
})

export type DocumentItem = z.infer<typeof documentSchema>

export const documentPageSchema = pageSchema(documentSchema)

/**
 * 7.5 切片列表项（不含向量数值）。
 */
export const chunkSchema = z.object({
  id: z.uuid(),
  documentId: z.uuid(),
  chunkIndex: z.number(),
  headingPath: z.string().nullable(),
  content: z.string(),
  charCount: z.number(),
  embeddingModel: z.string().nullable(),
  embeddingDimensions: z.number().nullable(),
})

export type ChunkItem = z.infer<typeof chunkSchema>

export const chunkPageSchema = pageSchema(chunkSchema)

/**
 * 7.5 向量详情。
 */
export const chunkVectorSchema = z.object({
  chunkId: z.uuid(),
  model: z.string(),
  dimensions: z.number(),
  norm: z.number(),
  values: z.array(z.number()),
})

export type ChunkVector = z.infer<typeof chunkVectorSchema>

/**
 * 7.5 上传结果（逐文件）。
 */
export const uploadItemSchema = z.object({
  fileName: z.string(),
  accepted: z.boolean(),
  unchanged: z.boolean().optional(),
  copyBaseline: z.string().nullable().optional(),
  matches: z.array(z.object({
    id: z.uuid(), fileName: z.string().nullable(), fileSize: z.number().nullable(), status: z.string(),
    wikiPages: z.number().optional(), digest: z.string().nullable().optional(), createdAt: z.string().nullable().optional(),
  })).optional(),
  documentId: z.uuid().nullable().optional(),
  code: z.string().nullable().optional(),
  message: z.string().nullable().optional(),
})

export const uploadResultsSchema = z.object({
  results: z.array(uploadItemSchema),
})
