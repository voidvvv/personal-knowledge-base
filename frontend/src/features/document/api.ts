import { z } from 'zod'
import { request } from '@/shared/api/client'
import {
  chunkPageSchema,
  chunkVectorSchema,
  documentPageSchema,
  documentSchema,
  uploadResultsSchema,
} from './schemas'

/**
 * 7.5 文档与切片 API。
 */
export interface DocumentListParams {
  categoryId?: string
  status?: string
  keyword?: string
  ids?: string[]
  sort?: 'createdAt,desc' | 'createdAt,asc'
  page?: number
  limit?: number
}

const API_PREFIX = '/documents'

function buildQuery(params: DocumentListParams): string {
  const search = new URLSearchParams()
  if (params.categoryId) {
    search.set('categoryId', params.categoryId)
  }
  if (params.status) {
    search.set('status', params.status)
  }
  if (params.keyword) {
    search.set('keyword', params.keyword)
  }
  if (params.ids && params.ids.length > 0) {
    search.set('ids', params.ids.join(','))
  }
  if (params.sort) {
    search.set('sort', params.sort)
  }
  if (params.page !== undefined) {
    search.set('page', String(params.page))
  }
  if (params.limit !== undefined) {
    search.set('limit', String(params.limit))
  }
  const query = search.toString()
  return query === '' ? API_PREFIX : `${API_PREFIX}?${query}`
}

export async function fetchDocuments(params: DocumentListParams = {}) {
  return request(documentPageSchema, buildQuery(params))
}

export async function fetchDocument(id: string) {
  return request(documentSchema, `${API_PREFIX}/${id}`)
}

export async function fetchDocumentChunks(documentId: string, keyword?: string, page = 1, limit = 20) {
  const search = new URLSearchParams({ page: String(page), limit: String(limit) })
  if (keyword) {
    search.set('keyword', keyword)
  }
  return request(chunkPageSchema, `${API_PREFIX}/${documentId}/chunks?${search.toString()}`)
}

export async function fetchChunkVector(chunkId: string) {
  return request(chunkVectorSchema, `/chunks/${chunkId}/vector`)
}

/** 8.1 上传：multipart 提交（分类必选；一次最多 5 个文件，超出分批提交）。 */
export async function uploadDocuments(categoryId: string, files: File[], copy?: { requestId: string; baseline: string } | string[]) {
  const form = new FormData()
  form.append('categoryId', categoryId)
  if (Array.isArray(copy)) {
    copy.forEach((id) => form.append('requestIds', id))
  } else if (copy) {
    form.append('copyRequestId', copy.requestId)
    form.append('copyBaseline', copy.baseline)
  }
  files.forEach((file) => form.append('file', file))
  return request(uploadResultsSchema, API_PREFIX, { method: 'POST', body: form })
}

export async function moveDocument(id: string, destination: string, confirmation: string) {
  const query = new URLSearchParams({ destination, confirmation })
  await request(z.unknown(), `${API_PREFIX}/${id}/move?${query}`, { method: 'POST' })
}

export async function deleteDocument(id: string, confirmation?: string): Promise<void> {
  const query = confirmation ? '?confirmation=' + encodeURIComponent(confirmation) : ''
  await request(z.unknown(), `${API_PREFIX}/${id}${query}`, { method: 'DELETE' })
}

export async function retryDocument(id: string): Promise<void> {
  await request(z.unknown(), `${API_PREFIX}/${id}/retry`, { method: 'POST' })
}
