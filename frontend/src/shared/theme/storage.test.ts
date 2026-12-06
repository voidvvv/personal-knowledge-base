import { beforeEach, describe, expect, it } from 'vitest'
import { readStoredThemeMode, writeStoredThemeMode } from './storage'

/** localStorage 边界：读旧值/坏值/无值；写后可读回。 */
describe('theme storage', () => {
  beforeEach(() => {
    window.localStorage.clear()
  })

  it('returnsSystemWhenNothingStored', () => {
    expect(readStoredThemeMode()).toBe('system')
  })

  it('readsBackWhatWasWritten', () => {
    writeStoredThemeMode('dark')
    expect(readStoredThemeMode()).toBe('dark')
    writeStoredThemeMode('light')
    expect(readStoredThemeMode()).toBe('light')
    writeStoredThemeMode('system')
    expect(readStoredThemeMode()).toBe('system')
  })

  it('fallsBackToSystemOnCorruptedStoredValue', () => {
    window.localStorage.setItem('kb.theme', 'blue')
    expect(readStoredThemeMode()).toBe('system')
    window.localStorage.setItem('kb.theme', '42')
    expect(readStoredThemeMode()).toBe('system')
    window.localStorage.setItem('kb.theme', JSON.stringify({ a: 1 }))
    expect(readStoredThemeMode()).toBe('system')
  })

  it('overwritesCorruptedValueOnNextWrite', () => {
    window.localStorage.setItem('kb.theme', 'blue')
    writeStoredThemeMode('light')
    expect(window.localStorage.getItem('kb.theme')).toBe('light')
  })
})
