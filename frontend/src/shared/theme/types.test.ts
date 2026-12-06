import { describe, expect, it } from 'vitest'
import { parseStoredThemeMode, resolveTheme, THEME_STORAGE_KEY } from './types'

/** 主题机制纯逻辑：存储值解析（边界校验）与模式到明暗的解析。 */
describe('theme types helpers', () => {
  describe('parseStoredThemeMode', () => {
    it('acceptsThreeKnownModes', () => {
      expect(parseStoredThemeMode('light')).toBe('light')
      expect(parseStoredThemeMode('dark')).toBe('dark')
      expect(parseStoredThemeMode('system')).toBe('system')
    })

    it('rejectsUnknownValuesAsNull', () => {
      expect(parseStoredThemeMode('blue')).toBeNull()
      expect(parseStoredThemeMode('')).toBeNull()
      expect(parseStoredThemeMode('LIGHT')).toBeNull()
      expect(parseStoredThemeMode('null')).toBeNull()
    })

    it('rejectsNonStringValues', () => {
      expect(parseStoredThemeMode(null)).toBeNull()
      expect(parseStoredThemeMode(undefined)).toBeNull()
      expect(parseStoredThemeMode(42)).toBeNull()
      expect(parseStoredThemeMode({ mode: 'dark' })).toBeNull()
    })
  })

  describe('resolveTheme', () => {
    it('lightModeResolvesToLightRegardlessOfSystem', () => {
      expect(resolveTheme('light', true)).toBe('light')
      expect(resolveTheme('light', false)).toBe('light')
    })

    it('darkModeResolvesToDarkRegardlessOfSystem', () => {
      expect(resolveTheme('dark', false)).toBe('dark')
      expect(resolveTheme('dark', true)).toBe('dark')
    })

    it('systemModeFollowsSystemPreference', () => {
      expect(resolveTheme('system', true)).toBe('dark')
      expect(resolveTheme('system', false)).toBe('light')
    })
  })

  it('storageKeyIsKbTheme', () => {
    expect(THEME_STORAGE_KEY).toBe('kb.theme')
  })
})
