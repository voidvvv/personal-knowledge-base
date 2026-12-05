import { beforeEach, describe, expect, it } from 'vitest'
import { useUiStore } from './uiStore'

/** 界面状态 store：切换与设置都产生新状态对象。 */
describe('uiStore', () => {
  beforeEach(() => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryId: null })
  })

  it('toggleSidebar_flipsFlag', () => {
    expect(useUiStore.getState().isSidebarCollapsed).toBe(false)
    useUiStore.getState().toggleSidebar()
    expect(useUiStore.getState().isSidebarCollapsed).toBe(true)
    useUiStore.getState().toggleSidebar()
    expect(useUiStore.getState().isSidebarCollapsed).toBe(false)
  })

  it('setSelectedCategory_storesValue', () => {
    useUiStore.getState().setSelectedCategory('cat-1')
    expect(useUiStore.getState().selectedCategoryId).toBe('cat-1')
  })
})
