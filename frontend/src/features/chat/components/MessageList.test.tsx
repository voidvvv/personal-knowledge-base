import { describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import { renderWithProviders } from '@/test/utils'
import { MESSAGES } from '@/i18n/zh-CN'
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
      timeFilter: null,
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

describe('MessageList M5B 流萤结构（16.13.6）', () => {
  const baseMessage = {
    id: 'm1',
    role: 'ASSISTANT' as const,
    content: '根据记录：离线在第 51 周发布[1]，随后调整[2]。',
    status: 'COMPLETE' as const,
    errorMessage: null,
    usage: null,
    citations: [],
      timeFilter: null,
  }

  it('markdownList_rendersListItemWithCitationMark', () => {
    renderWithProviders(
      <MessageList
        messages={[{ ...baseMessage, content: '- 第一项[1]\n- 第二项' }]}
        onRetry={() => {}}
      />,
    )
    expect(screen.getByText('第一项')).toBeInTheDocument()
    expect(screen.getByText('1')).toHaveClass('kb-cite-mark')
  })

  it('userBubble_usesFireflyGradientBubble', () => {
    renderWithProviders(
      <MessageList
        messages={[
          { id: 'u1', role: 'USER', content: '离线模式哪一周发布？', status: 'COMPLETE', errorMessage: null, usage: null, citations: [], timeFilter: null },
          baseMessage,
        ]}
        onRetry={() => {}}
      />,
    )
    const bubble = screen.getByText('离线模式哪一周发布？')
    expect(bubble).toHaveClass('kb-msg-user-bubble')
    expect(bubble.closest('.kb-msg-user')).not.toBeNull()
  })

  it('citationMarks_renderAsSoftPills', () => {
    renderWithProviders(<MessageList messages={[baseMessage]} onRetry={() => {}} />)
    const marks = document.querySelectorAll('.kb-cite-mark')
    expect(marks.length).toBeGreaterThanOrEqual(2)
    expect(marks[0].textContent).toBe('1')
    expect(screen.getByTestId('assistant-content').textContent).toContain('第 51 周发布')
  })

  it('assistantHasNoBubbleBackground', () => {
    renderWithProviders(<MessageList messages={[baseMessage]} onRetry={() => {}} />)
    const content = screen.getByTestId('assistant-content')
    // 助手回答不加气泡：内容直接排在卡片上（无 antd Bubble 包裹）
    expect(content.closest('.ant-x-bubble')).toBeNull()
    expect(content.closest('.kb-msg-assistant')).not.toBeNull()
  })
})

/** M5B 评审裁决 2：助手回答上方补头像+名称行（品牌标样式头像 + 知识库助手 · 检索了 N 个知识库）。 */
describe('MessageList 助手头像名称行（裁决 2）', () => {
  const baseMessage = {
    id: 'm1',
    role: 'ASSISTANT' as const,
    content: '根据记录：离线在第 51 周发布[1]。',
    status: 'COMPLETE' as const,
    errorMessage: null,
    usage: null,
    citations: [],
      timeFilter: null,
  }

  it('assistantHeadRow_brandAvatarAndNameScopeLine', () => {
    renderWithProviders(<MessageList messages={[baseMessage]} onRetry={() => {}} selectedCount={3} />)
    const head = document.querySelector('.kb-msg-assistant-head')
    expect(head).not.toBeNull()
    expect(head?.querySelector('.kb-msg-avatar')?.textContent).toBe(MESSAGES.appBrandGlyph)
    expect(head?.textContent).toContain(MESSAGES.chat.assistantName)
    expect(head?.textContent).toContain(MESSAGES.chat.assistantScope.replace('{n}', '3'))
  })

  it('assistantHeadRow_showsRealtimeSelectedCount', () => {
    renderWithProviders(<MessageList messages={[baseMessage]} onRetry={() => {}} selectedCount={1} />)
    const head = document.querySelector('.kb-msg-assistant-head')
    expect(head?.querySelector('.kb-msg-avatar')).not.toBeNull()
    expect(head?.textContent).toContain('检索了 1 个知识库')
  })
})
