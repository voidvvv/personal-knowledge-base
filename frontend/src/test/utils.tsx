import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { App as AntdApp } from 'antd'
import { render } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import type { ReactNode } from 'react'
import { AuthProvider } from '@/features/auth/AuthProvider'

/** 组件测试渲染工具：带 Query、antd App（useApp 上下文）、登录态与 Router 包裹。 */
export function renderWithProviders(ui: ReactNode, options: { initialEntries?: string[] } = {}) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={queryClient}>
      <AntdApp>
        <AuthProvider>
          <MemoryRouter initialEntries={options.initialEntries ?? ['/']}>
            {ui}
          </MemoryRouter>
        </AuthProvider>
      </AntdApp>
    </QueryClientProvider>,
  )
}
