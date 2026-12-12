import '@testing-library/jest-dom/vitest'

import { cleanup } from '@testing-library/react'
import { afterEach, vi } from 'vitest'

// jsdom 环境默认没有真实后端：/api/session 返回本地直连会话，
// 让 App/布局的既有渲染测试在加入登录态后仍然自洽；需要真实会话语义的用例自行 stub fetch。
if (typeof window !== 'undefined' && typeof globalThis.fetch === 'function') {
  const originalFetch = globalThis.fetch.bind(globalThis)
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: string | URL | Request, init?: RequestInit): Promise<Response> => {
      const url =
        typeof input === 'string'
          ? input
          : input instanceof URL
            ? input.toString()
            : input.url
      if (url === '/api/session') {
        return new Response(
          JSON.stringify({ success: true, code: 'OK', message: '', authenticated: true, mode: 'local' }),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        )
      }
      return originalFetch(input, init)
    }),
  )
}

// functions/ 下的服务端单元测试使用 node 环境（没有 window），
// 这里只在 jsdom 环境做 antd / Testing Library 需要的补齐。
if (typeof window !== 'undefined') {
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
}

afterEach(() => {
  if (typeof window !== 'undefined') cleanup()
})
