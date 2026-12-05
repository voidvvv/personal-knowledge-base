import '@testing-library/jest-dom/vitest'

import { cleanup } from '@testing-library/react'
import { afterEach } from 'vitest'

// jsdom 没有 matchMedia，antd 的响应式栅格与 Modal 需要
Object.defineProperty(window, 'matchMedia', {
  writable: true,
  value: (query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => undefined,
    removeListener: () => undefined,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
    dispatchEvent: () => false,
  }),
})

// jsdom 没有 ResizeObserver，antd 的 Table/Select 虚拟滚动需要
class ResizeObserverStub {
  observe() {
    // no-op
  }

  unobserve() {
    // no-op
  }

  disconnect() {
    // no-op
  }
}

Object.defineProperty(window, 'ResizeObserver', { writable: true, value: ResizeObserverStub })

afterEach(() => {
  cleanup()
})
