import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { renderWithProviders } from '@/test/utils'
import { CategorySelect } from './CategorySelect'
import { fetchCategories } from '@/features/category/api'

vi.mock('@/features/category/api', () => ({
  createCategory: vi.fn(),
  updateCategory: vi.fn(),
  deleteCategory: vi.fn(),
  fetchCategories: vi.fn(),
  fetchCategory: vi.fn(),
}))

const categorySample = {
  id: '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f',
  name: '技术文档',
  description: null,
  documentCount: 12,
  readyDocumentCount: 10,
  chunkCount: 1532,
  version: 0,
  createdAt: '2026-12-05T02:00:00Z',
  updatedAt: '2026-12-05T02:00:00Z',
}

describe('CategorySelect', () => {
  it('options_showNameWithDocumentAndChunkCounts', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({
      items: [categorySample],
      total: 1,
      page: 1,
      limit: 100,
    })
    renderWithProviders(<CategorySelect />)
    const combo = screen.getByRole('combobox')
    await userEvent.click(combo)
    expect(await screen.findByText(/技术文档（12 文档 \/ 1532 切片）/)).toBeInTheDocument()
  })

  it('selector_limit100Query', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [], total: 0, page: 1, limit: 100 })
    renderWithProviders(<CategorySelect />)
    await waitFor(() => {
      expect(fetchCategories).toHaveBeenCalledWith({ page: 1, limit: 100 })
      expect(fetchCategories).toHaveBeenCalledTimes(1)
    })
  })
})
