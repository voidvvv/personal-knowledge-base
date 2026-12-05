import { MemoryRouter } from 'react-router'
import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { AppLayout } from './AppLayout'

/** 布局骨架：四项导航文本与折叠按钮可见。 */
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
    expect(screen.getByLabelText('折叠侧边栏')).toBeInTheDocument()
  })
})
