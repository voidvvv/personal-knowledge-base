import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  deleteDocument,
  fetchChunkVector,
  fetchDocumentChunks,
  fetchDocuments,
  retryDocument,
  uploadDocuments,
} from './api'

const documentSample = {
  id: 'a1b2c3d4-0000-4000-8000-000000000001',
  categoryId: '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f',
  categoryName: '技术文档',
  sourceType: 'UPLOAD',
  title: '指南',
  status: 'READY',
  errorCode: null,
  errorMessage: null,
  fileName: '指南.txt',
  fileExtension: 'txt',
  mimeType: 'text/plain',
  fileSize: 60,
  sourceUrl: null,
  finalUrl: null,
  charCount: 60,
  chunkCount: 1,
  embeddingModel: 'embedding-3',
  embeddingDimensions: 1024,
  processingAttempts: 1,
  createdAt: '2026-12-05T02:00:00Z',
  updatedAt: '2026-12-05T02:00:42Z',
  processedAt: '2026-12-05T02:00:42Z',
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

describe('document api', () => {
  it('fetchDocuments_buildsFilterQuery', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({ items: [documentSample], total: 1, page: 1, limit: 20 }))
    vi.stubGlobal('fetch', fetchMock)
    const page = await fetchDocuments({ categoryId: 'cat-1', status: 'READY', keyword: '指南', sort: 'createdAt,asc', page: 2, limit: 50 })
    expect(page.items).toHaveLength(1)
    expect(page.items[0].status).toBe('READY')
    const url = String(fetchMock.mock.calls[0][0])
    expect(url).toContain('/api/v1/documents?')
    expect(url).toContain('categoryId=cat-1')
    expect(url).toContain('status=READY')
    expect(url).toContain('keyword=' + encodeURIComponent('指南'))
    expect(url).toContain('sort=createdAt')
    expect(url).toContain('page=2')
  })

  it('fetchDocuments_encodesIdsForPolling', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({ items: [], total: 0, page: 1, limit: 20 }))
    vi.stubGlobal('fetch', fetchMock)
    await fetchDocuments({ ids: ['id-1', 'id-2'] })
    expect(String(fetchMock.mock.calls[0][0])).toContain('ids=id-1%2Cid-2')
  })

  it('fetchDocumentChunks_buildsKeywordQuery', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({ items: [], total: 0, page: 1, limit: 20 }))
    vi.stubGlobal('fetch', fetchMock)
    await fetchDocumentChunks('doc-1', '向量', 1, 20)
    const url = String(fetchMock.mock.calls[0][0])
    expect(url).toContain('/documents/doc-1/chunks')
    expect(url).toContain('keyword=' + encodeURIComponent('向量'))
  })

  it('fetchChunkVector_parsesValues', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({ chunkId: 'a1b2c3d4-0000-4000-8000-000000000009', model: 'embedding-3', dimensions: 2, norm: 1, values: [0.1, 0.2] }))
    vi.stubGlobal('fetch', fetchMock)
    const vector = await fetchChunkVector('c1')
    expect(vector.values).toEqual([0.1, 0.2])
    expect(vector.dimensions).toBe(2)
  })

  it('uploadDocuments_sendsMultipartWithoutJsonContentType', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({
      results: [{ fileName: 'a.txt', accepted: true, documentId: 'a1b2c3d4-0000-4000-8000-000000000008' }],
    }))
    vi.stubGlobal('fetch', fetchMock)
    const file = new File(['内容'], 'a.txt', { type: 'text/plain' })
    const results = await uploadDocuments('cat-1', [file])
    expect(results.results[0].accepted).toBe(true)
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('POST')
    expect(init.body).toBeInstanceOf(FormData)
    const headers = init.headers as Record<string, string>
    expect(headers['Content-Type']).toBeUndefined()
  })

  it('deleteDocument_usesDeleteMethod', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(null))
    vi.stubGlobal('fetch', fetchMock)
    await deleteDocument('d1')
    expect((fetchMock.mock.calls[0][1] as RequestInit).method).toBe('DELETE')
  })

  it('retryDocument_postsRetry', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(null))
    vi.stubGlobal('fetch', fetchMock)
    await retryDocument('d1')
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('POST')
    expect(String(fetchMock.mock.calls[0][0])).toContain('/retry')
  })
})
