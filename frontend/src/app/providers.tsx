import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { App as AntdApp, ConfigProvider } from 'antd'
import zhCN from 'antd/locale/zh_CN'
import { useMemo } from 'react'
import { AuthProvider } from '@/features/auth/AuthProvider'
import { buildAntdTheme } from './theme'
import { useThemeSync } from './useThemeSync'

/**
 * 全局 Provider：TanStack Query、antd ConfigProvider（主题 + 中文文案）。
 * 主题（16.13）：useThemeSync 解析生效主题，ConfigProvider 按 props 切换
 * 算法与令牌——切换只更新 props，不卸载重挂载、不刷新页面。
 */
export function AppProviders({ children }: { children: React.ReactNode }) {
  const queryClient = useMemo(() => {
    const client = new QueryClient({
      defaultOptions: {
        queries: { retry: 1, refetchOnWindowFocus: false, staleTime: 15000 },
      },
    })
    return client
  }, [])
  const { resolvedTheme } = useThemeSync()
  return (
    <QueryClientProvider client={queryClient}>
      <ConfigProvider locale={zhCN} theme={buildAntdTheme(resolvedTheme)}>
        <AntdApp>
          <AuthProvider queryClient={queryClient}>{children}</AuthProvider>
        </AntdApp>
      </ConfigProvider>
    </QueryClientProvider>
  )
}
