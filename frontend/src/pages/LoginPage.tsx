import {
  LockOutlined,
  LoginOutlined,
  SafetyCertificateOutlined,
  UserOutlined,
} from '@ant-design/icons'
import { Button, Input } from 'antd'
import { useState } from 'react'
import { Navigate, useLocation, useNavigate } from 'react-router'
import { ThemeSwitch } from '@/app/layout/ThemeSwitch'
import { useAuth } from '@/features/auth/AuthProvider'
import { SessionError } from '@/features/auth/api'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 登录页（同域 /api/session）：
 * - 只接受站内相对 next，拒绝 //、/\\ 与 /login 自身，防开放重定向；
 * - 口令不写任何本地存储，提交后由服务端校验并签发 HttpOnly 会话 Cookie；
 * - 已登录访问时直接回 next（本地 dev 直连模式除外，便于查看登录页）。
 */
function safeNext(raw: string | null): string {
  if (raw === null || raw === '') return '/'
  if (!raw.startsWith('/') || raw.startsWith('//') || raw.startsWith('/\\')) return '/'
  if (raw === '/login' || raw.startsWith('/login?') || raw.startsWith('/login/')) return '/'
  return raw
}

function loginErrorText(error: unknown): string {
  if (error instanceof SessionError) {
    if (error.status === 401) return MESSAGES.auth.invalidCredentials
    if (error.status === 429) return MESSAGES.auth.rateLimited
    if (error.status >= 500) return MESSAGES.auth.networkError
    return error.message || MESSAGES.auth.genericError
  }
  return MESSAGES.auth.networkError
}

export default function LoginPage() {
  const { status, mode, signIn, signOut, logoutWarning } = useAuth()
  const navigate = useNavigate()
  const location = useLocation()
  // 只在首次进入登录页时确定 next：登录成功后路由会卸载本页；
  // 若组件仍挂载（测试或特殊布局），也不会因 location 变化产生二次跳转循环。
  const [next] = useState(() => safeNext(new URLSearchParams(location.search).get('next')))
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [submitting, setSubmitting] = useState(false)

  if (status === 'authenticated' && mode !== 'local') {
    return <Navigate to={next} replace />
  }

  const handleSubmit = async (event: React.FormEvent<HTMLFormElement>): Promise<void> => {
    event.preventDefault()
    if (submitting) return
    const trimmedUsername = username.trim()
    if (trimmedUsername === '' || password === '') {
      setError(MESSAGES.auth.invalidInput)
      return
    }
    setError(null)
    setSubmitting(true)
    try {
      await signIn(trimmedUsername, password)
      navigate(next, { replace: true })
    } catch (loginFailure) {
      setError(loginErrorText(loginFailure))
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <main className="kb-login-page">
      <div className="kb-login-aurora" aria-hidden="true" />
      <span className="kb-login-ring kb-login-ring-a" aria-hidden="true" />
      <span className="kb-login-ring kb-login-ring-b" aria-hidden="true" />
      <div className="kb-login-theme">
        <ThemeSwitch compact />
      </div>
      <section className="kb-login-card" aria-labelledby="kb-login-title">
        <span className="kb-login-card-accent" aria-hidden="true" />
        <header className="kb-login-brand">
          <span className="kb-login-mark" aria-hidden="true">
            {MESSAGES.appBrandGlyph}
          </span>
          <div className="kb-login-brand-text">
            <p className="kb-login-brand-name">{MESSAGES.appTitle}</p>
            <p className="kb-login-brand-sub">{MESSAGES.auth.subtitle}</p>
          </div>
        </header>
        <h1 id="kb-login-title" className="kb-login-heading">
          {MESSAGES.auth.welcome}
        </h1>
        <p className="kb-login-desc">{MESSAGES.auth.pageDesc}</p>
        {logoutWarning !== null && (
          <div className="kb-login-error kb-login-warning" role="alert">
            <span>{logoutWarning}</span>
            <Button size="small" onClick={() => void signOut()}>
              {MESSAGES.auth.retryLogout}
            </Button>
          </div>
        )}
        {error !== null && (
          <div className="kb-login-error" id="kb-login-error" role="alert">
            {error}
          </div>
        )}
        <form className="kb-login-form" onSubmit={(event) => void handleSubmit(event)} noValidate>
          <label className="kb-login-field" htmlFor="kb-login-username">
            <span className="kb-login-label">{MESSAGES.auth.username}</span>
            <Input
              id="kb-login-username"
              size="large"
              prefix={<UserOutlined aria-hidden="true" />}
              placeholder={MESSAGES.auth.usernamePlaceholder}
              autoComplete="username"
              autoCapitalize="none"
              spellCheck={false}
              autoFocus
              value={username}
              disabled={submitting}
              aria-invalid={error !== null}
              aria-describedby={error !== null ? 'kb-login-error' : undefined}
              onChange={(event) => setUsername(event.target.value)}
            />
          </label>
          <label className="kb-login-field" htmlFor="kb-login-password">
            <span className="kb-login-label">{MESSAGES.auth.password}</span>
            <Input.Password
              id="kb-login-password"
              size="large"
              prefix={<LockOutlined aria-hidden="true" />}
              placeholder={MESSAGES.auth.passwordPlaceholder}
              autoComplete="current-password"
              value={password}
              disabled={submitting}
              aria-invalid={error !== null}
              aria-describedby={error !== null ? 'kb-login-error' : undefined}
              onChange={(event) => setPassword(event.target.value)}
            />
          </label>
          <Button
            type="primary"
            size="large"
            htmlType="submit"
            className="kb-login-submit"
            loading={submitting}
            icon={submitting ? undefined : <LoginOutlined aria-hidden="true" />}
          >
            {submitting ? MESSAGES.auth.submitting : MESSAGES.auth.submit}
          </Button>
        </form>
        <footer className="kb-login-foot">
          <SafetyCertificateOutlined aria-hidden="true" />
          <span>{MESSAGES.auth.securityNote}</span>
        </footer>
      </section>
    </main>
  )
}
