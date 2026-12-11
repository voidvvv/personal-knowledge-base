import { act, renderHook } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { useKeyboardInset } from './useKeyboardInset'

type ChangeListener = () => void

interface FakeVisualViewport {
  height: number
  offsetTop: number
  listeners: Set<ChangeListener>
}

let fake: FakeVisualViewport | null = null
const originalInnerHeight = window.innerHeight
const originalVisualViewport = Object.getOwnPropertyDescriptor(window, 'visualViewport')

function installVisualViewport(height: number, offsetTop = 0): FakeVisualViewport {
  fake = { height, offsetTop, listeners: new Set<ChangeListener>() }
  Object.defineProperty(window, 'innerHeight', { configurable: true, value: 800 })
  Object.defineProperty(window, 'visualViewport', {
    configurable: true,
    value: {
      get height() {
        if (fake === null) {
          throw new Error('fake visualViewport missing')
        }
        return fake.height
      },
      get offsetTop() {
        if (fake === null) {
          throw new Error('fake visualViewport missing')
        }
        return fake.offsetTop
      },
      addEventListener: (type: string, listener: ChangeListener) => {
        if (type === 'resize' || type === 'scroll') {
          fake?.listeners.add(listener)
        }
      },
      removeEventListener: (_type: string, listener: ChangeListener) => {
        fake?.listeners.delete(listener)
      },
    },
  })
  return fake
}

function fireViewportChange(): void {
  for (const listener of [...(fake?.listeners ?? [])]) {
    listener()
  }
}

afterEach(() => {
  fake = null
  Object.defineProperty(window, 'innerHeight', { configurable: true, value: originalInnerHeight })
  if (originalVisualViewport === undefined) {
    Reflect.deleteProperty(window, 'visualViewport')
  } else {
    Object.defineProperty(window, 'visualViewport', originalVisualViewport)
  }
})

/** FR-N8 / 02·19.6：键盘偏移只认 visualViewport 的 resize/scroll，不用 window.resize。 */
describe('useKeyboardInset', () => {
  it('noVisualViewport_returnsZero', () => {
    Reflect.deleteProperty(window, 'visualViewport')
    const { result } = renderHook(() => useKeyboardInset(true))
    expect(result.current).toBe(0)
  })

  it('disabled_returnsZero_withoutSubscribing', () => {
    const viewport = installVisualViewport(500)
    const { result } = renderHook(() => useKeyboardInset(false))
    expect(result.current).toBe(0)
    expect(viewport.listeners.size).toBe(0)
  })

  it('tracksViewportResizeAndScroll', () => {
    const viewport = installVisualViewport(800)
    const { result } = renderHook(() => useKeyboardInset(true))
    expect(result.current).toBe(0)

    viewport.height = 500
    act(() => {
      fireViewportChange()
    })
    expect(result.current).toBe(300)

    // 页面被键盘顶起时 offsetTop 变化，用同一口径再算一次。
    viewport.offsetTop = 40
    act(() => {
      fireViewportChange()
    })
    expect(result.current).toBe(260)
  })

  it('unmount_removesViewportListeners', () => {
    const viewport = installVisualViewport(800)
    const { unmount } = renderHook(() => useKeyboardInset(true))
    expect(viewport.listeners.size).toBe(1)
    unmount()
    expect(viewport.listeners.size).toBe(0)
  })
})
