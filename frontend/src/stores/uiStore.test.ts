import { beforeEach, describe, expect, it } from 'vitest'
import { useUiStore } from './uiStore'

/** 界面状态 store：切换与设置都产生新状态对象/新数组（16.11 多选）。 */
describe('uiStore', () => {
  beforeEach(() => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [] })
  })

  it('toggleSidebar_flipsFlag', () => {
    expect(useUiStore.getState().isSidebarCollapsed).toBe(false)
    useUiStore.getState().toggleSidebar()
    expect(useUiStore.getState().isSidebarCollapsed).toBe(true)
    useUiStore.getState().toggleSidebar()
    expect(useUiStore.getState().isSidebarCollapsed).toBe(false)
  })

  it('setSelectedCategories_storesArrayAndCopies', () => {
    const input = ['cat-1', 'cat-2']
    useUiStore.getState().setSelectedCategories(input)
    expect(useUiStore.getState().selectedCategoryIds).toEqual(['cat-1', 'cat-2'])
    const stored = useUiStore.getState().selectedCategoryIds
    input.push('cat-3')
    expect(stored).toEqual(['cat-1', 'cat-2'])
    expect(useUiStore.getState().selectedCategoryIds).not.toBe(input)
  })
})
