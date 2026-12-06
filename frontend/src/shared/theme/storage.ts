import { parseStoredThemeMode, THEME_STORAGE_KEY, type ThemeMode } from './types'

/**
 * 主题选择的 localStorage 读写（边界处校验）。存储不可用或值损坏时按跟随系统回退。
 */
export function readStoredThemeMode(): ThemeMode {
  try {
    return parseStoredThemeMode(window.localStorage.getItem(THEME_STORAGE_KEY)) ?? 'system'
  } catch {
    // localStorage 不可用（隐私模式等）：按跟随系统回退，不做任何写操作。
    return 'system'
  }
}

export function writeStoredThemeMode(mode: ThemeMode): void {
  try {
    window.localStorage.setItem(THEME_STORAGE_KEY, mode)
  } catch {
    // 写不进去（配额/隐私模式）不影响当前会话的主题生效。
  }
}
