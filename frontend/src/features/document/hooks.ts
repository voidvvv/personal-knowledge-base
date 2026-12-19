import { useEffect, useRef, useState } from 'react'
import { useMutation, useQuery, useQueryClient, type Query } from '@tanstack/react-query'
import {
  deleteDocument,
  fetchChunkVector,
  fetchDocument,
  fetchDocumentChunks,
  fetchDocuments,
  retryDocument,
  uploadDocuments,
  type DocumentListParams,
} from './api'
import type { Page } from '@/shared/api/schemas'
import { evictFileData } from './evictFileData'
import type { DocumentItem } from './schemas'

/**
 * 9.3/9.4 Query key 约定：['documents', 筛选条件]、['document', id]、['chunks', documentId, 参数]。
 * 列表里有 PENDING/PROCESSING 时每 2 秒轮询；连续超过 10 分钟未结束则停止并提示稍后刷新。
 */
export const DOCUMENTS_KEY = 'documents'
export const POLL_INTERVAL_MS = 2000
export const POLL_MAX_DURATION_MS = 10 * 60 * 1000

export function documentsQueryKey(params: DocumentListParams) {
  return [DOCUMENTS_KEY, params] as const
}

/** 判断一页文档里是否还有未结束的（PENDING/PROCESSING）。 */
export function hasActiveDocuments(items: DocumentItem[]): boolean {
  return items.some((item) => item.status === 'PENDING' || item.status === 'PROCESSING')
}

/** 轮询间隔：列表存在未结束文档时返回 2s，否则 false（停止轮询）。 */
export function pollingRefetchInterval(query: Query<Page<DocumentItem>, Error, Page<DocumentItem>, ReadonlyArray<unknown>>): number | false {
  const page = query.state.data
  if (!page || !hasActiveDocuments(page.items)) {
    return false
  }
  return POLL_INTERVAL_MS
}

/** 10 分钟上限：记录轮询开始时间，超时返回 true（停止轮询并提示）。 */
export function usePollingTimeout(isPolling: boolean) {
  const startedAtRef = useRef<number | null>(null)
  const [timedOut, setTimedOut] = useState(false)
  useEffect(() => {
    if (!isPolling) {
      startedAtRef.current = null
      return
    }
    if (startedAtRef.current === null) {
      startedAtRef.current = Date.now()
    }
    const timer = window.setInterval(() => {
      const startedAt = startedAtRef.current
      setTimedOut(startedAt !== null && Date.now() - startedAt > POLL_MAX_DURATION_MS)
    }, 1000)
    return () => window.clearInterval(timer)
  }, [isPolling])
  return timedOut
}

export function useDocuments(params: DocumentListParams) {
  return useQuery({
    queryKey: documentsQueryKey(params),
    queryFn: () => fetchDocuments(params),
    refetchInterval: pollingRefetchInterval,
    refetchIntervalInBackground: false,
  })
}

export function useDocument(id: string | null) {
  return useQuery({
    queryKey: ['document', id],
    queryFn: () => fetchDocument(id as string),
    enabled: id !== null,
  })
}

export function useDocumentChunks(documentId: string | null, keyword?: string, page = 1) {
  return useQuery({
    queryKey: page === 1 ? ['chunks', documentId, keyword ?? null] : ['chunks', documentId, keyword ?? null, page],
    queryFn: () => fetchDocumentChunks(documentId as string, keyword, page, 100),
    enabled: documentId !== null,
  })
}

/** 向量按需加载：切片展开时才请求。 */
export function useChunkVector(chunkId: string | null) {
  return useQuery({
    queryKey: ['vector', chunkId],
    queryFn: () => fetchChunkVector(chunkId as string),
    enabled: chunkId !== null,
    staleTime: Infinity,
  })
}

export function useUploadDocuments() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { categoryId: string; files: File[] }) => uploadDocuments(args.categoryId, args.files),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [DOCUMENTS_KEY] }),
  })
}

export function useDeleteDocument() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: ({ id, confirmation }: { id: string; confirmation: string }) => deleteDocument(id, confirmation),
    onSuccess: (_, { id }) => {
      evictFileData(queryClient, id)
      queryClient.invalidateQueries({ queryKey: [DOCUMENTS_KEY] })
      queryClient.invalidateQueries({ queryKey: ['document'] })
    },
  })
}

export function useRetryDocument() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (id: string) => retryDocument(id),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [DOCUMENTS_KEY] }),
  })
}
