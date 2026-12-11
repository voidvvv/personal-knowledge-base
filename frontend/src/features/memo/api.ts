import { z } from 'zod'
import { request } from '@/shared/api/client'
import type { Page } from '@/shared/api/schemas'
import {
  memoFactSchema,
  memoPageSchema,
  memoSchema,
  type Memo,
  type MemoFact,
  type MemoSuggestionType,
} from './schemas'

export type { MemoSuggestionType } from './schemas'

const API_PREFIX = '/memos'

export interface MemoListParams {
  categoryId?: string
  keyword?: string
  validity?: 'VALID' | 'EXPIRED' | 'SUPERSEDED' | 'NOT_STARTED'
  /** 17.8.3：只列至少有一项 state=PENDING 建议的备忘。 */
  pendingSuggestion?: boolean
  sort?: 'recordedAt,desc' | 'recordedAt,asc'
  page?: number
  limit?: number
}

export interface MemoValidityInput {
  validFrom?: string | null
  validUntil?: string | null
}

export interface FactInput {
  subjectKey: string
  attributeKey: string
  valueType?: string
  valueText: string
  validFrom: string
  validUntil?: string | null
  evidenceText?: string | null
  confirm?: boolean
}

export async function fetchMemos(params: MemoListParams = {}): Promise<Page<Memo>> {
  const search = new URLSearchParams()
  if (params.categoryId) search.set('categoryId', params.categoryId)
  if (params.keyword) search.set('keyword', params.keyword)
  if (params.validity) search.set('validity', params.validity)
  if (params.pendingSuggestion === true) search.set('pendingSuggestion', 'true')
  if (params.sort) search.set('sort', params.sort)
  search.set('page', String(params.page ?? 1))
  search.set('limit', String(params.limit ?? 50))
  return request(memoPageSchema, `${API_PREFIX}?${search.toString()}`)
}

/** 17.4.1 详情：编号不存在或不是备忘时后端返回 404。 */
export async function fetchMemo(id: string): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}`)
}

/** 02·19.7 第 3 项（D71）：保存请求超时 15 秒；超时不自动重发，界面提示后由老板点重试。 */
export const MEMO_SAVE_TIMEOUT_MS = 15000

export interface MemoCreateInput {
  content: string
  categoryId?: string | null
  validFrom?: string | null
  validUntil?: string | null
  occurredAt?: string | null
  kind?: string | null
  /** 20.5：带图时走 multipart/form-data，字段名与 JSON 收法一致。 */
  images?: File[]
}

function memoCreateJsonBody(input: MemoCreateInput): Record<string, unknown> {
  const body: Record<string, unknown> = {
    content: input.content,
    categoryId: input.categoryId ?? null,
    occurredAt: input.occurredAt ?? null,
  }
  if (input.validFrom !== undefined) body.validFrom = input.validFrom
  if (input.validUntil !== undefined) body.validUntil = input.validUntil
  if (input.kind !== undefined) body.kind = input.kind
  return body
}

function memoCreateForm(input: MemoCreateInput, images: File[]): FormData {
  const form = new FormData()
  form.set('content', input.content)
  if (input.categoryId) form.set('categoryId', input.categoryId)
  if (input.validFrom) form.set('validFrom', input.validFrom)
  if (input.validUntil) form.set('validUntil', input.validUntil)
  if (input.occurredAt) form.set('occurredAt', input.occurredAt)
  if (input.kind) form.set('kind', input.kind)
  images.forEach((file) => form.append('images', file))
  return form
}

/**
 * 17.4.1 / 20.5 保存：不带图走 JSON（旧调用方兼容），带图走 multipart/form-data，
 * 正文与图片一次提交；保存不等入库，响应里的 processingStatus 为 PENDING。
 */
export async function createMemo(input: MemoCreateInput): Promise<Memo> {
  const images = input.images ?? []
  const controller = new AbortController()
  const timeout = setTimeout(() => controller.abort(), MEMO_SAVE_TIMEOUT_MS)
  try {
    const init: RequestInit = images.length > 0
      ? { method: 'POST', body: memoCreateForm(input, images), signal: controller.signal }
      : { method: 'POST', body: JSON.stringify(memoCreateJsonBody(input)), signal: controller.signal }
    return await request(memoSchema, API_PREFIX, init)
  } finally {
    clearTimeout(timeout)
  }
}

export async function updateMemo(id: string, input: {
  version: number
  content: string
  occurredAt?: string | null
  /** docs/05 §2.1（评审批次）：修改是全量替换，未编辑的类别/有效期必须原样带回，否则会被清空。 */
  kind?: string | null
  validFrom?: string | null
  validUntil?: string | null
}): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}`, {
    method: 'PUT',
    body: JSON.stringify({
      version: input.version,
      content: input.content,
      occurredAt: input.occurredAt ?? null,
      kind: input.kind ?? null,
      validFrom: input.validFrom ?? null,
      validUntil: input.validUntil ?? null,
    }),
  })
}

