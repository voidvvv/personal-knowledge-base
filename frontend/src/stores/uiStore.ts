import { create } from 'zustand'

/**
 * 9.4/16.11 界面状态：侧边栏折叠、当前选中的知识库集合（多选）。
 * 更新永远用新对象/新数组替换（12.1 不可变）。
 */
interface UiState {
  isSidebarCollapsed: boolean
  selectedCategoryIds: string[]
  toggleSidebar: () => void
  setSelectedCategories: (categoryIds: string[]) => void
}

export const useUiStore = create<UiState>((set) => ({
  isSidebarCollapsed: false,
  selectedCategoryIds: [],
  toggleSidebar: () => set((state) => ({ isSidebarCollapsed: !state.isSidebarCollapsed })),
  setSelectedCategories: (categoryIds) => set({ selectedCategoryIds: [...categoryIds] }),
}))
