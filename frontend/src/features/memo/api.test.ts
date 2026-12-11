import { afterEach, describe, expect, it, vi } from 'vitest'
import {
  adoptMemoSuggestion,
  appendMemoImages,
  confirmFact,
  createFact,
  createMemo,
  deleteMemo,
  deleteMemoImage,
  fetchCurrentFact,
  fetchFactHistory,
  fetchFacts,
  fetchMemo,
  fetchMemos,
  ignoreMemoSuggestion,
  invalidateMemo,
  MEMO_SAVE_TIMEOUT_MS,
  memoImageUrl,
  memoImageThumbnailUrl,
  retryMemoImageRecognition,
  setMemoValidity,
  supersedeMemo,
  unsupersedeMemo,
  updateMemo,
  updateMemoImageText,
} from './api'

const MEMO_ID = '11111111-1111-4111-8111-111111111111'
const IMAGE_ID = '33333333-3333-4333-8333-333333333333'
const CATEGORY_ID = '22222222-2222-4222-8222-222222222222'
const FACT_ID = '44444444-4444-4444-8444-444444444444'

const memoImage = {
  imageId: IMAGE_ID,
  seq: 1,
  mimeType: 'image/jpeg',
  byteSize: 128,
  recState: 'PENDING',
  recText: null,
  recEdited: false,
}

const memoSample = {
  id: MEMO_ID,
  categoryId: CATEGORY_ID,
  categoryName: '备忘',
  content: '供应商 A 的联系人换成李工了',
  recordedAt: '2026-12-10T06:32:00Z',
  updatedAt: '2026-12-10T06:32:01Z',
  version: 2,
  kind: 'EVENT',
  validFrom: null,
  validUntil: null,
  occurredAt: '2026-12-09T16:00:00Z',
  supersededBy: null,
  supersededAt: null,
  validity: 'VALID',
  processingStatus: 'READY',
  errorCode: null,
  errorMessage: null,
  chunkCount: 1,
  organizeStatus: 'NONE',
  suggestions: [],
  images: [memoImage],
}

const factSample = {
  id: FACT_ID,
  documentId: MEMO_ID,
  categoryId: CATEGORY_ID,
  subjectKey: '供应商 A',
  attributeKey: '联系人',
  valueType: 'TEXT',
  valueText: '李工',
  validFrom: '2026-12-09T16:00:00Z',
  validUntil: null,
  recordedAt: '2026-12-10T06:32:00Z',
  sourceRevision: 1,
  evidenceStart: 0,
  evidenceEnd: null,
  evidenceText: null,
  status: 'CONFIRMED',
  supersededBy: null,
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
  vi.unstubAllEnvs()
})

