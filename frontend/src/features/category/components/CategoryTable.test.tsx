import { describe, expect, it, vi } from 'vitest'
import { renderWithProviders } from '@/test/utils'
import { screen } from '@testing-library/react'
import { CategoryTable } from './CategoryTable'
import type { Category, Page } from '@/shared/api/schemas'

vi.mock('@/features/category/api', () => ({
  fetchCategories: vi.fn(),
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

const emptyDescription: Category = { ...sample, id: 'aaaaaaa1-0000-4000-8000-000000000002', name: '无描述库', documentCount: 7, description: null, descriptionPresent: false }

/** 16.13.6 表格规格：标题列 600/heading、数字列 tabular-nums、说明列次要色。 */
describe('CategoryTable M5B 结构', () => {
  it('cells_carryFireflyColumnClasses', () => {
    const data: Page<Category> = { items: [sample, emptyDescription], total: 2, page: 1, limit: 20 }
    renderWithProviders(<CategoryTable data={data} isLoading={false} page={1} limit={20} onPageChange={() => {}} onEdit={() => {}} onDelete={() => {}} />)
    expect(screen.getByText('技术文档').closest('td')).toHaveClass('kb-cell-title')
    expect(screen.getByText('3').closest('td')).toHaveClass('kb-cell-num')
    const createdAtCells = screen.getAllByText(/2026-12-05/)
    expect(createdAtCells.length).toBeGreaterThanOrEqual(1)
    for (const cell of createdAtCells) {
      expect(cell.closest('td')).toHaveClass('kb-cell-dim')
    }
    // 缺少描述标记：语义令牌软底胶囊（antd Tag 预设金色不达标，见对比度实测）
    const badge = screen.getByText('缺少描述').closest('.kb-status-badge')
    expect(badge).not.toBeNull()
    expect(badge).toHaveClass('kb-status-warning')
  })

  /** D33/17.10 第 8 行：表格显示备忘数列（文档数不含备忘，备忘数单列）。 */
  it('memoCountColumn_rendersHeaderAndValue', () => {
    const data: Page<Category> = { items: [sample], total: 1, page: 1, limit: 20 }
    renderWithProviders(<CategoryTable data={data} isLoading={false} page={1} limit={20} onPageChange={() => {}} onEdit={() => {}} onDelete={() => {}} />)
    expect(screen.getByText('备忘数')).toBeInTheDocument()
    expect(screen.getByText('2')).toBeInTheDocument()
  })
})
