import { z } from 'zod'
import { request } from '@/shared/api/client'
import { categorySchema, pageSchema, type Category, type Page } from '@/shared/api/schemas'

/** 7.4 列表查询参数。page 从 1；limit 1-100；keyword 按名称模糊匹配。 */
export interface CategoryListParams {
  page?: number
  limit?: number
  keyword?: string
}

/** 创建/更新请求体（7.4：业务字段只有名称与描述；更新可带 version 乐观锁）。 */
export interface CategoryInput {
  name: string
  description?: string | null
}

export interface CategoryUpdateInput extends CategoryInput {
  version?: number
}

const API_PREFIX = '/categories'

export async function fetchCategories(params: CategoryListParams = {}): Promise<Page<Category>> {
  const search = new URLSearchParams()
  if (params.page !== undefined) {
    search.set('page', String(params.page))
  }
  if (params.limit !== undefined) {
    search.set('limit', String(params.limit))
  }
  if (params.keyword) {
    search.set('keyword', params.keyword)
  }
  const query = search.toString()
  const path = query !== '' ? `${API_PREFIX}?${query}` : API_PREFIX
  return request(pageSchema(categorySchema), path)
}

export async function fetchCategory(id: string): Promise<Category> {
  return request(categorySchema, `${API_PREFIX}/${id}`)
}

export async function createCategory(input: CategoryInput): Promise<Category> {
  return request(categorySchema, API_PREFIX, {
    method: 'POST',
    body: JSON.stringify({
      name: input.name,
      description: input.description ?? null,
    }),
  })
}

export async function updateCategory(id: string, input: CategoryUpdateInput): Promise<Category> {
  return request(categorySchema, `${API_PREFIX}/${id}`, {
    method: 'PUT',
    body: JSON.stringify({
      name: input.name,
      description: input.description ?? null,
      version: input.version,
    }),
  })
}

export async function deleteCategory(id: string, force = false, confirmation?: string): Promise<void> {
  const token = force && confirmation ? '&confirmation=' + encodeURIComponent(confirmation) : ''
  await request(z.unknown(), `${API_PREFIX}/${id}${force ? '?force=true' : ''}${token}`, {
    method: 'DELETE',
  })
}