describe('memo api', () => {
  it('fetchMemos_buildsListQueryAndParsesImages', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({
      items: [memoSample], total: 1, page: 1, limit: 20,
    }))
    vi.stubGlobal('fetch', fetchMock)
    const page = await fetchMemos({
      categoryId: CATEGORY_ID,
      keyword: '李工',
      validity: 'VALID',
      sort: 'recordedAt,asc',
      page: 2,
      limit: 20,
    })
    expect(page.items[0].images?.[0].imageId).toBe(IMAGE_ID)
    const url = String(fetchMock.mock.calls[0][0])
    expect(url).toContain('/api/v1/memos?')
    expect(url).toContain(`categoryId=${CATEGORY_ID}`)
    expect(url).toContain('keyword=' + encodeURIComponent('李工'))
    expect(url).toContain('validity=VALID')
    expect(url).toContain('sort=recordedAt')
    expect(url).toContain('page=2')
    expect(url).toContain('limit=20')
  })

  it('fetchMemos_defaultsPageAndLimit', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({ items: [], total: 0, page: 1, limit: 50 }))
    vi.stubGlobal('fetch', fetchMock)
    await fetchMemos()
    const url = String(fetchMock.mock.calls[0][0])
    expect(url).toContain('page=1')
    expect(url).toContain('limit=50')
    expect(url).not.toContain('keyword=')
  })

  it('fetchMemos_sendsPendingSuggestionFilter', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse({ items: [], total: 0, page: 1, limit: 50 }))
    vi.stubGlobal('fetch', fetchMock)
    await fetchMemos({ pendingSuggestion: true })
    expect(String(fetchMock.mock.calls[0][0])).toContain('pendingSuggestion=true')
  })

  it('fetchMemo_getsDetail', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    const memo = await fetchMemo(MEMO_ID)
    expect(memo.id).toBe(MEMO_ID)
    expect(String(fetchMock.mock.calls[0][0])).toContain(`/api/v1/memos/${MEMO_ID}`)
  })

  it('fetchMemo_toleratesMissingImagesArray', async () => {
    const withoutImages: Record<string, unknown> = { ...memoSample }
    delete withoutImages.images
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(withoutImages))
    vi.stubGlobal('fetch', fetchMock)
    const memo = await fetchMemo(MEMO_ID)
    expect(memo.images).toBeUndefined()
  })

  it('appendMemoImages_postsMultipartWithRepeatedImagesPart', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample, 201))
    vi.stubGlobal('fetch', fetchMock)
    const first = new File(['a'], 'a.jpg', { type: 'image/jpeg' })
    const second = new File(['b'], 'b.jpg', { type: 'image/jpeg' })
    await appendMemoImages(MEMO_ID, [first, second])
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('POST')
    expect(init.body).toBeInstanceOf(FormData)
    expect((init.body as FormData).getAll('images')).toHaveLength(2)
    expect((init.headers as Record<string, string>)['Content-Type']).toBeUndefined()
    expect(String(fetchMock.mock.calls[0][0])).toContain(`/memos/${MEMO_ID}/images`)
  })

  it('deleteMemoImage_usesDelete', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    await deleteMemoImage(MEMO_ID, IMAGE_ID)
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('DELETE')
    expect(String(fetchMock.mock.calls[0][0])).toContain(`/memos/${MEMO_ID}/images/${IMAGE_ID}`)
  })

  it('updateMemoImageText_putsTextToScopedImagePath', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    await updateMemoImageText(MEMO_ID, IMAGE_ID, '改过的识别文字')
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('PUT')
    expect(JSON.parse(String(init.body))).toEqual({ text: '改过的识别文字' })
    expect(String(fetchMock.mock.calls[0][0])).toContain(
      `/memos/${MEMO_ID}/images/${IMAGE_ID}/text`,
    )
  })

  it('retryMemoImageRecognition_postsToMemoRetryPath', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    await retryMemoImageRecognition(MEMO_ID)
    expect((fetchMock.mock.calls[0][1] as RequestInit).method).toBe('POST')
    expect(String(fetchMock.mock.calls[0][0])).toContain(`/memos/${MEMO_ID}/image-text/retry`)
  })

  it('memoImageThumbnailUrl_buildsScopedThumbnailUrl', () => {
    expect(memoImageThumbnailUrl(MEMO_ID, IMAGE_ID)).toBe(
      `/api/v1/memos/${MEMO_ID}/images/${IMAGE_ID}/thumbnail`,
    )
  })

  it('setMemoValidity_putsFullReplacement', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    await setMemoValidity(MEMO_ID, { validFrom: '2026-12-01', validUntil: null })
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('PUT')
    expect(JSON.parse(String(init.body))).toEqual({ validFrom: '2026-12-01', validUntil: null })
    expect(String(fetchMock.mock.calls[0][0])).toContain(`/memos/${MEMO_ID}/validity`)
  })

  it('invalidateMemo_postsInvalidate', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    await invalidateMemo(MEMO_ID)
    expect((fetchMock.mock.calls[0][1] as RequestInit).method).toBe('POST')
    expect(String(fetchMock.mock.calls[0][0])).toContain(`/memos/${MEMO_ID}/invalidate`)
  })

  it('supersedeMemo_putsTargetId', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    await supersedeMemo(MEMO_ID, CATEGORY_ID)
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('PUT')
    expect(JSON.parse(String(init.body))).toEqual({ byMemoId: CATEGORY_ID })
    expect(String(fetchMock.mock.calls[0][0])).toContain(`/memos/${MEMO_ID}/supersede`)
  })

  it('unsupersedeMemo_deletesRelation', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    await unsupersedeMemo(MEMO_ID)
    expect((fetchMock.mock.calls[0][1] as RequestInit).method).toBe('DELETE')
    expect(String(fetchMock.mock.calls[0][0])).toContain(`/memos/${MEMO_ID}/supersede`)
  })

  it('adoptAndIgnoreSuggestion_postTypeScopedPaths', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse(memoSample))
      .mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    await adoptMemoSuggestion(MEMO_ID, 'validity')
    await ignoreMemoSuggestion(MEMO_ID, 'supersede')
    expect((fetchMock.mock.calls[0][1] as RequestInit).method).toBe('POST')
    expect(String(fetchMock.mock.calls[0][0])).toContain(`/memos/${MEMO_ID}/suggestions/validity/adopt`)
    expect((fetchMock.mock.calls[1][1] as RequestInit).method).toBe('POST')
    expect(String(fetchMock.mock.calls[1][0])).toContain(`/memos/${MEMO_ID}/suggestions/supersede/ignore`)
  })

  it('memoImageUrl_buildsRawByteUrl', () => {
    expect(memoImageUrl(MEMO_ID, IMAGE_ID)).toBe(`/api/v1/memos/${MEMO_ID}/images/${IMAGE_ID}`)
    vi.stubEnv('VITE_API_BASE_URL', 'http://localhost:8080')
    expect(memoImageUrl(MEMO_ID, IMAGE_ID)).toBe(`http://localhost:8080/api/v1/memos/${MEMO_ID}/images/${IMAGE_ID}`)
  })

  it('createMemo_postsContentAndOccurredAt', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample, 201))
    vi.stubGlobal('fetch', fetchMock)
    await createMemo({ content: '正文', categoryId: CATEGORY_ID, occurredAt: '2026-12-01' })
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('POST')
    expect(JSON.parse(String(init.body))).toMatchObject({
      content: '正文', categoryId: CATEGORY_ID, occurredAt: '2026-12-01',
    })
  })

  it('createMemo_sendsOptionalTimesWhenGiven', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample, 201))
    vi.stubGlobal('fetch', fetchMock)
    await createMemo({
      content: '正文',
      validFrom: '2026-12-01',
      validUntil: '2026-12-31',
      occurredAt: '2026-12-02',
      kind: 'EVENT',
    })
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(JSON.parse(String(init.body))).toEqual({
      content: '正文',
      categoryId: null,
      occurredAt: '2026-12-02',
      validFrom: '2026-12-01',
      validUntil: '2026-12-31',
      kind: 'EVENT',
    })
  })

  it('createMemo_withImagesPostsMultipartWithTimesAndRepeatedImagesPart', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample, 201))
    vi.stubGlobal('fetch', fetchMock)
    const first = new File(['a'], 'a.png', { type: 'image/png' })
    const second = new File(['b'], 'b.jpg', { type: 'image/jpeg' })
    await createMemo({
      content: '带图正文',
      categoryId: CATEGORY_ID,
      occurredAt: '2026-12-02',
      images: [first, second],
    })
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('POST')
    expect(init.body).toBeInstanceOf(FormData)
    const form = init.body as FormData
    expect(form.get('content')).toBe('带图正文')
    expect(form.get('categoryId')).toBe(CATEGORY_ID)
    expect(form.get('occurredAt')).toBe('2026-12-02')
    expect(form.getAll('images')).toHaveLength(2)
    expect((init.headers as Record<string, string>)['Content-Type']).toBeUndefined()
  })

  it('createMemo_abortsAfterSaveTimeoutSoDraftCanBeKept', async () => {
    vi.useFakeTimers()
    try {
      const fetchMock = vi.fn((_url: string, init: RequestInit) => new Promise<Response>((_resolve, reject) => {
        init.signal?.addEventListener('abort', () => {
          reject(new DOMException('Aborted', 'AbortError'))
        })
      }))
      vi.stubGlobal('fetch', fetchMock)
      const outcome = createMemo({ content: '超时正文' }).then(
        () => null,
        (error: unknown) => error,
      )
      await vi.advanceTimersByTimeAsync(MEMO_SAVE_TIMEOUT_MS)
      const error = await outcome
      expect(error).toMatchObject({ name: 'AbortError' })
    } finally {
      vi.useRealTimers()
    }
  })

  it('updateMemo_sendsFullReplacementWithVersion', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(memoSample))
    vi.stubGlobal('fetch', fetchMock)
    await updateMemo(MEMO_ID, {
      version: 3,
      content: '新正文',
      kind: 'FACT',
      validFrom: '2026-12-01',
      validUntil: '2026-12-31',
      occurredAt: '2026-12-02',
    })
    const init = fetchMock.mock.calls[0][1] as RequestInit
    expect(init.method).toBe('PUT')
    expect(JSON.parse(String(init.body))).toEqual({
      version: 3,
      content: '新正文',
      occurredAt: '2026-12-02',
      kind: 'FACT',
      validFrom: '2026-12-01',
      validUntil: '2026-12-31',
    })
  })

  it('deleteMemo_usesDelete', async () => {
    const fetchMock = vi.fn().mockResolvedValueOnce(jsonResponse(null))
    vi.stubGlobal('fetch', fetchMock)
    await deleteMemo(MEMO_ID)
    expect((fetchMock.mock.calls[0][1] as RequestInit).method).toBe('DELETE')
  })

  it('factApis_useDocumentScopedPaths', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse([factSample]))
      .mockResolvedValueOnce(jsonResponse(factSample, 201))
      .mockResolvedValueOnce(jsonResponse(factSample))
      .mockResolvedValueOnce(jsonResponse(factSample))
      .mockResolvedValueOnce(jsonResponse([factSample]))
    vi.stubGlobal('fetch', fetchMock)

    await fetchFacts(MEMO_ID, '2026-12-01')
    await createFact(MEMO_ID, {
      subjectKey: '供应商 A',
      attributeKey: '联系人',
      valueText: '李工',
      validFrom: '2026-12-01',
      confirm: true,
    })
    await confirmFact(MEMO_ID, FACT_ID)
    await fetchCurrentFact({ categoryId: CATEGORY_ID, subjectKey: '供应商 A', attributeKey: '联系人' })
    await fetchFactHistory({
      categoryId: CATEGORY_ID,
      subjectKey: '供应商 A',
      attributeKey: '联系人',
      validFrom: '2026-12-01',
      validUntil: '2026-12-31',
    })

    const urls = fetchMock.mock.calls.map((call) => String(call[0]))
    expect(urls[0]).toContain(`/memos/${MEMO_ID}/facts?asOfValid=2026-12-01`)
    expect(urls[1]).toContain(`/memos/${MEMO_ID}/facts`)
    expect(urls[2]).toContain(`/memos/${MEMO_ID}/facts/${FACT_ID}/confirm`)
    expect(urls[3]).toContain('/memo-facts/current?')
    expect(urls[4]).toContain('/memo-facts/history?')
    expect(urls[4]).toContain('validFrom=2026-12-01')
  })

  it('optionalFields_areOmittedOrSentAsNull', async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(jsonResponse(memoSample, 201))
      .mockResolvedValueOnce(jsonResponse(memoSample))
      .mockResolvedValueOnce(jsonResponse([factSample]))
      .mockResolvedValueOnce(jsonResponse(factSample))
      .mockResolvedValueOnce(jsonResponse([factSample]))
    vi.stubGlobal('fetch', fetchMock)

    await createMemo({ content: '只有正文' })
    await updateMemo(MEMO_ID, { version: 1, content: '只有正文' })
    await fetchFacts(MEMO_ID)
    await fetchCurrentFact({ categoryId: CATEGORY_ID, subjectKey: 'A', attributeKey: 'B' })
    await fetchFactHistory({ categoryId: CATEGORY_ID, subjectKey: 'A', attributeKey: 'B' })

    const createBody = JSON.parse(String((fetchMock.mock.calls[0][1] as RequestInit).body))
    expect(createBody).toEqual({ content: '只有正文', categoryId: null, occurredAt: null })
    const updateBody = JSON.parse(String((fetchMock.mock.calls[1][1] as RequestInit).body))
    expect(updateBody).toEqual({
      version: 1,
      content: '只有正文',
      occurredAt: null,
      kind: null,
      validFrom: null,
      validUntil: null,
    })
    expect(String(fetchMock.mock.calls[2][0])).toContain(`/memos/${MEMO_ID}/facts`)
    expect(String(fetchMock.mock.calls[2][0])).not.toContain('asOfValid')
    expect(String(fetchMock.mock.calls[3][0])).not.toContain('asOfValid')
    expect(String(fetchMock.mock.calls[4][0])).not.toContain('validFrom')
  })
})
