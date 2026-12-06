import { MemoryRouter } from 'react-router'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'
import { AppLayout } from './AppLayout'

/** 布局骨架：五项导航文本与折叠按钮可见；折叠状态走 uiStore。 */
describe('AppLayout', () => {
  it('rendersNavigationAndCollapseButton', () => {
    render(
      <MemoryRouter>
        <AppLayout />
      </MemoryRouter>,
    )
    expect(screen.getByText('总览')).toBeInTheDocument()
    expect(screen.getByText('知识库')).toBeInTheDocument()
    expect(screen.getByText('文档管理')).toBeInTheDocument()
    expect(screen.getByText('知识库测试')).toBeInTheDocument()
    expect(screen.getByText('MCP 管理')).toBeInTheDocument()
    expect(screen.getByLabelText('折叠侧边栏')).toBeInTheDocument()
  })

  it('toggleButton_switchesCollapsedState', async () => {
    const user = userEvent.setup()
    render(
      <MemoryRouter>
        <AppLayout />
      </MemoryRouter>,
    )
    const button = screen.getByLabelText('折叠侧边栏')
    await user.click(button)
    expect(screen.getByText('KB')).toBeInTheDocument()
    await user.click(button)
    expect(screen.getByText('个人知识库')).toBeInTheDocument()
  })
})
