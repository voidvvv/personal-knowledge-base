import { act, renderHook, waitFor } from '@testing-library/react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import type { ReactNode } from 'react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  MEMOS_KEY,
  MEMO_PAGE_SIZE,
  memoDetailQueryKey,
  memoRefetchInterval,
  useAdoptMemoSuggestion,
  useAppendMemoImages,
  useCreateMemo,
  useDeleteMemo,
  useDeleteMemoImage,
  useIgnoreMemoSuggestion,
  useInfiniteMemos,
  useInvalidateMemo,
  useMemoDetail,
  useMemos,
  useRetryMemoImageRecognition,
  useRetryMemoIngest,
  useSetMemoValidity,
  useSupersedeMemo,
  useUnsupersedeMemo,
  useUpdateMemo,
  useUpdateMemoImageText,
  useFacts,
  useCreateFact,
  useConfirmFact,
  useCurrentFact,
  useFactHistory,
} from './hooks'
import {
  adoptMemoSuggestion,
  appendMemoImages,
  deleteMemo,
  deleteMemoImage,
  fetchMemo,
  fetchMemos,
  ignoreMemoSuggestion,
  invalidateMemo,
  setMemoValidity,
  supersedeMemo,
  unsupersedeMemo,
  updateMemo,
  fetchFacts,
  createFact,
  confirmFact,
  fetchCurrentFact,
  fetchFactHistory,
  retryMemoImageRecognition,
  updateMemoImageText,
} from './api'
import { retryDocument } from '@/features/document/api'

vi.mock('./api', () => ({
  fetchMemo: vi.fn(),
  fetchMemos: vi.fn(),
  createMemo: vi.fn(),
  updateMemo: vi.fn(),
  deleteMemo: vi.fn(),
  appendMemoImages: vi.fn(),
  deleteMemoImage: vi.fn(),
  setMemoValidity: vi.fn(),
  invalidateMemo: vi.fn(),
  supersedeMemo: vi.fn(),
  unsupersedeMemo: vi.fn(),
  adoptMemoSuggestion: vi.fn(),
  ignoreMemoSuggestion: vi.fn(),
  fetchFacts: vi.fn(),
  createFact: vi.fn(),
  confirmFact: vi.fn(),
  fetchCurrentFact: vi.fn(),
  fetchFactHistory: vi.fn(),
  updateMemoImageText: vi.fn(),
  retryMemoImageRecognition: vi.fn(),
}))

vi.mock('@/features/document/api', () => ({
  retryDocument: vi.fn(),
}))

const MEMO_ID = '11111111-1111-4111-8111-111111111111'

const memo = {
  id: MEMO_ID,
  processingStatus: 'READY',
}

function createWrapper() {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false }, mutations: { retry: false } } })
  function Wrapper({ children }: { children: ReactNode }) {
    return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
  }
  return { queryClient, Wrapper }
}

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(fetchMemo).mockResolvedValue(memo as never)
  vi.mocked(fetchMemos).mockResolvedValue({ items: [], total: 0, page: 1, limit: 50 })
  vi.mocked(updateMemo).mockResolvedValue(memo as never)
  vi.mocked(deleteMemo).mockResolvedValue(undefined)
  vi.mocked(appendMemoImages).mockResolvedValue(memo as never)
  vi.mocked(deleteMemoImage).mockResolvedValue(memo as never)
  vi.mocked(setMemoValidity).mockResolvedValue(memo as never)
  vi.mocked(invalidateMemo).mockResolvedValue(memo as never)
  vi.mocked(supersedeMemo).mockResolvedValue(memo as never)
  vi.mocked(unsupersedeMemo).mockResolvedValue(memo as never)
  vi.mocked(adoptMemoSuggestion).mockResolvedValue(memo as never)
  vi.mocked(ignoreMemoSuggestion).mockResolvedValue(memo as never)
  vi.mocked(retryDocument).mockResolvedValue(undefined)
  vi.mocked(fetchFacts).mockResolvedValue([])
  vi.mocked(createFact).mockResolvedValue({ id: 'fact-1' } as never)
  vi.mocked(confirmFact).mockResolvedValue({ id: 'fact-1' } as never)
  vi.mocked(fetchCurrentFact).mockResolvedValue({ id: 'fact-1' } as never)
  vi.mocked(fetchFactHistory).mockResolvedValue([])
  vi.mocked(updateMemoImageText).mockResolvedValue(memo as never)
  vi.mocked(retryMemoImageRecognition).mockResolvedValue(memo as never)
})

