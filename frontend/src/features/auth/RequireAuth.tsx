import { Button, Result, Spin } from 'antd'
import { Navigate, useLocation } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { useAuth } from './AuthProvider'

function AuthSplash() {
  return (
    <div className="kb-auth-splash" role="status" aria-live="polite">
      <span className="kb-login-mark kb-auth-splash-mark" aria-hidden="true">
        {MESSAGES.appBrandGlyph}
      </span>
      <Spin size="small" />
      <span className="kb-auth-splash-text">{MESSAGES.auth.checking}</span>
    </div>
  )
}

/** 受保护路由：未登录跳转登录页并带 next；认证服务异常时给重试，不白屏。 */
export function RequireAuth({ children }: { readonly children: React.ReactNode }) {
  const { status, error, refresh } = useAuth()
  const location = useLocation()

  if (status === 'loading') return <AuthSplash />
  if (status === 'error') {
    return (
      <div className="kb-auth-splash">
        <Result
          status="warning"
          title={MESSAGES.auth.serviceErrorTitle}
          subTitle={error ?? MESSAGES.auth.serviceErrorHint}
          extra={
            <Button type="primary" onClick={() => void refresh()}>
              {MESSAGES.auth.retry}
            </Button>
          }
        />
      </div>
    )
  }
  if (status === 'unauthenticated') {
    const next = `${location.pathname}${location.search}`
    const target =
      next === '/' || next === '/login' || next.startsWith('/login?') ? '/' : next
    return <Navigate to={`/login?next=${encodeURIComponent(target)}`} replace />
  }
  return <>{children}</>
}
