import { lazy, Suspense } from 'react'
import { createBrowserRouter } from 'react-router'
import { RequireAuth } from './features/auth/RequireAuth'
import { AppLayout } from './app/layout/AppLayout'
import NotFoundPage from './pages/NotFoundPage'

const OverviewPage = lazy(() => import('./pages/OverviewPage'))
const KbPage = lazy(() => import('./pages/KbPage'))
const DocumentsPage = lazy(() => import('./pages/DocumentsPage'))
const MemosPage = lazy(() => import('./pages/MemosPage'))
const MemoDetailPage = lazy(() => import('./pages/MemoDetailPage'))
const ChatPage = lazy(() => import('./pages/ChatPage'))
const McpPage = lazy(() => import('./pages/McpPage'))
const WikiPage = lazy(() => import('./pages/WikiPage'))
const LoginPage = lazy(() => import('./pages/LoginPage'))
const StylesPage = lazy(() => import('./pages/dev/StylesPage'))

function LazyPage({ children }: { children: React.ReactNode }) {
  return <Suspense fallback={null}>{children}</Suspense>
}

/**
 * 路由骨架（9.2 v1.1 + 16.12）：五个一级页面 + 404；样式对照页仅开发环境注册。
 * 登录页在受保护布局之外；其余页面统一经 RequireAuth 校验同域会话。
 */
export const router = createBrowserRouter([
  {
    path: '/login',
    element: (
      <LazyPage>
        <LoginPage />
      </LazyPage>
    ),
  },
  {
    path: '/',
    element: (
      <RequireAuth>
        <AppLayout />
      </RequireAuth>
    ),
    children: [
      { index: true, element: <LazyPage><OverviewPage /></LazyPage> },
      { path: 'kb', element: <LazyPage><KbPage /></LazyPage> },
      { path: 'documents', element: <LazyPage><DocumentsPage /></LazyPage> },
      { path: 'memos', element: <LazyPage><MemosPage /></LazyPage> },
      { path: 'memos/:id', element: <LazyPage><MemoDetailPage /></LazyPage> },
      { path: 'chat', element: <LazyPage><ChatPage /></LazyPage> },
      { path: 'mcp', element: <LazyPage><McpPage /></LazyPage> },
      { path: 'wiki', element: <LazyPage><WikiPage /></LazyPage> },
      ...(import.meta.env.DEV ? [{ path: 'dev/styles', element: <LazyPage><StylesPage /></LazyPage> }] : []),
      { path: '*', element: <NotFoundPage /> },
    ],
  },
])
