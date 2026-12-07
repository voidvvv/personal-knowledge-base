import { describe, expect, it } from 'vitest'
import { render } from '@testing-library/react'
import { PageHeader } from './PageHeader'

/**
 * 16.13.6 页头结构（评审 S3 + 裁决 2 页面说明行）：20px/700 标题、可选 13px 次要色
 * 说明行、可选右侧动作区。
 */
describe('PageHeader（S3 + 裁决 2）', () => {
  it('rendersTitleInH1AndDescriptionRow', () => {
    const { container } = render(<PageHeader title="知识库管理" description="按主题整理资料。" />)
    const title = container.querySelector('.kb-page-title')
    expect(title?.tagName).toBe('H1')
    expect(title?.textContent).toBe('知识库管理')
    expect(container.querySelector('.kb-page-desc')?.textContent).toBe('按主题整理资料。')
  })

  it('rendersExtraActions_whenProvided_andOmitsDescWhenAbsent', () => {
    const { container } = render(
      <PageHeader title="总览" extra={<button type="button">刷新</button>} />,
    )
    expect(container.querySelector('.kb-page-head-extra')?.textContent).toBe('刷新')
    expect(container.querySelector('.kb-page-desc')).toBeNull()
  })
})
