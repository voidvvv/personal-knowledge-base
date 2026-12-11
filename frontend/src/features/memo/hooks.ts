import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { retryDocument } from '@/features/document/api'
import {
  adoptMemoSuggestion,
  appendMemoImages,
  deleteMemo,
  deleteMemoImage,
  confirmFact,
  createFact,
  createMemo,
  fetchCurrentFact,
  fetchFactHistory,
  fetchFacts,
  fetchMemo,
  fetchMemos,
  ignoreMemoSuggestion,
  invalidateMemo,
  retryMemoImageRecognition,
  setMemoValidity,
  supersedeMemo,
  unsupersedeMemo,
  updateMemo,
  updateMemoImageText,
  type FactInput,
  type FactQuery,
  type MemoListParams,
  type MemoSuggestionType,
  type MemoValidityInput,
} from './api'

export const MEMOS_KEY = 'memos'
export const MEMO_DETAIL_KEY = 'memo-detail'

export function memoDetailQueryKey(id: string) {
  return [MEMOS_KEY, MEMO_DETAIL_KEY, id] as const
}

/**
 * 详情轮询：入库中每 3 秒刷新一次；入库完成以后整理建议还在跑（organizeStatus=PENDING）时
 * 继续刷新，直到 SUCCEEDED/NO_SUGGESTION/FAILED，否则建议永远不出现。
 */
export function memoRefetchInterval(
  query: { state: { data?: {
    processingStatus?: string | null
    organizeStatus?: string | null
    imageRecognitionStatus?: string | null
  } } },
): number | false {
  const data = query.state.data
  if (data === undefined) {
    return false
  }
  const ingesting = data.processingStatus === 'PENDING' || data.processingStatus === 'PROCESSING'
  // 17.9：图片识别在后台串行跑；识别中/待识别时继续轮询，识别完成状态才会出现。
  const recognizing = data.imageRecognitionStatus === 'PENDING'
  return ingesting || recognizing || data.organizeStatus === 'PENDING' ? 3000 : false
}

export function useMemoDetail(id: string) {
  return useQuery({
    queryKey: memoDetailQueryKey(id),
    queryFn: () => fetchMemo(id),
    enabled: id.length > 0,
    // 404 不重试，直接给“不存在”的空态；其他错误由页面提供重试按钮。
    retry: false,
    refetchInterval: memoRefetchInterval,
    refetchIntervalInBackground: false,
  })
}

export function useMemos(params: MemoListParams = {}) {
  return useQuery({ queryKey: [MEMOS_KEY, params], queryFn: () => fetchMemos(params) })
}

/** 02·19.7 第 6 项 / 19.3.1：列表每页 20、上拉加载更多；不用下拉刷新与虚拟滚动。 */
export const MEMO_PAGE_SIZE = 20

export function useInfiniteMemos(params: MemoListParams = {}) {
  return useInfiniteQuery({
    queryKey: [MEMOS_KEY, 'infinite', params],
    queryFn: ({ pageParam }) => fetchMemos({ ...params, page: pageParam, limit: MEMO_PAGE_SIZE }),
    initialPageParam: 1,
    // 后端返回 page/limit/total；只有还有下一页时才给下一页参数。
    getNextPageParam: (lastPage) =>
      lastPage.page * lastPage.limit < lastPage.total ? lastPage.page + 1 : undefined,
  })
}

export function useCreateMemo() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: createMemo,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function useUpdateMemo() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: {
      id: string
      version: number
      content: string
      occurredAt?: string | null
      kind?: string | null
      validFrom?: string | null
      validUntil?: string | null
      imageRecognitionEnabled?: boolean
    }) => updateMemo(args.id, {
      version: args.version,
      content: args.content,
      occurredAt: args.occurredAt,
      kind: args.kind,
      validFrom: args.validFrom,
      validUntil: args.validUntil,
      imageRecognitionEnabled: args.imageRecognitionEnabled,
    }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function useDeleteMemo() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: deleteMemo,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

/** 图片增删不核对也不递增版本号；成功后统一失效列表与详情。 */
export function useAppendMemoImages() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { id: string; files: File[] }) => appendMemoImages(args.id, args.files),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function useDeleteMemoImage() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { id: string; imageId: string }) => deleteMemoImage(args.id, args.imageId),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

/** 17.9.3 改一张图的识别文字：立即写回详情并把列表标脏。 */
export function useUpdateMemoImageText() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { id: string; imageId: string; text: string }) =>
      updateMemoImageText(args.id, args.imageId, args.text),
    onSuccess: (memo) => {
      queryClient.setQueryData(memoDetailQueryKey(memo.id), memo)
      void queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] })
    },
  })
}

/** 17.9.3 重试失败/卡住的图片识别：后端异步重跑，详情轮询会跟到完成。 */
export function useRetryMemoImageRecognition() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: retryMemoImageRecognition,
    onSuccess: (memo) => {
      queryClient.setQueryData(memoDetailQueryKey(memo.id), memo)
      void queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] })
    },
  })
}

export function useSetMemoValidity() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { id: string; input: MemoValidityInput }) => setMemoValidity(args.id, args.input),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function useInvalidateMemo() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: invalidateMemo,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function useSupersedeMemo() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { id: string; byMemoId: string }) => supersedeMemo(args.id, args.byMemoId),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function useUnsupersedeMemo() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: unsupersedeMemo,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

/** 17.8.4 采纳建议：返回更新后的备忘，立即写回详情缓存并失效列表。 */
export function useAdoptMemoSuggestion() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { id: string; type: MemoSuggestionType }) =>
      adoptMemoSuggestion(args.id, args.type),
    onSuccess: (memo) => {
      queryClient.setQueryData(memoDetailQueryKey(memo.id), memo)
      void queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] })
    },
  })
}

/** 17.8.4 忽略建议：返回更新后的备忘，立即写回详情缓存并失效列表。 */
export function useIgnoreMemoSuggestion() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { id: string; type: MemoSuggestionType }) =>
      ignoreMemoSuggestion(args.id, args.type),
    onSuccess: (memo) => {
      queryClient.setQueryData(memoDetailQueryKey(memo.id), memo)
      void queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] })
    },
  })
}

/** 入库失败重试：备忘的编号就是文档编号，复用 POST /documents/{id}/retry。 */
export function useRetryMemoIngest() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: retryDocument,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] })
      void queryClient.invalidateQueries({ queryKey: ['documents'] })
    },
  })
}

export function useFacts(memoId: string | null, asOfValid?: string) {
  return useQuery({
    queryKey: ['memo-facts', memoId, asOfValid ?? ''],
    queryFn: () => fetchFacts(memoId as string, asOfValid),
    enabled: memoId !== null,
  })
}

export function useCreateFact() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { memoId: string; input: FactInput }) => createFact(args.memoId, args.input),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['memo-facts'] }),
  })
}

export function useConfirmFact() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { memoId: string; factId: string }) => confirmFact(args.memoId, args.factId),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['memo-facts'] }),
  })
}

export function useCurrentFact(query: FactQuery | null) {
  return useQuery({
    queryKey: ['memo-fact-current', query],
    queryFn: () => fetchCurrentFact(query as FactQuery),
    enabled: query !== null,
    retry: false,
  })
}

export function useFactHistory(query: FactQuery | null) {
  return useQuery({
    queryKey: ['memo-fact-history', query],
    queryFn: () => fetchFactHistory(query as FactQuery),
    enabled: query !== null,
  })
}