describe('memo hooks', () => {
  it('memoRefetchInterval_pollsWhileIngestingOrOrganizing', () => {
    expect(memoRefetchInterval({ state: { data: { processingStatus: 'PENDING' } } })).toBe(3000)
    expect(memoRefetchInterval({ state: { data: { processingStatus: 'PROCESSING' } } })).toBe(3000)
    expect(memoRefetchInterval({ state: { data: { processingStatus: 'READY' } } })).toBe(false)
    // READY 之后整理建议还在跑：继续轮询到整理终态
    expect(memoRefetchInterval({
      state: { data: { processingStatus: 'READY', organizeStatus: 'PENDING' } },
    })).toBe(3000)
    expect(memoRefetchInterval({
      state: { data: { processingStatus: 'READY', organizeStatus: 'SUCCEEDED' } },
    })).toBe(false)
    expect(memoRefetchInterval({ state: { data: { organizeStatus: 'PENDING' } } })).toBe(3000)
    expect(memoRefetchInterval({ state: {} })).toBe(false)
  })

  it('useMemos_fetchesListWithParams', async () => {
    const { Wrapper } = createWrapper()
    const { result } = renderHook(() => useMemos({ categoryId: 'cat-1', validity: 'VALID' }), { wrapper: Wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(fetchMemos).toHaveBeenCalledWith({ categoryId: 'cat-1', validity: 'VALID' })
  })

  it('useInfiniteMemos_pagesByTwentyAndUsesTotalForNextPage', async () => {
    vi.mocked(fetchMemos)
      .mockResolvedValueOnce({ items: [], total: 21, page: 1, limit: MEMO_PAGE_SIZE })
      .mockResolvedValueOnce({ items: [], total: 21, page: 2, limit: MEMO_PAGE_SIZE })
    const { Wrapper } = createWrapper()
    const { result } = renderHook(() => useInfiniteMemos({ keyword: '李工' }), { wrapper: Wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(fetchMemos).toHaveBeenCalledWith({ keyword: '李工', page: 1, limit: MEMO_PAGE_SIZE })
    expect(result.current.hasNextPage).toBe(true)

    await act(async () => {
      await result.current.fetchNextPage()
    })
    expect(fetchMemos).toHaveBeenLastCalledWith({ keyword: '李工', page: 2, limit: MEMO_PAGE_SIZE })
    await waitFor(() => expect(result.current.hasNextPage).toBe(false))
  })

  it('useMemoDetail_fetchesMemoById', async () => {
    const { Wrapper } = createWrapper()
    const { result } = renderHook(() => useMemoDetail(MEMO_ID), { wrapper: Wrapper })
    await waitFor(() => expect(result.current.isSuccess).toBe(true))
    expect(fetchMemo).toHaveBeenCalledWith(MEMO_ID)
  })

  it('useMemoDetail_disabledForEmptyId', () => {
    const { Wrapper } = createWrapper()
    renderHook(() => useMemoDetail(''), { wrapper: Wrapper })
    expect(fetchMemo).not.toHaveBeenCalled()
  })

  it('useUpdateMemo_invalidatesListAndDetail', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useUpdateMemo(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ id: MEMO_ID, version: 1, content: '新正文' })
    })
    expect(updateMemo).toHaveBeenCalledWith(
      MEMO_ID,
      expect.objectContaining({ version: 1, content: '新正文' }),
    )
    expect(invalidate).toHaveBeenCalledWith({ queryKey: [MEMOS_KEY] })
  })

  it('useDeleteMemo_invalidates', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useDeleteMemo(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync(MEMO_ID)
    })
    expect(deleteMemo).toHaveBeenCalledWith(MEMO_ID, expect.anything())
    expect(invalidate).toHaveBeenCalledWith({ queryKey: [MEMOS_KEY] })
  })

  it('useCreateMemo_invalidates', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useCreateMemo(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ content: '正文' })
    })
    expect(invalidate).toHaveBeenCalledWith({ queryKey: [MEMOS_KEY] })
  })

  it('useAppendMemoImages_sendsFilesAndInvalidates', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const file = new File(['a'], 'a.jpg', { type: 'image/jpeg' })
    const { result } = renderHook(() => useAppendMemoImages(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ id: MEMO_ID, files: [file] })
    })
    expect(appendMemoImages).toHaveBeenCalledWith(MEMO_ID, [file])
    expect(invalidate).toHaveBeenCalledWith({ queryKey: [MEMOS_KEY] })
  })

  it('useDeleteMemoImage_sendsImageId', async () => {
    const { Wrapper } = createWrapper()
    const { result } = renderHook(() => useDeleteMemoImage(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ id: MEMO_ID, imageId: 'image-1' })
    })
    expect(deleteMemoImage).toHaveBeenCalledWith(MEMO_ID, 'image-1')
  })

  it('useUpdateMemoImageText_callsApiSetsDetailAndInvalidates', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useUpdateMemoImageText(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ id: MEMO_ID, imageId: 'image-1', text: '新文字' })
    })
    expect(updateMemoImageText).toHaveBeenCalledWith(MEMO_ID, 'image-1', '新文字')
    expect(queryClient.getQueryData(memoDetailQueryKey(MEMO_ID))).toEqual(memo)
    expect(invalidate).toHaveBeenCalledWith({ queryKey: [MEMOS_KEY] })
  })

  it('useRetryMemoImageRecognition_callsApiSetsDetailAndInvalidates', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useRetryMemoImageRecognition(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync(MEMO_ID)
    })
    expect(retryMemoImageRecognition).toHaveBeenCalledWith(MEMO_ID, expect.anything())
    expect(queryClient.getQueryData(memoDetailQueryKey(MEMO_ID))).toEqual(memo)
    expect(invalidate).toHaveBeenCalledWith({ queryKey: [MEMOS_KEY] })
  })

  it('useSetMemoValidity_sendsFullReplacement', async () => {
    const { Wrapper } = createWrapper()
    const { result } = renderHook(() => useSetMemoValidity(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ id: MEMO_ID, input: { validFrom: null, validUntil: null } })
    })
    expect(setMemoValidity).toHaveBeenCalledWith(
      MEMO_ID,
      { validFrom: null, validUntil: null },
    )
  })

  it('useInvalidateMemo_posts', async () => {
    const { Wrapper } = createWrapper()
    const { result } = renderHook(() => useInvalidateMemo(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync(MEMO_ID)
    })
    expect(invalidateMemo).toHaveBeenCalledWith(MEMO_ID, expect.anything())
  })

  it('useSupersedeMemo_sendsTarget', async () => {
    const { Wrapper } = createWrapper()
    const { result } = renderHook(() => useSupersedeMemo(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ id: MEMO_ID, byMemoId: 'other' })
    })
    expect(supersedeMemo).toHaveBeenCalledWith(MEMO_ID, 'other')
  })

  it('useUnsupersedeMemo_postsDelete', async () => {
    const { Wrapper } = createWrapper()
    const { result } = renderHook(() => useUnsupersedeMemo(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync(MEMO_ID)
    })
    expect(unsupersedeMemo).toHaveBeenCalledWith(MEMO_ID, expect.anything())
  })

  it('useAdoptMemoSuggestion_sendsTypeUpdatesDetailAndInvalidatesList', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useAdoptMemoSuggestion(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ id: MEMO_ID, type: 'validity' })
    })
    expect(adoptMemoSuggestion).toHaveBeenCalledWith(MEMO_ID, 'validity')
    expect(queryClient.getQueryData(memoDetailQueryKey(MEMO_ID))).toEqual(memo)
    expect(invalidate).toHaveBeenCalledWith({ queryKey: [MEMOS_KEY] })
  })

  it('useIgnoreMemoSuggestion_sendsTypeUpdatesDetailAndInvalidatesList', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useIgnoreMemoSuggestion(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ id: MEMO_ID, type: 'supersede' })
    })
    expect(ignoreMemoSuggestion).toHaveBeenCalledWith(MEMO_ID, 'supersede')
    expect(queryClient.getQueryData(memoDetailQueryKey(MEMO_ID))).toEqual(memo)
    expect(invalidate).toHaveBeenCalledWith({ queryKey: [MEMOS_KEY] })
  })

  it('useRetryMemoIngest_retriesAndInvalidatesDocuments', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useRetryMemoIngest(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync(MEMO_ID)
    })
    expect(retryDocument).toHaveBeenCalledWith(MEMO_ID, expect.anything())
    expect(invalidate).toHaveBeenCalledWith({ queryKey: [MEMOS_KEY] })
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['documents'] })
  })

  it('useFacts_fetchesOnlyWhenMemoSelected', async () => {
    const { Wrapper } = createWrapper()
    const enabled = renderHook(() => useFacts(MEMO_ID, '2026-12-01'), { wrapper: Wrapper })
    await waitFor(() => expect(enabled.result.current.isSuccess).toBe(true))
    expect(fetchFacts).toHaveBeenCalledWith(MEMO_ID, '2026-12-01')

    const disabled = renderHook(() => useFacts(null), { wrapper: Wrapper })
    expect(disabled.result.current.fetchStatus).toBe('idle')
    expect(fetchFacts).toHaveBeenCalledTimes(1)
  })

  it('useCreateFact_invalidatesFactQueries', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useCreateFact(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({
        memoId: MEMO_ID,
        input: { subjectKey: 'A', attributeKey: '联系人', valueText: '李工', validFrom: '2026-12-01' },
      })
    })
    expect(createFact).toHaveBeenCalledWith(MEMO_ID, expect.objectContaining({ valueText: '李工' }))
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['memo-facts'] })
  })

  it('useConfirmFact_invalidatesFactQueries', async () => {
    const { queryClient, Wrapper } = createWrapper()
    const invalidate = vi.spyOn(queryClient, 'invalidateQueries')
    const { result } = renderHook(() => useConfirmFact(), { wrapper: Wrapper })
    await act(async () => {
      await result.current.mutateAsync({ memoId: MEMO_ID, factId: 'fact-2' })
    })
    expect(confirmFact).toHaveBeenCalledWith(MEMO_ID, 'fact-2')
    expect(invalidate).toHaveBeenCalledWith({ queryKey: ['memo-facts'] })
  })

  it('useCurrentFact_andHistory_runForQuery', async () => {
    const { Wrapper } = createWrapper()
    const query = { categoryId: 'cat-1', subjectKey: 'A', attributeKey: '联系人' }
    const current = renderHook(() => useCurrentFact(query), { wrapper: Wrapper })
    await waitFor(() => expect(current.result.current.isSuccess).toBe(true))
    expect(fetchCurrentFact).toHaveBeenCalledWith(query)

    const history = renderHook(() => useFactHistory(query), { wrapper: Wrapper })
    await waitFor(() => expect(history.result.current.isSuccess).toBe(true))
    expect(fetchFactHistory).toHaveBeenCalledWith(query)

    const idle = renderHook(() => useCurrentFact(null), { wrapper: Wrapper })
    expect(idle.result.current.fetchStatus).toBe('idle')
  })
})
