import { MemoryRouter } from 'react-router'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { APP_VERSION } from '@/app/version'
import { useUiStore } from '@/stores/uiStore'
import { AppLayout } from './AppLayout'

/** 布局骨架（16.13.6/16.13.7）：六项导航（docs/05 增加备忘）、品牌标、顶栏页名、折叠按钮；折叠状态走 uiStore。 */
describe('AppLayout', () => {
  const renderLayout = (initialEntry = '/') => {
    render(
      <MemoryRouter initialEntries={[initialEntry]}>
        <AppLayout />
      </MemoryRouter>,
    )
  }

  it('rendersNavigationAndCollapseButton', () => {
    renderLayout()
    for (const label of ['总览', '知识库', '文档管理', '备忘', '知识库测试', 'MCP 管理']) {
      expect(screen.getByRole('menuitem', { name: label })).toBeInTheDocument()
    }
    expect(screen.getByLabelText('折叠侧边栏')).toBeInTheDocument()
  })

  it('menuItems_renderSemanticIcons', () => {
    renderLayout()
    const menuItems = screen.getAllByRole('menuitem')
    expect(menuItems).toHaveLength(6)
    for (const item of menuItems) {
      // 16.13.7：沿用 @ant-design/icons 线性图标（aria-hidden，不影响可访问名）。
      expect(item.querySelector('.anticon')).not.toBeNull()
    }
  })

  it('brandMark_isGradientSquareGlyph_andExpandedText', () => {
    renderLayout()
    const mark = screen.getByTestId('kb-brand-mark')
    expect(mark).toHaveClass('kb-brand-mark')
    expect(mark).toHaveTextContent('知')
    expect(screen.getByText('个人知识库')).toBeInTheDocument()
  })

  it('collapsed_keepsMark_hidesBrandText', async () => {
    const user = userEvent.setup()
    renderLayout()
    await user.click(screen.getByLabelText('折叠侧边栏'))
    expect(screen.getByTestId('kb-brand-mark')).toBeInTheDocument()
    expect(screen.queryByText('个人知识库')).toBeNull()
    await user.click(screen.getByLabelText('折叠侧边栏'))
    expect(screen.getByText('个人知识库')).toBeInTheDocument()
  })

  it('topbarShowsCurrentPageTitle', () => {
    renderLayout('/documents')
    const banner = screen.getByRole('banner')
    expect(within(banner).getByText('文档管理')).toBeInTheDocument()
    expect(within(banner).queryByText('总览')).toBeNull()
  })

  /** 裁决 2：侧栏「工作区」分组标签（展开可见、折叠隐藏）。 */
  it('workspaceLabel_visibleExpanded_hiddenCollapsed', async () => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [] })
    const user = userEvent.setup()
    renderLayout()
    expect(screen.getByText('工作区')).toBeInTheDocument()
    await user.click(screen.getByLabelText('折叠侧边栏'))
    expect(screen.queryByText('工作区')).toBeNull()
  })

  /** 裁决 2：侧栏版本脚注=包信息版本 + 本地运行（不写死版本号；折叠隐藏）。 */
  it('sidebarFoot_showsPackageVersionAndLocalNote_hiddenCollapsed', async () => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [] })
    const user = userEvent.setup()
    renderLayout()
    const foot = document.querySelector('.kb-side-foot')
    expect(foot).not.toBeNull()
    expect(foot?.textContent).toContain(APP_VERSION)
    expect(foot?.textContent).toContain('本地运行')
    expect(foot?.textContent).not.toContain('数据保存在本机')
    await user.click(screen.getByLabelText('折叠侧边栏'))
    expect(document.querySelector('.kb-side-foot')).toBeNull()
  })
})
