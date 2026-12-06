import { describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import { renderWithProviders } from '@/test/utils'
import { MessageList } from './MessageList'

/**
 * F12 渲染安全（9.7）：模型输出里的原始 HTML 按文字显示、不解析为真实元素；
 * 链接补 rel 安全属性；deleted 文档的引用显示快照提示。
 */
describe('MessageList 渲染安全', () => {
  const assistant = (content: string, documentExists?: boolean) => [
    {
      id: 'm1',
      role: 'ASSISTANT' as const,
      content,
      status: 'COMPLETE' as const,
      errorMessage: null,
      usage: null,
      citations: [
        {
          rank: 1,
          chunkId: '3f2504e0-4f89-11d3-9a0c-0305e82c3301',
          documentId: '3f2504e0-4f89-11d3-9a0c-0305e82c3302',
          documentTitle: '入职指南',
          chunkIndex: 2,
          content: '切片正文',
          similarity: 0.82,
          documentExists,
        },
      ],
    },
  ]

  it('rawHtml_renderedAsText_notRealElements', () => {
    renderWithProviders(<MessageList messages={assistant('<img src=x onerror=alert(1)>：开场<div>块</div>')} onRetry={() => {}} />)
    const body = screen.getByTestId('assistant-content')
    const markdown = body.querySelector('.x-markdown')
    if (!markdown) {
      throw new Error('.x-markdown 容器未找到，无法断言渲染安全行为')
    }
    expect(markdown.querySelector('img')).toBeNull()
    expect(markdown.querySelector('div')).toBeNull()
    expect(markdown.textContent).toContain('<img src=x onerror=alert(1)>')
  })

  it('scriptTag_neverExecutes_orRendersAsElement', () => {
    renderWithProviders(<MessageList messages={assistant('<script>alert(1)</script>')} onRetry={() => {}} />)
    const body = screen.getByTestId('assistant-content')
    expect(body.querySelector('script')).toBeNull()
  })
})
