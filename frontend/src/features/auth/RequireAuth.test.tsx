import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router'
import { RequireAuth } from './RequireAuth'

const authMock = vi.hoisted(() => ({
  refresh: vi.fn(),
  state: { status: 'unauthenticated' as 'loading' | 'authenticated' | 'unauthenticated' | 'error', error: null as string | null },
}))

vi.mock('./AuthProvider', () => ({
  useAuth: () => ({
    status: authMock.state.status,
    mode: 'session',
    expiresAt: null,
    error: authMock.state.error,
    refresh: authMock.refresh,
    signIn: vi.fn(),
    signOut: vi.fn(),
  }),
}))

function LoginProbe() {
  const location = useLocation()
  return <div data-testid="login-page">{`${location.pathname}${location.search}`}</div>
}

function renderAt(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <Routes>
        <Route path="/login" element={<LoginProbe />} />
        <Route
          path="/documents"
          element={
            <RequireAuth>
              <div>受保护内容</div>
            </RequireAuth>
          }
        />
      </Routes>
    </MemoryRouter>,
  )
}

describe('RequireAuth', () => {
  beforeEach(() => {
    authMock.refresh.mockReset()
    authMock.state.status = 'unauthenticated'
    authMock.state.error = null
  })

  it('未登录跳转登录页并带上 next（含查询串）', () => {
    renderAt('/documents?page=2')
    expect(screen.getByTestId('login-page')).toHaveTextContent(
      '/login?next=%2Fdocuments%3Fpage%3D2',
    )
  })

  it('已登录渲染受保护内容', () => {
    authMock.state.status = 'authenticated'
    renderAt('/documents')
    expect(screen.getByText('受保护内容')).toBeInTheDocument()
  })

  it('校验中显示占位，不闪出内容', () => {
    authMock.state.status = 'loading'
    renderAt('/documents')
    expect(screen.getByRole('status')).toBeInTheDocument()
    expect(screen.queryByText('受保护内容')).toBeNull()
  })

  it('认证服务异常给重试按钮并触发 refresh', async () => {
    authMock.state.status = 'error'
    authMock.state.error = '网络不可用'
    const user = userEvent.setup()
    renderAt('/documents')
    expect(screen.getByText('认证服务暂时不可用')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /重\s*试/ }))
    expect(authMock.refresh).toHaveBeenCalledTimes(1)
  })
})
