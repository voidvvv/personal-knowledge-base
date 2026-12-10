import { z } from 'zod'
import { request } from '@/shared/api/client'
import type { Page } from '@/shared/api/schemas'
import {
  memoFactSchema,
  memoPageSchema,
  memoRevisionSchema,
  memoSchema,
  type Memo,
  type MemoFact,
  type MemoRevision,
} from './schemas'

const API_PREFIX = '/memos'

export interface MemoListParams {
  categoryId?: string
  includeArchived?: boolean
  page?: number
  limit?: number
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
  if (params.includeArchived) search.set('includeArchived', 'true')
  search.set('page', String(params.page ?? 1))
  search.set('limit', String(params.limit ?? 50))
  return request(memoPageSchema, `${API_PREFIX}?${search.toString()}`)
}

export async function createMemo(input: { content: string; categoryId?: string; occurredAt?: string }): Promise<Memo> {
  return request(memoSchema, API_PREFIX, {
    method: 'POST',
    body: JSON.stringify({ content: input.content, categoryId: input.categoryId ?? null,
      occurredAt: input.occurredAt ?? null }),
  })
}

export async function updateMemo(id: string, input: {
  version: number
  content: string
  occurredAt?: string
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

export async function archiveMemo(id: string): Promise<void> {
  await request(z.unknown(), `${API_PREFIX}/${id}`, { method: 'DELETE' })
}

export async function restoreMemo(id: string): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}/restore`, { method: 'POST' })
}

export async function purgeMemo(id: string): Promise<Memo> {
  return request(memoSchema, `${API_PREFIX}/${id}/purge`, { method: 'POST' })
}

export async function fetchRevisions(id: string): Promise<MemoRevision[]> {
  return request(z.array(memoRevisionSchema), `${API_PREFIX}/${id}/revisions`)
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
