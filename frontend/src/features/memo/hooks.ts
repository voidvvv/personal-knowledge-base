import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  archiveMemo,
  confirmFact,
  createFact,
  createMemo,
  fetchCurrentFact,
  fetchFactHistory,
  fetchFacts,
  fetchMemos,
  fetchRevisions,
  purgeMemo,
  restoreMemo,
  updateMemo,
  type FactInput,
  type FactQuery,
  type MemoListParams,
} from './api'

export const MEMOS_KEY = 'memos'

export function useMemos(params: MemoListParams = {}) {
  return useQuery({ queryKey: [MEMOS_KEY, params], queryFn: () => fetchMemos(params) })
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
      occurredAt?: string
      kind?: string | null
      validFrom?: string | null
      validUntil?: string | null
    }) => updateMemo(args.id, {
      version: args.version,
      content: args.content,
      occurredAt: args.occurredAt,
      kind: args.kind,
      validFrom: args.validFrom,
      validUntil: args.validUntil,
    }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function useArchiveMemo() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: archiveMemo,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function useRestoreMemo() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: restoreMemo,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function usePurgeMemo() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: purgeMemo,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [MEMOS_KEY] }),
  })
}

export function useFacts(memoId: string | null, asOfValid?: string) {
  return useQuery({
    queryKey: ['memo-facts', memoId, asOfValid ?? ''],
    queryFn: () => fetchFacts(memoId as string, asOfValid),
    enabled: memoId !== null,
  })
}

export function useRevisions(memoId: string | null) {
  return useQuery({
    queryKey: ['memo-revisions', memoId],
    queryFn: () => fetchRevisions(memoId as string),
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
