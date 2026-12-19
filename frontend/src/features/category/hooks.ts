import { evictFileData } from '@/features/document/evictFileData'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import {
  createCategory,
  deleteCategory,
  fetchCategories,
  updateCategory,
  type CategoryInput,
  type CategoryListParams,
  type CategoryUpdateInput,
} from './api'

/**
 * 9.4 Query key 约定：['categories', 参数]；写操作成功后使 ['categories'] 失效。
 */
export const CATEGORIES_KEY = 'categories'

export function categoriesQueryKey(params: CategoryListParams) {
  return [CATEGORIES_KEY, params] as const
}

export function useCategories(params: CategoryListParams = {}) {
  return useQuery({
    queryKey: categoriesQueryKey(params),
    queryFn: () => fetchCategories(params),
  })
}

export function useCreateCategory() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (input: CategoryInput) => createCategory(input),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [CATEGORIES_KEY] }),
  })
}

export function useUpdateCategory() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { id: string; input: CategoryUpdateInput }) => updateCategory(args.id, args.input),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: [CATEGORIES_KEY] })
  })
}

export function useDeleteCategory() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (args: { id: string; force: boolean; confirmation?: string }) =>
      args.force ? deleteCategory(args.id, true, args.confirmation) : deleteCategory(args.id, false),
    onSuccess: (_, args) => {
      if (args.force) evictFileData(queryClient)
      return queryClient.invalidateQueries({ queryKey: [CATEGORIES_KEY] })
    },
  })
}
