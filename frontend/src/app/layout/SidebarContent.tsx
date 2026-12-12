import { useAuth } from '@/features/auth/AuthProvider'
import { Menu } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { APP_VERSION } from '@/app/version'
import { NAV_ITEMS } from './nav'

interface SidebarContentProps {
  /** 桌面折叠态：隐藏品牌文字、工作区标签与脚注（窄屏抽屉恒为展开内容）。 */
  readonly collapsed: boolean
  /** 导航项被点时回调（窄屏形态由外壳先收抽屉再跳页面）。 */
  readonly onSelect: (key: string) => void
  /** 当前页对应的导航 key（由路径推导，选中高亮 F2：抽屉与桌面同一逻辑）。 */
  readonly selectedKey: string
}

/**
 * 侧边栏内容（16.13.6/16.13.7）：品牌、工作区标签、六项导航菜单、版本脚注。
 * 桌面固定侧边栏与窄屏抽屉共用这一份内容，导航清单只有一处定义（nav.ts 的 NAV_ITEMS）。
 */
export function SidebarContent({ collapsed, onSelect, selectedKey }: SidebarContentProps) {
  const {mode,status}=useAuth()
  const items = NAV_ITEMS.map(({ key, label, icon }) => ({ key, label, icon }))
  return (
    <>
      <div className="kb-brand">
        <span className="kb-brand-mark" data-testid="kb-brand-mark" aria-hidden="true">
          {MESSAGES.appBrandGlyph}
        </span>
        {!collapsed && <span className="kb-brand-text">{MESSAGES.appTitle}</span>}
      </div>
      {!collapsed && <div className="kb-side-nav-label">{MESSAGES.layout.workspaceLabel}</div>}
      <Menu
        className="kb-side-nav"
        mode="vertical"
        items={items}
        selectedKeys={[selectedKey]}
        onClick={({ key }) => onSelect(key)}
      />
      {!collapsed && (
        <div className="kb-side-foot">{APP_VERSION} · {status==='authenticated'&&mode==='session'?'会话登录':MESSAGES.layout.sideFootNote}</div>
      )}
    </>
  )
}
