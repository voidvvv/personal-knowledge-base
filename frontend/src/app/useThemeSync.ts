import { useEffect, useState } from 'react'
import { subscribeToSystemTheme, systemPrefersDark } from '@/shared/theme/system'
import { resolveTheme } from '@/shared/theme/types'
import { useThemeStore } from '@/stores/themeStore'
import type { ResolvedTheme, ThemeMode } from '@/shared/theme/types'

/**
 * 主题同步 hook（16.13 生效路径）：模式与系统偏好的唯一解析点。
 * - 把解析出的主题写到 documentElement.dataset.theme（驱动 tokens.css 双套变量）；
 * - mode=system 时订阅系统深浅色变化实时跟随，切出 system 移除监听；
 * - resolvedTheme 供 ConfigProvider 选算法（providers.tsx），切换只换 props，
 *   不卸载/重挂载、不刷新。
 */
export interface ThemeSync {
  readonly mode: ThemeMode
  readonly resolvedTheme: ResolvedTheme
  setMode: (mode: ThemeMode) => void
}

export function useThemeSync(): ThemeSync {
  const mode = useThemeStore((state) => state.mode)
  const setMode = useThemeStore((state) => state.setMode)
  const [systemDark, setSystemDark] = useState<boolean>(() => systemPrefersDark())

  useEffect(() => {
    if (mode !== 'system') {
      return undefined
    }
    return subscribeToSystemTheme((isDark) => {
      setSystemDark(isDark)
    })
  }, [mode])

  const resolvedTheme = resolveTheme(mode, systemDark)

  useEffect(() => {
    document.documentElement.dataset.theme = resolvedTheme
  }, [resolvedTheme])

  return { mode, resolvedTheme, setMode }
}
