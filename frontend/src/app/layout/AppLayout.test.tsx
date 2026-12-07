import { MemoryRouter } from 'react-router'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { AppLayout } from './AppLayout'

/** 布局骨架（16.13.6/16.13.7）：五项导航、品牌标、顶栏页名、折叠按钮；折叠状态走 uiStore。 */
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
    for (const label of ['总览', '知识库', '文档管理', '知识库测试', 'MCP 管理']) {
      expect(screen.getByRole('menuitem', { name: label })).toBeInTheDocument()
    }
    expect(screen.getByLabelText('折叠侧边栏')).toBeInTheDocument()
  })

  it('menuItems_renderSemanticIcons', () => {
    renderLayout()
    const menuItems = screen.getAllByRole('menuitem')
    expect(menuItems).toHaveLength(5)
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
})