export async function deleteMemo(id: string): Promise<void> {
  await request(z.unknown(), `${API_PREFIX}/${id}`, { method: 'DELETE' })
}

/** 20.5 追加图片：multipart/form-data，可重复的文件部件 images，一次可多张；返回更新后的备忘。 */
export async function appendMemoImages(id: string, files: File[]): Promise<Memo> {
  const form = new FormData()
  files.forEach((file) => form.append('images', file))
  return request(memoSchema, `${API_PREFIX}/${id}/images`, { method: 'POST', body: form })
}

/** 20.5 删除一张图片：返回删除后的备忘对象。 */
export async function deleteMemoImage(id: string, imageId: string): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}/images/${imageId}`, { method: 'DELETE' })
}

/** 17.4.2 设或清除有效期：两条一起全量替换。 */
export async function setMemoValidity(id: string, input: MemoValidityInput): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}/validity`, {
    method: 'PUT',
    body: JSON.stringify({
      validFrom: input.validFrom ?? null,
      validUntil: input.validUntil ?? null,
    }),
  })
}

/** 17.4.2 标失效：服务端用 now 作有效期至。 */
export async function invalidateMemo(id: string): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}/invalidate`, { method: 'POST' })
}

/** 17.4.2 取代：把 {id} 这一条标成被 byMemoId 取代。 */
export async function supersedeMemo(id: string, byMemoId: string): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}/supersede`, {
    method: 'PUT',
    body: JSON.stringify({ byMemoId }),
  })
}

/** 17.4.2 撤销取代：没有取代关系时后端也返回 200。 */
export async function unsupersedeMemo(id: string): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}/supersede`, { method: 'DELETE' })
}

/** 17.8.4 采纳一项整理建议：成功返回更新后的备忘；已处理过 409，type 不存在 404。 */
export async function adoptMemoSuggestion(id: string, type: MemoSuggestionType): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}/suggestions/${type}/adopt`, { method: 'POST' })
}

/** 17.8.4 忽略一项整理建议：只改该项 state，备忘本身不变。 */
export async function ignoreMemoSuggestion(id: string, type: MemoSuggestionType): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}/suggestions/${type}/ignore`, { method: 'POST' })
}

/** 20.5 图片读取走原始字节，不能经统一 JSON request；返回浏览器可直接使用的 URL。 */
export function memoImageUrl(id: string, imageId: string): string {
  const base = import.meta.env.VITE_API_BASE_URL ?? ''
  return `${base}/api/v1${API_PREFIX}/${id}/images/${imageId}`
}

export async function fetchFacts(id: string, asOfValid?: string): Promise<MemoFact[]> {
  const search = new URLSearchParams()
  if (asOfValid) search.set('asOfValid', asOfValid)
  const query = search.toString()
  return request(z.array(memoFactSchema), `${API_PREFIX}/${id}/facts${query ? `?${query}` : ''}`)
}

export async function createFact(id: string, input: FactInput): Promise<MemoFact> {
  return request(memoFactSchema, `${API_PREFIX}/${id}/facts`, {
    method: 'POST',
    body: JSON.stringify({
      subjectKey: input.subjectKey,
      attributeKey: input.attributeKey,
      valueType: input.valueType ?? 'TEXT',
      valueText: input.valueText,
      validFrom: input.validFrom,
      validUntil: input.validUntil ?? null,
      evidenceText: input.evidenceText ?? null,
      confirm: input.confirm ?? false,
    }),
  })
}

export async function confirmFact(memoId: string, factId: string): Promise<MemoFact> {
  return request(memoFactSchema, `${API_PREFIX}/${memoId}/facts/${factId}/confirm`, { method: 'POST' })
}

export interface FactQuery {
  categoryId: string
  subjectKey: string
  attributeKey: string
  asOfValid?: string
  validFrom?: string
  validUntil?: string
}

function factQueryParams(query: FactQuery): string {
  const search = new URLSearchParams({
    categoryId: query.categoryId,
    subjectKey: query.subjectKey,
    attributeKey: query.attributeKey,
  })
  if (query.asOfValid) search.set('asOfValid', query.asOfValid)
  if (query.validFrom) search.set('validFrom', query.validFrom)
  if (query.validUntil) search.set('validUntil', query.validUntil)
  return search.toString()
}

/** 当前值：没有命中后端返回 404 MEMO_CURRENT_VALUE_MISSING（界面显示「缺少当前值」）。 */
export async function fetchCurrentFact(query: FactQuery): Promise<MemoFact> {
  return request(memoFactSchema, `/memo-facts/current?${factQueryParams(query)}`)
}

/** 历史：业务有效区间求交；补录的过去事实同样可见。 */
export async function fetchFactHistory(query: FactQuery): Promise<MemoFact[]> {
  return request(z.array(memoFactSchema), `/memo-facts/history?${factQueryParams(query)}`)
}
