import { beforeEach, describe, expect, it } from 'vitest'
import { readStoredThemeMode } from '@/shared/theme/storage'
import { useThemeStore } from './themeStore'

/** 主题状态（16.13）：初始值=存储值或 system；setMode 更新状态并落 localStorage。 */
describe('themeStore', () => {
  beforeEach(() => {
    window.localStorage.clear()
    useThemeStore.setState({ mode: 'system' })
  })

  it('initialMode_comesFromStorage', () => {
    window.localStorage.setItem('kb.theme', 'dark')
    expect(readStoredThemeMode()).toBe('dark')
  })

  it('setMode_updatesStateAndPersists', () => {
    expect(useThemeStore.getState().mode).toBe('system')
    useThemeStore.getState().setMode('dark')
    expect(useThemeStore.getState().mode).toBe('dark')
    expect(window.localStorage.getItem('kb.theme')).toBe('dark')
    useThemeStore.getState().setMode('light')
    expect(useThemeStore.getState().mode).toBe('light')
    expect(window.localStorage.getItem('kb.theme')).toBe('light')
  })

  it('setMode_replacesStateObject', () => {
    // 不可变口径：set 后 state 引用必须是新对象。
    const before = useThemeStore.getState()
    useThemeStore.getState().setMode('dark')
    const after = useThemeStore.getState()
    expect(after).not.toBe(before)
    expect(after.mode).toBe('dark')
  })
})
