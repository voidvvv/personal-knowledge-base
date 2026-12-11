import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/shared/api/client'
import { createCategory, deleteCategory, fetchCategories, updateCategory, type CategoryInput, type CategoryUpdateInput } from './api'

/** 7.4 响应样本（Zod 边界校验通过的最小完整形状）。 */
const sample = {
  id: '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f',
  name: '技术文档',
  description: null,
  documentCount: 0,
  descriptionPresent: false,
  readyDocumentCount: 0,
  memoCount: 0,
  chunkCount: 0,
  version: 0,
  createdAt: '2026-12-05T02:00:00Z',
  updatedAt: '2026-12-05T02:00:00Z',
}

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify({
    success: true,
    code: 'OK',
    message: null,
    details: null,
    data: body,
    requestId: 'rid',
  }), { status, headers: { 'Content-Type': 'application/json' } })
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('category api', () => {
  it('fetchCategories_buildsPaginationAndKeywordQuery', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({
      items: [sample],
      total: 1,
      page: 2,
      limit: 50,
    }))
    vi.stubGlobal('fetch', fetchMock)
    const page = await fetchCategories({ page: 2, limit: 50, keyword: '技术' })
    expect(page.total).toBe(1)
    expect(page.items[0]?.name).toBe('技术文档')
    const url = fetchMock.mock.calls[0]?.[0] as string
    expect(url).toContain('/api/v1/categories?')
    expect(url).toContain('page=2')
    expect(url).toContain('limit=50')
    expect(url).toContain('keyword=')
  })

  it('fetchCategories_omitsDefaultParams', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({ items: [], total: 0, page: 1, limit: 20 }))
    vi.stubGlobal('fetch', fetchMock)
    await fetchCategories()
    const url = fetchMock.mock.calls[0]?.[0] as string
    expect(url).toBe('/api/v1/categories')
  })

  it('createCategory_postsBody', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(sample, 201))
    vi.stubGlobal('fetch', fetchMock)
    const input: CategoryInput = { name: '  名称  ', description: null }
    const created = await createCategory(input)
    expect(created.name).toBe('技术文档')
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit
    expect(init.method).toBe('POST')
    expect(init.body).toBe(JSON.stringify({ name: '  名称  ', description: null }))
  })

  it('updateCategory_putsBodyWithVersion', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(sample))
    vi.stubGlobal('fetch', fetchMock)
    const input: CategoryUpdateInput = { name: '新名', description: '描述', version: 3 }
    await updateCategory('id-1', input)
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit
    expect(init.method).toBe('PUT')
    expect(init.body).toBe(JSON.stringify({ name: '新名', description: '描述', version: 3 }))
  })

  it('deleteCategory_callsDeleteWithForceFlag', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(null))
    vi.stubGlobal('fetch', fetchMock)
    await deleteCategory('id-1', true)
    const init = fetchMock.mock.calls[0]?.[1] as RequestInit
    expect(init.method).toBe('DELETE')
    const url = fetchMock.mock.calls[0]?.[0] as string
    expect(url).toContain('force=true')
  })

  it('fetchCategories_errorBody_throwsApiError', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({
      success: false,
      code: 'CATEGORY_NAME_DUPLICATE',
      message: '知识库名称已存在',
      details: null,
      data: null,
      requestId: 'rid',
    }), { status: 409, headers: { 'Content-Type': 'application/json' } })))
    await expect(fetchCategories()).rejects.toBeInstanceOf(ApiError)
  })
})
