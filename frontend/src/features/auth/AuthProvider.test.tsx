import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { act, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { API_UNAUTHORIZED_EVENT } from '@/shared/api/auth-events'
import { AuthProvider, useAuth } from './AuthProvider'

function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  })
}

const AUTHENTICATED = { success: true, authenticated: true, expiresAt: '2026-12-12T22:00:00.000Z' }

function Harness() {
  const { status, mode, error, logoutWarning, signIn, signOut } = useAuth()
  return (
    <div>
      <span data-testid="status">{status}</span>
      <span data-testid="mode">{mode}</span>
      <span data-testid="error">{error ?? ''}</span>
      <span data-testid="logout-warning">{logoutWarning ?? ''}</span>
      <button onClick={() => void signIn('kb', 'secret').catch(() => undefined)}>signin</button>
      <button onClick={() => void signOut()}>signout</button>
    </div>
  )
}

function renderProvider() {
  return render(
    <AuthProvider>
      <Harness />
    </AuthProvider>,
  )
}

describe('AuthProvider 登录态', () => {
  beforeEach(() => {
    window.localStorage.clear()
    window.sessionStorage.clear()
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('启动查询未登录会话', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => json({ success: true, authenticated: false })))
    renderProvider()
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('unauthenticated'))
  })

  it('启动查询已登录会话并保留过期时间', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => json(AUTHENTICATED)))
    renderProvider()
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('authenticated'))
    expect(screen.getByTestId('mode')).toHaveTextContent('session')
  })

  it('认证服务不可达时进入 error 状态，便于页面给重试', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => Promise.reject(new Error('network down'))))
    renderProvider()
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('error'))
    expect(screen.getByTestId('error')).toHaveTextContent('network down')
  })

  it('收到 401 广播后回到未登录，并清本应用私有数据', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => json(AUTHENTICATED)))
    renderProvider()
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('authenticated'))
    window.localStorage.setItem('kb.memoDraft', '私有草稿')
    window.localStorage.setItem('other.app.token', '无关数据')
    window.localStorage.setItem('kb.logout-pending', '1')
    await act(async () => {
      window.dispatchEvent(new CustomEvent(API_UNAUTHORIZED_EVENT))
    })
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('unauthenticated'))
    await waitFor(() => expect(window.localStorage.getItem('kb.memoDraft')).toBeNull())
    expect(window.localStorage.getItem('other.app.token')).toBe('无关数据')
    expect(window.localStorage.getItem('kb.logout-pending')).toBeNull()
    expect(screen.getByTestId('logout-warning').textContent).toBe('')
  })

  it('登录成功后状态切到已登录', async () => {
    const fetchMock = vi.fn(async (_input: string | URL | Request, init?: RequestInit) => {
      if ((init?.method ?? 'GET') === 'POST') return json(AUTHENTICATED)
      return json({ success: true, authenticated: false })
    })
    vi.stubGlobal('fetch', fetchMock)
    const user = userEvent.setup()
    renderProvider()
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('unauthenticated'))
    await user.click(screen.getByRole('button', { name: 'signin' }))
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('authenticated'))
    const postCall = fetchMock.mock.calls.find(([, init]) => init?.method === 'POST')
    expect(postCall).toBeDefined()
  })

  it('退出成功：DELETE 2xx，清私有数据，无警告', async () => {
    window.localStorage.setItem('kb.memoDraft', '私有草稿')
    const fetchMock = vi.fn(async (_input: string | URL | Request, init?: RequestInit) => {
      if ((init?.method ?? 'GET') === 'DELETE') return json({ success: true, authenticated: false })
      return json(AUTHENTICATED)
    })
    vi.stubGlobal('fetch', fetchMock)
    const user = userEvent.setup()
    renderProvider()
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('authenticated'))
    await user.click(screen.getByRole('button', { name: 'signout' }))
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('unauthenticated'))
    expect(window.localStorage.getItem('kb.memoDraft')).toBeNull()
    expect(screen.getByTestId('logout-warning').textContent).toBe('')
    expect(fetchMock.mock.calls.some(([, init]) => init?.method === 'DELETE')).toBe(true)
  })

  it('退出失败：仍清私有视图，但明确警告会话可能仍有效并支持重试', async () => {
    let deleteOk = false
    window.localStorage.setItem('kb.memoDraft', '私有草稿')
    const fetchMock = vi.fn(async (_input: string | URL | Request, init?: RequestInit) => {
      if ((init?.method ?? 'GET') === 'DELETE') {
        return deleteOk ? json({ success: true }) : json({ success: false }, 503)
      }
      return json(AUTHENTICATED)
    })
    vi.stubGlobal('fetch', fetchMock)
    const user = userEvent.setup()
    renderProvider()
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('authenticated'))
    await user.click(screen.getByRole('button', { name: 'signout' }))
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('unauthenticated'))
    expect(window.localStorage.getItem('kb.memoDraft')).toBeNull()
    expect(screen.getByTestId('logout-warning')).toHaveTextContent('服务器未确认注销')
    expect(window.localStorage.getItem('kb.logout-pending')).toBe('1')

    deleteOk = true
    await user.click(screen.getByRole('button', { name: 'signout' }))
    await waitFor(() => expect(screen.getByTestId('logout-warning').textContent).toBe(''))
    expect(window.localStorage.getItem('kb.logout-pending')).toBeNull()
  })

  it('刷新时发现上次注销未确认：不自动恢复登录态，保持警告', async () => {
    window.localStorage.setItem('kb.logout-pending', '1')
    const fetchMock = vi.fn(async () => json(AUTHENTICATED))
    vi.stubGlobal('fetch', fetchMock)
    renderProvider()
    await waitFor(() => expect(screen.getByTestId('status')).toHaveTextContent('unauthenticated'))
    expect(screen.getByTestId('logout-warning')).toHaveTextContent('服务器未确认注销')
    expect(fetchMock).not.toHaveBeenCalled()
  })
})
