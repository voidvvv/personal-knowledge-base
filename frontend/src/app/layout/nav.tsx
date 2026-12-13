import { ApiOutlined, DatabaseOutlined, FolderOutlined, HomeOutlined, MessageOutlined, PushpinOutlined, ReadOutlined } from '@/shared/icons'
import type React from 'react'
import { MESSAGES } from '@/i18n/zh-CN'

/** 一级导航项（16.13.6 侧边栏行：菜单 5 项与 e2e 口径一致；v3 起六项，多的一项是备忘）。 */
interface NavItem {
  readonly key: string
  readonly label: string
  readonly icon: React.ReactNode
}

/** 导航清单：线性图标语义对应，aria-hidden 保持菜单项可访问名与既有 e2e 一致（16.13.7）。
 * v3（FR-K14）：导航从五项变六项，多的一项是「备忘」。 */
export const NAV_ITEMS: readonly NavItem[] = [
  { key: '/', label: MESSAGES.nav.overview, icon: <HomeOutlined aria-hidden="true" /> },
  { key: '/documents', label: MESSAGES.nav.documents, icon: <FolderOutlined aria-hidden="true" /> },
  { key: '/memos', label: MESSAGES.nav.memos, icon: <PushpinOutlined aria-hidden="true" /> },
  { key: '/chat', label: MESSAGES.nav.chat, icon: <MessageOutlined aria-hidden="true" /> },
  { key: '/kb', label: MESSAGES.nav.kb, icon: <DatabaseOutlined aria-hidden="true" /> },
  { key: '/mcp', label: MESSAGES.nav.mcp, icon: <ApiOutlined aria-hidden="true" /> },
  { key: '/wiki', label: '知识 Wiki', icon: <ReadOutlined aria-hidden="true" /> },
]

/** 由路径求顶栏页名（16.13 效果图 topbar：页名在折叠按钮右侧）。 */
export function resolvePageTitle(pathname: string): string {
  const match = NAV_ITEMS.find((item) => item.key !== '/' && pathname.startsWith(item.key))
  return match !== undefined ? match.label : MESSAGES.pages.overview
}
