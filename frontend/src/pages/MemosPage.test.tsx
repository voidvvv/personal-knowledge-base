import { describe, expect, it, vi, beforeEach } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderWithProviders } from '@/test/utils'
import MemosPage from './MemosPage'
import { useCategories } from '@/features/category/hooks'
import {
  useMemos,
  useUpdateMemo,
  useCreateMemo,
  useDeleteMemo,
  useFacts,
  useCurrentFact,
  useFactHistory,
  useCreateFact,
  useConfirmFact,
} from '@/features/memo/hooks'

vi.mock('@/features/memo/hooks', () => ({
  useMemos: vi.fn(),
  useUpdateMemo: vi.fn(),
  useCreateMemo: vi.fn(),
  useDeleteMemo: vi.fn(),
  useFacts: vi.fn(),
  useCurrentFact: vi.fn(),
  useFactHistory: vi.fn(),
  useCreateFact: vi.fn(),
  useConfirmFact: vi.fn(),
}))

vi.mock('@/features/category/hooks', () => ({
  useCategories: vi.fn(),
}))

const memo = {
  id: '11111111-1111-4111-8111-111111111111',
  categoryId: '22222222-2222-4222-8222-222222222222',
  categoryName: '备忘',
  content: '编辑前的正文',
  recordedAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  version: 3,
  kind: 'EVENT',
  validFrom: '2026-11-30T16:00:00Z',
  validUntil: '2026-12-31T15:59:59Z',
  occurredAt: '2026-10-09T16:00:00Z',
  supersededBy: null,
  supersededAt: null,
  validity: 'VALID' as const,
  processingStatus: 'READY',
  errorCode: null,
  errorMessage: null,
  chunkCount: 1,
  organizeStatus: 'NONE',
  suggestions: [],
}

function mutation() {
  return { mutate: vi.fn(), isPending: false }
}

describe('MemosPage 修改', () => {
  let updateMutate: ReturnType<typeof vi.fn>

  beforeEach(() => {
    vi.clearAllMocks()
    updateMutate = vi.fn()
    vi.mocked(useCategories).mockReturnValue({
      data: { items: [{ id: '22222222-2222-4222-8222-222222222222', name: '备忘' }], total: 1, page: 1, limit: 100 },
      isLoading: false,
    } as never)
    vi.mocked(useMemos).mockReturnValue({
      data: { items: [memo], total: 1, page: 1, limit: 50 },
      isLoading: false,
    } as never)
    vi.mocked(useUpdateMemo).mockReturnValue({ mutate: updateMutate } as never)
    vi.mocked(useCreateMemo).mockReturnValue(mutation() as never)
    vi.mocked(useDeleteMemo).mockReturnValue(mutation() as never)
    vi.mocked(useCreateFact).mockReturnValue(mutation() as never)
    vi.mocked(useConfirmFact).mockReturnValue(mutation() as never)
    vi.mocked(useFacts).mockReturnValue({ data: [] } as never)
    vi.mocked(useCurrentFact).mockReturnValue({ data: undefined, error: null } as never)
    vi.mocked(useFactHistory).mockReturnValue({ data: [] } as never)
  })

  it('只改正文/发生时间时，把未编辑的 kind、validFrom、validUntil 原样带回', async () => {
    const user = userEvent.setup()
    renderWithProviders(<MemosPage />)

    await user.click(screen.getByRole('button', { name: /编\s*辑/ }))
    const textarea = screen.getByTestId('memo-edit-content')
    await user.clear(textarea)
    await user.type(textarea, '编辑后的正文')
    const saveButtons = screen.getAllByRole('button', { name: /保\s*存/ })
    await user.click(saveButtons[saveButtons.length - 1])

    expect(updateMutate).toHaveBeenCalledTimes(1)
    const args = updateMutate.mock.calls[0][0]
    expect(args).toMatchObject({
      id: memo.id,
      version: 3,
      content: '编辑后的正文',
      kind: 'EVENT',
      validFrom: '2026-11-30T16:00:00Z',
      validUntil: '2026-12-31T15:59:59Z',
    })
  })

  it('确认后从唯一的删除入口提交备忘编号', async () => {
    const user = userEvent.setup()
    const deleteMutate = vi.fn()
    vi.mocked(useDeleteMemo).mockReturnValue({ mutate: deleteMutate } as never)
    renderWithProviders(<MemosPage />)

    const deleteButton = screen.getByRole('button', { name: /删\s*除/ })
    await user.click(deleteButton)
    expect(deleteMutate).not.toHaveBeenCalled()
    await user.click(await screen.findByRole('button', { name: /确\s*认/ }))
    expect(deleteMutate).toHaveBeenCalledExactlyOnceWith(memo.id)
  })
})
