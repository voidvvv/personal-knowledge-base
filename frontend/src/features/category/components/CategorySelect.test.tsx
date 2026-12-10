import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { renderWithProviders } from '@/test/utils'
import { useUiStore } from '@/stores/uiStore'
import { CATEGORY_MAX_COUNT, CategorySelect } from './CategorySelect'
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
  descriptionPresent: true,
  readyDocumentCount: 10,
  memoCount: 10,
  chunkCount: 1532,
  version: 0,
  createdAt: '2026-12-05T02:00:00Z',
  updatedAt: '2026-12-05T02:00:00Z',
}

describe('CategorySelect', () => {
  beforeEach(() => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [] })
  })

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

  /** 裁决 5：多选标签只显示名称；文档数/切片数留在下拉选项与统计行（16.11 口径不变）。 */
  it('selectedTags_showNameOnly_ruling5', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({
      items: [categorySample],
      total: 1,
      page: 1,
      limit: 100,
    })
    renderWithProviders(<CategorySelect value={[categorySample.id]} />)
    await screen.findByRole('combobox')
    await waitFor(() => {
      expect(document.querySelector('.ant-select-selection-item')?.textContent).toBe('技术文档')
    })
  })

  it('selector_limit100Query', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [], total: 0, page: 1, limit: 100 })
    renderWithProviders(<CategorySelect />)
    await waitFor(() => {
      expect(fetchCategories).toHaveBeenCalledWith({ page: 1, limit: 100 })
      expect(fetchCategories).toHaveBeenCalledTimes(1)
    })
  })

  /** 16.11：多选——逐个点选回调数组；搜索仍按 label 过滤。 */
  it('multiSelect_emitsArray_andKeepsSearch', async () => {
    const second = { ...categorySample, id: '7d2f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e60', name: '会议纪要' }
    vi.mocked(fetchCategories).mockResolvedValue({
      items: [categorySample, second],
      total: 2,
      page: 1,
      limit: 100,
    })
    const onChange = vi.fn()
    renderWithProviders(<CategorySelect onChange={onChange} />)
    const user = userEvent.setup()
    await user.click(screen.getByRole('combobox'))
    await user.click(await dropdownOption(/技术文档（/))
    expect(onChange).toHaveBeenCalledWith(['6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f'])
    await user.click(await dropdownOption(/会议纪要（/))
    expect(onChange).toHaveBeenCalledWith([
      '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f',
      '7d2f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e60',
    ])
    // 搜索：输入过滤下拉项（选中的标签同 title，只在下拉里断言）
    await user.type(screen.getByRole('combobox'), '会议')
    expect(optionsInDropdown(/会议纪要（/)).toHaveLength(1)
    expect(optionsInDropdown(/技术文档（/)).toHaveLength(0)
  })

  /** 16.11：全选——最多到上限 10 个；已选满时全选按钮禁用。 */
  it('selectAll_fillsUpToCap_andDisablesWhenFull', async () => {
    const items = Array.from({ length: 12 }, (_, index) => ({
      ...categorySample,
      id: `6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e${index.toString().padStart(2, '0')}`,
      name: `知识库${index}`,
    }))
    vi.mocked(fetchCategories).mockResolvedValue({ items, total: 12, page: 1, limit: 100 })
    const onChange = vi.fn()
    renderWithProviders(
      <CategorySelect value={['6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e00']} onChange={onChange} />,
    )
    const user = userEvent.setup()
    await user.click(screen.getByTestId('select-all-categories'))
    const selected = onChange.mock.calls[0]?.[0] as string[]
    expect(selected).toHaveLength(CATEGORY_MAX_COUNT)
    // 选满 10 个后全选按钮禁用（不能再选）
    renderWithProviders(
      <CategorySelect
        value={items.slice(0, CATEGORY_MAX_COUNT).map((item) => item.id)}
        onChange={onChange}
      />,
    )
    expect(screen.getAllByTestId('select-all-categories').at(-1)).toBeDisabled()
  })

  /** 16.11：选满 10 个后不能再选（antd maxCount 屏蔽额外选择，onChange 不触发）。 */
  it('maxCount_blocksSelectionBeyondCap', async () => {
    const items = Array.from({ length: 11 }, (_, index) => ({
      ...categorySample,
      id: `6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d5${index.toString().padStart(2, '0')}`,
      name: `限选库${index}`,
    }))
    vi.mocked(fetchCategories).mockResolvedValue({ items, total: 11, page: 1, limit: 100 })
    const onChange = vi.fn()
    // 未选中的第 11 个库放在列表首位，保证在下拉可视区内（虚拟滚动不渲染列表外选项）
    renderWithProviders(
      <CategorySelect value={items.slice(1).map((item) => item.id)} onChange={onChange} />,
    )
    const user = userEvent.setup()
    await user.click(screen.getByRole('combobox'))
    const option = await dropdownOption(/限选库0（/)
    await user.click(option)
    expect(onChange).not.toHaveBeenCalled()
  })

  /** 下拉选项定位：antd multiple 模式下选中项同时渲染为标签，只认下拉容器里的选项。 */
  function optionsInDropdown(pattern: RegExp): HTMLElement[] {
    return screen
      .queryAllByTitle(pattern)
      .filter((element) => element.closest('.ant-select-dropdown') !== null)
  }

  async function dropdownOption(pattern: RegExp): Promise<HTMLElement> {
    const option = await screen.findByTitle(pattern)
    return optionsInDropdown(pattern)[0] ?? option
  }
})
