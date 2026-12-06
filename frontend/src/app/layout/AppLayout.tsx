import { MenuFoldOutlined, MenuUnfoldOutlined } from '@ant-design/icons'
import { Button, Layout, Menu } from 'antd'
import { Outlet, useLocation, useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { useUiStore } from '@/stores/uiStore'
import { ThemeSwitch } from './ThemeSwitch'

const { Header, Sider, Content } = Layout

/**
 * 全局布局（9.2 v1.1）：左侧固定导航（可折叠），顶部栏，内容区最大 1280px 居中。
 * 折叠状态收敛到 uiStore（9.4 界面状态放 Zustand）。
 * 主题三态切换在顶栏右侧（16.13 / 效果图 topbar）。
 */
export function AppLayout() {
  const isCollapsed = useUiStore((state) => state.isSidebarCollapsed)
  const toggleSidebar = useUiStore((state) => state.toggleSidebar)
  const navigate = useNavigate()
  const { pathname } = useLocation()

  const items = [
    { key: '/', label: MESSAGES.nav.overview },
    { key: '/kb', label: MESSAGES.nav.kb },
    { key: '/documents', label: MESSAGES.nav.documents },
    { key: '/chat', label: MESSAGES.nav.chat },
    { key: '/mcp', label: MESSAGES.nav.mcp },
  ]

  const selectedKey = items.find((item) => pathname.startsWith(item.key) && item.key !== '/')
    ?.key ?? '/'
  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider
        width={240}
        collapsedWidth={64}
        collapsed={isCollapsed}
        style={{ background: 'var(--kb-color-sidebar)' }}
      >
        <div className="flex h-16 items-center justify-center font-semibold">
          {isCollapsed ? MESSAGES.appTitleCollapsed : MESSAGES.appTitle}
        </div>
        <Menu
          mode="vertical"
          selectedKeys={[selectedKey]}
          items={items}
          onClick={({ key }) => navigate(key)}
        />
      </Sider>
      <Layout>
        <Header
          style={{
            background: 'var(--kb-color-sidebar)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
          }}
        >
          <Button
            type="text"
            aria-label={MESSAGES.layout.toggleSidebar}
            icon={isCollapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
            onClick={() => toggleSidebar()}
          />
          <ThemeSwitch />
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
