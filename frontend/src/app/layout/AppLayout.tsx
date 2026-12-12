import { LogoutOutlined, MenuFoldOutlined, MenuUnfoldOutlined, MenuOutlined } from '@ant-design/icons'
import { Button, Drawer, Layout } from 'antd'
import { useState } from 'react'
import { Outlet, useLocation, useNavigate } from 'react-router'
import { useAuth } from '@/features/auth/AuthProvider'
import { MESSAGES } from '@/i18n/zh-CN'
import { useUiStore } from '@/stores/uiStore'
import { ThemeSwitch } from './ThemeSwitch'
import { SidebarContent } from './SidebarContent'
import { NAV_ITEMS, resolvePageTitle } from './nav'
import { useNarrowScreen } from './useNarrowScreen'

const { Header, Sider, Content } = Layout

/**
 * 全局布局（9.2 v1.1 + 16.13.6/16.13.7；D73/19.4 窄屏分支）。
 * 桌面形态：左侧固定导航（可折叠），顶栏带页名，内容区最大 1280px 居中——与窄屏改造前一致。
 * 窄屏形态（窗口窄于 shell.ts 的唯一断点常量）：固定侧边栏换成左侧抽屉，顶栏左端汉堡按钮开合；
 * 内容区限宽放开为 100% 减边距（padding 16）。管理页不适配，能打开即可。
 * 抽屉里是桌面侧边栏的同一份内容（SidebarContent，六项菜单单处定义在 nav.ts）。
 * 顶栏、主题切换、品牌标照旧（19.4「顶栏、主题切换、品牌标不动」）。
 */
export function AppLayout() {
  const isCollapsed = useUiStore((state) => state.isSidebarCollapsed)
  const toggleSidebar = useUiStore((state) => state.toggleSidebar)
  const navigate = useNavigate()
  const { pathname } = useLocation()
  const isNarrow = useNarrowScreen()
  const [isDrawerOpen, setIsDrawerOpen] = useState(false)
  const { status, mode, signOut } = useAuth()
  const canSignOut = status === 'authenticated' && mode !== 'local'

  /** 退出登录：服务端清 HttpOnly Cookie，前端清缓存/本地数据后由 RequireAuth 回登录页。 */
  const handleSignOut = (): void => {
    void signOut()
  }

  /** 当前页对应的导航 key（推导逻辑照改造前 AppLayout 一字不改；选中高亮 F2）。 */
  const selectedKey = NAV_ITEMS.find((item) => item.key !== '/' && pathname.startsWith(item.key))
    ?.key ?? '/'

  /** 导航项被点：窄屏先收抽屉再切页面（19.4），桌面直接切。 */
  const handleNavSelect = (key: string): void => {
    if (isNarrow) {
      setIsDrawerOpen(false)
    }
    navigate(key)
  }

  if (isNarrow) {
    return (
      <Layout style={{ minHeight: '100vh' }}>
        <Header className="kb-topbar kb-topbar-narrow">
          <Button
            type="text"
            className="kb-touch-target"
            aria-label={MESSAGES.layout.openNavigation}
            icon={<MenuOutlined />}
            onClick={() => setIsDrawerOpen(true)}
          />
          <span className="kb-topbar-title">{resolvePageTitle(pathname)}</span>
          <div className="kb-topbar-spacer" />
          <ThemeSwitch compact />
          {canSignOut && (
            <Button
              type="text"
              className="kb-touch-target"
              aria-label={MESSAGES.auth.logout}
              icon={<LogoutOutlined />}
              onClick={handleSignOut}
            />
          )}
        </Header>
        <Content style={{ padding: 16 }}>
          <div style={{ maxWidth: '100%' }}>
            <Outlet />
          </div>
        </Content>
        <Drawer
          rootClassName="kb-nav-drawer"
          placement="left"
          size={280}
          open={isDrawerOpen}
          onClose={() => setIsDrawerOpen(false)}
          styles={{ body: { padding: 0 } }}
          aria-label={MESSAGES.layout.navigation}
        >
          <SidebarContent collapsed={false} onSelect={handleNavSelect} selectedKey={selectedKey} />
        </Drawer>
      </Layout>
    )
  }

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider
        width={236}
        collapsedWidth={64}
        collapsed={isCollapsed}
        style={{ background: 'var(--kb-color-sidebar)' }}
      >
        <SidebarContent collapsed={isCollapsed} onSelect={handleNavSelect} selectedKey={selectedKey} />
      </Sider>
      <Layout>
        <Header className="kb-topbar">
          <Button
            type="text"
            aria-label={MESSAGES.layout.toggleSidebar}
            icon={isCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
            onClick={() => toggleSidebar()}
          />
          <span className="kb-topbar-title">{resolvePageTitle(pathname)}</span>
          <div className="kb-topbar-spacer" />
          <ThemeSwitch />
          {canSignOut && (
            <Button
              type="text"
              aria-label={MESSAGES.auth.logout}
              icon={<LogoutOutlined />}
              onClick={handleSignOut}
            >
              {MESSAGES.auth.logout}
            </Button>
          )}
        </Header>
        <Content style={{ padding: 24 }}>
          <div style={{ maxWidth: 1280, margin: '0 auto' }}>
            <Outlet />
          </div>
        </Content>
      </Layout>
    </Layout>
  )
}
