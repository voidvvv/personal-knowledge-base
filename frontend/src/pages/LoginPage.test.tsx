import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { ReactNode } from 'react'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useLocation } from 'react-router'
import { SessionError } from '@/features/auth/api'
import { renderWithProviders } from '@/test/utils'
import LoginPage from './LoginPage'

const authMock = vi.hoisted(() => ({
  signIn: vi.fn(),
  signOut: vi.fn(),
  refresh: vi.fn(),
  state: {
    status: 'unauthenticated' as 'loading' | 'authenticated' | 'unauthenticated' | 'error',
    mode: 'session' as 'session' | 'local',
    logoutWarning: null as string | null,
  },
}))

vi.mock('@/features/auth/AuthProvider', () => ({
  AuthProvider: ({ children }: { children: ReactNode }) => children,
  useAuth: () => ({
    status: authMock.state.status,
    mode: authMock.state.mode,
    expiresAt: null,
    error: null,
    logoutWarning: authMock.state.logoutWarning,
    refresh: authMock.refresh,
    signIn: authMock.signIn,
    signOut: authMock.signOut,
  }),
}))

function LocationProbe() {
  const location = useLocation()
  return <div data-testid="location-probe">{`${location.pathname}${location.search}`}</div>
}

function renderLogin(entry = '/login') {
  return renderWithProviders(
    <>
      <LoginPage />
      <LocationProbe />
    </>,
    { initialEntries: [entry] },
  )
}

describe('LoginPage', () => {
  beforeEach(() => {
    authMock.signIn.mockReset()
    authMock.signOut.mockReset()
    authMock.state.status = 'unauthenticated'
    authMock.state.mode = 'session'
    authMock.state.logoutWarning = null
  })

  it('渲染中文登录界面与安全说明', () => {
    renderLogin()
    expect(screen.getByRole('heading', { level: 1, name: '欢迎回来' })).toBeInTheDocument()
    expect(screen.getByLabelText('用户名')).toBeInTheDocument()
    expect(screen.getByLabelText('密码')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /登\s*录/ })).toBeInTheDocument()
    expect(screen.getByText(/仅限本人使用/)).toBeInTheDocument()
  })

  it('空用户名或密码：本地提示，不发请求', async () => {
    const user = userEvent.setup()
    renderLogin()
    await user.click(screen.getByRole('button', { name: /登\s*录/ }))
    expect(screen.getByRole('alert')).toHaveTextContent('请输入用户名和密码')
    expect(authMock.signIn).not.toHaveBeenCalled()
  })

  it('凭据错误显示明确中文错误，且不跳转', async () => {
    const user = userEvent.setup()
    authMock.signIn.mockRejectedValueOnce(new SessionError(401, 'INVALID_CREDENTIALS', '用户名或密码不正确'))
    renderLogin()
    await user.type(screen.getByLabelText('用户名'), 'kb')
    await user.type(screen.getByLabelText('密码'), 'wrong')
    await user.click(screen.getByRole('button', { name: /登\s*录/ }))
    expect(await screen.findByRole('alert')).toHaveTextContent('用户名或密码不正确')
    expect(screen.getByTestId('location-probe')).toHaveTextContent('/login')
  })

  it('登录成功后跳转 next（站内相对路径）', async () => {
    const user = userEvent.setup()
    authMock.signIn.mockResolvedValueOnce(undefined)
    renderLogin('/login?next=%2Fdocuments%3Fpage%3D2')
    await user.type(screen.getByLabelText('用户名'), 'kb')
    await user.type(screen.getByLabelText('密码'), 'correct')
    await user.click(screen.getByRole('button', { name: /登\s*录/ }))
    await waitFor(() =>
      expect(screen.getByTestId('location-probe')).toHaveTextContent('/documents?page=2'),
    )
  })

  it('拒绝开放重定向：外部 next 回到首页', async () => {
    const user = userEvent.setup()
    authMock.signIn.mockResolvedValueOnce(undefined)
    renderLogin('/login?next=https%3A%2F%2Fevil.example%2Fsteal')
    await user.type(screen.getByLabelText('用户名'), 'kb')
    await user.type(screen.getByLabelText('密码'), 'correct')
    await user.click(screen.getByRole('button', { name: /登\s*录/ }))
    await waitFor(() => expect(screen.getByTestId('location-probe')).toHaveTextContent('/'))
  })

  it('已登录访问登录页时回 next', async () => {
    authMock.state.status = 'authenticated'
    renderLogin('/login?next=%2Fkb')
    await waitFor(() => expect(screen.getByTestId('location-probe')).toHaveTextContent('/kb'))
  })

  it('本地直连模式已登录也停留登录页（便于查看与截图）', () => {
    authMock.state.status = 'authenticated'
    authMock.state.mode = 'local'
    renderLogin()
    expect(screen.getByRole('heading', { level: 1, name: '欢迎回来' })).toBeInTheDocument()
  })

  it('上次注销未确认时显示警告并支持重试退出', async () => {
    const user = userEvent.setup()
    authMock.state.logoutWarning =
      '退出未完成：服务器未确认注销，当前会话可能仍然有效。请重试退出或关闭浏览器。'
    renderLogin()
    expect(screen.getByRole('alert')).toHaveTextContent('服务器未确认注销')
    await user.click(screen.getByRole('button', { name: /重试退出/ }))
    expect(authMock.signOut).toHaveBeenCalledTimes(1)
  })
})
