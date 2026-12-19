import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/shared/api/client'
import { renderWithProviders } from '@/test/utils'
import KbPage from './KbPage'
import { deleteCategory, fetchCategories } from '@/features/category/api'
import type { Category } from '@/shared/api/schemas'

vi.mock('@/features/category/api', () => ({
  createCategory: vi.fn(),
  updateCategory: vi.fn(),
  deleteCategory: vi.fn(),
  fetchCategories: vi.fn(),
  fetchCategory: vi.fn(),
}))

vi.mock('@/shared/api/impact', () => ({
  fetchImpact: vi.fn().mockResolvedValue({
    confirmation: 'test-confirmation', documents: [], versions: [], sessions: 1, citations: 0, categoryName: '技术文档',
  }),
}))

const sample: Category = {
  id: 'aaaaaaa1-0000-4000-8000-000000000001',
  name: '技术文档',
  description: '技术资料',
  documentCount: 3,
  descriptionPresent: true,
  readyDocumentCount: 2,
  memoCount: 2,
  chunkCount: 100,
  version: 1,
  createdAt: '2026-12-05T02:00:00Z',
  updatedAt: '2026-12-05T02:00:00Z',
}

function mockPage(items: Category[], total = items.length) {
  vi.mocked(fetchCategories).mockResolvedValue({ items, total, page: 1, limit: 20 })
}

function renderPage() {
  return renderWithProviders(<KbPage />)
}

describe('KbPage', () => {
  it('table_rendersRowsFromQuery', async () => {
    mockPage([sample])
    renderPage()
    expect(await screen.findByText('技术文档')).toBeInTheDocument()
    expect(screen.getByText('技术资料')).toBeInTheDocument()
    expect(screen.getByText('3')).toBeInTheDocument()
  })

  it('emptyState_showsGuideText', async () => {
    mockPage([])
    renderPage()
    expect(await screen.findByText('还没有知识库，点击右上角"新建知识库"')).toBeInTheDocument()
  })

  it('deleteEmpty_singleConfirm_deletesWithoutForce', async () => {
    mockPage([sample])
    vi.mocked(deleteCategory).mockResolvedValue(undefined)
    renderPage()
    await screen.findByText('技术文档')
    await userEvent.click(screen.getByRole('button', { name: /删\s*除/ }))
    await userEvent.click(await screen.findByRole('button', { name: '确认删除' }))
    await waitFor(() => {
      expect(deleteCategory).toHaveBeenCalledWith(sample.id, false)
    })
  })

  it('deleteNonEmpty_secondConfirm_offersForceDelete', async () => {
    mockPage([sample])
    vi.mocked(deleteCategory).mockRejectedValueOnce(
      new ApiError(409, 'CATEGORY_NOT_EMPTY', '该知识库包含 2 个文档、1 条备忘、1 个会话，无法直接删除；确认后将连同这些内容一起删除', null, null),
    )
    vi.mocked(deleteCategory).mockResolvedValueOnce(undefined)
    renderPage()
    await screen.findByText('技术文档')
    await userEvent.click(screen.getByRole('button', { name: /删\s*除/ }))
    await userEvent.click(await screen.findByRole('button', { name: '确认删除' }))
    await userEvent.click(await screen.findByRole('button', { name: '确认删除全部内容' }))
    await waitFor(() => {
      expect(deleteCategory).toHaveBeenNthCalledWith(2, sample.id, true, 'test-confirmation')
    })
  })

  /** 17.10 第 9 行：强删确认文案如实显示后端给的文档数、备忘数、会话数。 */
  it('forceDeleteConfirm_showsBackendCountsVerbatim', async () => {
    mockPage([sample])
    vi.mocked(deleteCategory).mockRejectedValueOnce(
      new ApiError(409, 'CATEGORY_NOT_EMPTY', '该知识库包含 3 个文档、5 条备忘、1 个会话，无法直接删除；确认后将连同这些内容一起删除', null, null),
    )
    renderPage()
    await screen.findByText('技术文档')
    await userEvent.click(screen.getByRole('button', { name: /删\s*除/ }))
    await userEvent.click(await screen.findByRole('button', { name: '确认删除' }))
    const content = await screen.findByText((_, element) =>
      element?.tagName === 'DIV' && element.className === 'ant-modal-confirm-content' &&
      (element.textContent ?? '').includes('3 个文档、5 条备忘、1 个会话'))
    expect(content).toBeInTheDocument()
  })

  it('forceDelete_failure_showsErrorAndKeepsFlowOpen', async () => {
    mockPage([sample])
    // 第一次（非 force）触发 CATEGORY_NOT_EMPTY 进入强删确认；第二次（force）失败
    vi.mocked(deleteCategory).mockRejectedValueOnce(
      new ApiError(409, 'CATEGORY_NOT_EMPTY', '该知识库包含 2 个文档、0 条备忘、1 个会话，无法直接删除；确认后将连同这些内容一起删除', null, null),
    )
    vi.mocked(deleteCategory).mockRejectedValueOnce(
      new ApiError(500, 'INTERNAL_ERROR', '服务器内部错误', null, null),
    )
    renderPage()
    await screen.findByText('技术文档')
    await userEvent.click(screen.getByRole('button', { name: /删\s*除/ }))
    await userEvent.click(await screen.findByRole('button', { name: '确认删除' }))
    await userEvent.click(await screen.findByRole('button', { name: '确认删除全部内容' }))
    // B5：force 删除失败不再无感知，展示服务端错误信息
    expect(await screen.findByText('服务器内部错误')).toBeInTheDocument()
    expect(await screen.findByText('技术文档')).toBeInTheDocument()
  })

  it('searchInput_refetchesWithKeywordAfterDebounce', async () => {
    mockPage([sample])
    renderPage()
    await screen.findByText('技术文档')
    await userEvent.type(screen.getByPlaceholderText('按名称搜索'), '技术')
    await waitFor(() => {
      expect(fetchCategories).toHaveBeenLastCalledWith(expect.objectContaining({ keyword: '技术' }))
    }, { timeout: 3000 })
  })

  it('missingDescription_rowShowsBadge_editOpensGuidedModal', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({
      items: [{ ...sample, description: null, descriptionPresent: false }],
      total: 1,
      page: 1,
      limit: 20,
    })
    renderPage()
    expect(await screen.findByText('缺少描述')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: /编\s*辑/ }))
    expect(await screen.findByText('描述用于 AI 自动匹配知识库，请用一句话说明这个知识库的内容范围')).toBeInTheDocument()
  })})
