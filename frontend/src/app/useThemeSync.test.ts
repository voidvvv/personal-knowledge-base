import { act } from '@testing-library/react'
import { renderHook } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useThemeStore } from '@/stores/themeStore'
import { useThemeSync } from './useThemeSync'

/**
 * 主题同步 hook（16.13 生效路径）：mode/系统变化 → documentElement.dataset.theme；
 * 跟随系统时订阅 matchMedia change，切出时移除监听。ConfigProvider 的明暗由
 * resolvedTheme 驱动（providers.tsx），不重挂载、不刷新。
 */
function installMatchMediaStub(initialMatches: boolean) {
  const listeners = new Set<(event: { matches: boolean }) => void>()
  const added: string[] = []
  const removed: string[] = []
  const mql = {
    matches: initialMatches,
    addEventListener: (_type: string, listener: (event: { matches: boolean }) => void) => {
      added.push(_type)
      listeners.add(listener)
    },
    removeEventListener: (_type: string, listener: (event: { matches: boolean }) => void) => {
      removed.push(_type)
      listeners.delete(listener)
    },
  }
  vi.stubGlobal('matchMedia', vi.fn().mockReturnValue(mql))
  return {
    added,
    removed,
    dispatch(matches: boolean) {
      for (const listener of [...listeners]) {
        listener({ matches })
      }
    },
  }
}

describe('useThemeSync', () => {
  let stub: ReturnType<typeof installMatchMediaStub>

  beforeEach(() => {
    window.localStorage.clear()
    useThemeStore.setState({ mode: 'system' })
    stub = installMatchMediaStub(false)
  })

  it('appliesResolvedThemeToDocumentElement', () => {
    useThemeStore.setState({ mode: 'dark' })
    const { result } = renderHook(() => useThemeSync())
    expect(result.current.resolvedTheme).toBe('dark')
    expect(document.documentElement.dataset.theme).toBe('dark')

    act(() => {
      result.current.setMode('light')
    })
    expect(result.current.resolvedTheme).toBe('light')
    expect(document.documentElement.dataset.theme).toBe('light')
  })

  it('systemMode_followsRealtimeSystemChange', () => {
    renderHook(() => useThemeSync())
    expect(document.documentElement.dataset.theme).toBe('light')

    act(() => {
      stub.dispatch(true)
    })
    expect(document.documentElement.dataset.theme).toBe('dark')

    act(() => {
      stub.dispatch(false)
    })
    expect(document.documentElement.dataset.theme).toBe('light')
  })

  it('leavingSystemMode_removesListener_andStopsFollowing', () => {
    const { result } = renderHook(() => useThemeSync())
    act(() => {
      result.current.setMode('light')
    })
    expect(stub.removed).toEqual(['change'])

    act(() => {
      stub.dispatch(true)
    })
    expect(document.documentElement.dataset.theme).toBe('light')
  })

  it('enteringSystemMode_subscribesToSystemChange', () => {
    useThemeStore.setState({ mode: 'dark' })
    const { result } = renderHook(() => useThemeSync())
    expect(stub.added).toEqual([])
    act(() => {
      result.current.setMode('system')
    })
    expect(stub.added).toEqual(['change'])
  })
})
