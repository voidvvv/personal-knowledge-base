import { create } from 'zustand'

/**
 * 界面状态（9.4）：侧边栏折叠、当前选中的知识库。更新永远用新对象替换。
 */
interface UiState {
  isSidebarCollapsed: boolean
  selectedCategoryId: string | null
  toggleSidebar: () => void
  setSelectedCategory: (categoryId: string | null) => void
}

export const useUiStore = create<UiState>((set) => ({
  isSidebarCollapsed: false,
  selectedCategoryId: null,
  toggleSidebar: () => set((state) => ({ isSidebarCollapsed: !state.isSidebarCollapsed })),
  setSelectedCategory: (categoryId) => set({ selectedCategoryId: categoryId }),
}))
