import { create } from 'zustand'
import { readStoredThemeMode, writeStoredThemeMode } from '@/shared/theme/storage'
import type { ThemeMode } from '@/shared/theme/types'

/**
 * 主题模式状态（16.13 实现方案）：三态，选择持久化到 localStorage（键 kb.theme），
 * 初始值 = 存储值或跟随系统。实际生效的明暗由 useThemeSync 解析（含系统跟随）。
 */
interface ThemeState {
  readonly mode: ThemeMode
  setMode: (mode: ThemeMode) => void
}

export const useThemeStore = create<ThemeState>((set) => ({
  mode: readStoredThemeMode(),
  setMode: (mode) => {
    writeStoredThemeMode(mode)
    set((state) => (state.mode === mode ? state : { ...state, mode }))
  },
}))
