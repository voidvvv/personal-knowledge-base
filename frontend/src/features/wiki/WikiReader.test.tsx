import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { documentHref, WikiMarkdown } from './WikiReader'

describe('Wiki 阅读', () => {
  it('将 Wiki 双链渲染成知识库内页面链接', async () => {
    render(<WikiMarkdown category="library" content="继续阅读 [[接入-指南|接入说明]]。" />)
    expect(await screen.findByRole('link', { name: '接入说明' })).toHaveAttribute(
      'href', '/wiki?category=library&slug=%E6%8E%A5%E5%85%A5-%E6%8C%87%E5%8D%97',
    )
  })

  it('原文链接带文档编号、分块编号和分页定位', () => {
    expect(documentHref('doc', 'chunk', 151)).toBe('/documents?documentId=doc&chunkId=chunk&chunkIndex=151')
  })
})
