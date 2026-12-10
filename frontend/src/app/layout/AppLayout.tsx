import { ApiOutlined, DatabaseOutlined, FolderOutlined, HomeOutlined, MessageOutlined, MenuFoldOutlined, MenuUnfoldOutlined, PushpinOutlined } from '@ant-design/icons'
import { Button, Layout, Menu } from 'antd'
import { Outlet, useLocation, useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { APP_VERSION } from '@/app/version'
import { useUiStore } from '@/stores/uiStore'
import { ThemeSwitch } from './ThemeSwitch'

const { Header, Sider, Content } = Layout

/** 一级导航项（16.13.6 侧边栏行：菜单 5 项与 e2e 口径一致）。 */
interface NavItem {
  readonly key: string
  readonly label: string
  readonly icon: React.ReactNode
}

/** 导航清单：线性图标语义对应，aria-hidden 保持菜单项可访问名与既有 e2e 一致（16.13.7）。 */
const NAV_ITEMS: readonly NavItem[] = [
  { key: '/', label: MESSAGES.nav.overview, icon: <HomeOutlined aria-hidden="true" /> },
  { key: '/kb', label: MESSAGES.nav.kb, icon: <DatabaseOutlined aria-hidden="true" /> },
  { key: '/documents', label: MESSAGES.nav.documents, icon: <FolderOutlined aria-hidden="true" /> },
  { key: '/memos', label: MESSAGES.nav.memos, icon: <PushpinOutlined aria-hidden="true" /> },
  { key: '/chat', label: MESSAGES.nav.chat, icon: <MessageOutlined aria-hidden="true" /> },
  { key: '/mcp', label: MESSAGES.nav.mcp, icon: <ApiOutlined aria-hidden="true" /> },
]

/** 由路径求顶栏页名（16.13 效果图 topbar：页名在折叠按钮右侧）。 */
function resolvePageTitle(pathname: string): string {
  const match = NAV_ITEMS.find((item) => item.key !== '/' && pathname.startsWith(item.key))
  return match !== undefined ? match.label : MESSAGES.pages.overview
}

/**
 * 全局布局（9.2 v1.1 + 16.13.6/16.13.7）：左侧固定导航（可折叠），顶部栏带页名，
 * 内容区最大 1280px 居中。品牌标为渐变方块+「知」字（16.13.7，自定义 CSS 不做图片）。
 * 主题三态切换在顶栏右侧；折叠状态收敛到 uiStore（9.4）。
 */
export function AppLayout() {
  const isCollapsed = useUiStore((state) => state.isSidebarCollapsed)
  const toggleSidebar = useUiStore((state) => state.toggleSidebar)
  const navigate = useNavigate()
  const { pathname } = useLocation()

  const items = NAV_ITEMS.map(({ key, label, icon }) => ({ key, label, icon }))
  const selectedKey = items.find((item) => pathname.startsWith(item.key) && item.key !== '/')
    ?.key ?? '/'
  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider
        width={236}
        collapsedWidth={64}
        collapsed={isCollapsed}
        style={{ background: 'var(--kb-color-sidebar)' }}
      >
        <div className="kb-brand">
          <span className="kb-brand-mark" data-testid="kb-brand-mark" aria-hidden="true">
            {MESSAGES.appBrandGlyph}
          </span>
          {!isCollapsed && <span className="kb-brand-text">{MESSAGES.appTitle}</span>}
        </div>
        {!isCollapsed && <div className="kb-side-nav-label">{MESSAGES.layout.workspaceLabel}</div>}
        <Menu
          className="kb-side-nav"
          mode="vertical"
          selectedKeys={[selectedKey]}
          items={items}
          onClick={({ key }) => navigate(key)}
        />
        {!isCollapsed && (
          <div className="kb-side-foot">{APP_VERSION} · {MESSAGES.layout.sideFootNote}</div>
        )}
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
