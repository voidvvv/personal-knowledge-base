import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { QueryClient } from '@tanstack/react-query'
import { MESSAGES } from '@/i18n/zh-CN'
import { API_UNAUTHORIZED_EVENT } from '@/shared/api/auth-events'
import {
  fetchSession,
  login as loginRequest,
  logoutSession,
  SessionError,
  type SessionState,
} from './api'
import { clearPrivateClientState } from './cleanup'

export type AuthStatus = 'loading' | 'authenticated' | 'unauthenticated' | 'error'

export interface AuthContextValue {
  readonly status: AuthStatus
  readonly expiresAt: string | null
  readonly mode: 'session' | 'local'
  readonly error: string | null
  readonly logoutWarning: string | null
  readonly refresh: () => Promise<void>
  readonly signIn: (username: string, password: string) => Promise<void>
  readonly signOut: () => Promise<boolean>
}

const AuthContext = createContext<AuthContextValue | null>(null)

interface AuthState {
  readonly status: AuthStatus
  readonly session: SessionState | null
  readonly error: string | null
}

const INITIAL_STATE: AuthState = { status: 'loading', session: null, error: null }
const LOGOUT_PENDING_KEY = 'kb.logout-pending'

function readLogoutPending(): boolean {
  try {
    return window.localStorage.getItem(LOGOUT_PENDING_KEY) === '1'
  } catch {
    return false
  }
}

function writeLogoutPending(pending: boolean): void {
  try {
    if (pending) window.localStorage.setItem(LOGOUT_PENDING_KEY, '1')
    else window.localStorage.removeItem(LOGOUT_PENDING_KEY)
  } catch {
    // 隐私模式/禁用存储时忽略；警告仍会通过内存状态展示
  }
}

/** 登录态 Provider：启动时查询同域会话，401 广播与主动退出都会回到未登录。 */
export function AuthProvider({
  children,
  queryClient,
}: {
  readonly children: React.ReactNode
  /** 可选：登录态变化时清掉 React Query 里的私有页面数据，避免退出后残留。 */
  readonly queryClient?: QueryClient
}) {
  const [state, setState] = useState<AuthState>(INITIAL_STATE)
  const [logoutWarning, setLogoutWarning] = useState<string | null>(null)

  const loadSession = useCallback(async (): Promise<void> => {
    // 上一次服务端注销没有确认：不自动恢复登录态，避免用户误以为已注销。
    if (readLogoutPending()) {
      setLogoutWarning(MESSAGES.auth.logoutFailed)
      setState({ status: 'unauthenticated', session: null, error: null })
      return
    }
    try {
      const session = await fetchSession()
      setState({
        status: session.authenticated ? 'authenticated' : 'unauthenticated',
        session,
        error: null,
      })
    } catch (error) {
      const message = error instanceof Error ? error.message : '无法连接认证服务'
      setState({ status: 'error', session: null, error: message })
    }
  }, [])

  const refresh = useCallback(async (): Promise<void> => {
    setState({ status: 'loading', session: null, error: null })
    await loadSession()
  }, [loadSession])

  useEffect(() => {
    // 登录态是外部系统（/api/session）的初始快照；挂载时拉取一次并落到本地状态。
    // 该规则针对同步 setState 导致的级联渲染；loadSession 先 await 网络再 setState，不会同步渲染。
    // eslint-disable-next-line react-hooks/set-state-in-effect
    void loadSession()
  }, [loadSession])

  useEffect(() => {
    const handleUnauthorized = (): void => {
      // 会话已确定失效：清私有视图与本地数据，不保留“退出失败”警告。
      writeLogoutPending(false)
      setLogoutWarning(null)
      queryClient?.clear()
      void clearPrivateClientState()
      setState((current) =>
        current.status === 'unauthenticated'
          ? current
          : { status: 'unauthenticated', session: null, error: null },
      )
    }
    window.addEventListener(API_UNAUTHORIZED_EVENT, handleUnauthorized)
    return () => window.removeEventListener(API_UNAUTHORIZED_EVENT, handleUnauthorized)
  }, [queryClient])

  const signIn = useCallback(async (username: string, password: string): Promise<void> => {
    const session = await loginRequest(username, password)
    if (!session.authenticated) {
      throw new SessionError(401, 'INVALID_CREDENTIALS', '用户名或密码不正确')
    }
    writeLogoutPending(false)
    setLogoutWarning(null)
    setState({ status: 'authenticated', session, error: null })
  }, [])

  const signOut = useCallback(async (): Promise<boolean> => {
    const result = await logoutSession()
    // 无论服务端是否确认，都先清掉本机私有视图；失败时明确保留警告并要求重试。
    queryClient?.clear()
    await clearPrivateClientState()
    if (result.ok) {
      writeLogoutPending(false)
      setLogoutWarning(null)
    } else {
      writeLogoutPending(true)
      setLogoutWarning(MESSAGES.auth.logoutFailed)
    }
    setState({ status: 'unauthenticated', session: null, error: null })
    return result.ok
  }, [queryClient])

  const value = useMemo<AuthContextValue>(
    () => ({
      status: state.status,
      expiresAt: state.session?.expiresAt ?? null,
      mode: state.session?.mode ?? 'session',
      error: state.error,
      logoutWarning,
      refresh,
      signIn,
      signOut,
    }),
    [state, logoutWarning, refresh, signIn, signOut],
  )

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthContextValue {
  const value = useContext(AuthContext)
  if (value === null) {
    throw new Error('useAuth 必须在 AuthProvider 内使用')
  }
  return value
}
