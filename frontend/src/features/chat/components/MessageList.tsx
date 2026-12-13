import { XMarkdown } from '@ant-design/x-markdown'
import type { ComponentProps } from '@ant-design/x-markdown'
import { Alert, Button, Typography } from 'antd'
import { Children, cloneElement, isValidElement } from 'react'
import type { ReactNode } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'
import { CitationPanel } from './CitationPanel'
import { WikiCaptureAction } from '@/features/wiki/WikiCaptureAction'
import type { ChatMessageView } from '../chatStore'

/**
 * 16.13.6 消息流：用户气泡（渐变底白字 16/16/4/16、右对齐、最大宽 640、发光阴影）；
 * 助手回答不加气泡直接排在卡片上，引用角标 [n] 渲染成主色浅底小圆角标。
 */

function renderMarkedText(text: string): ReactNode[] {
  const parts = text.split(/\[(\d+)\]/)
  if (parts.length === 1) {
    return [text]
  }
  return parts.map((part, index) => {
    if (index % 2 === 1) {
      return (
        <span key={`cite-${index}-${part}`} className="kb-cite-mark" data-cite-mark={part}>
          {part}
        </span>
      )
    }
    return part
  })
}

/** 递归遍历渲染树，把文本节点里的 [n] 换成角标（不改动非文本子树）。 */
function withCitationMarks(children: ReactNode): ReactNode {
  return Children.map(children, (child) => {
    if (typeof child === 'string') {
      return renderMarkedText(child)
    }
    if (isValidElement(child)) {
      const element = child as React.ReactElement<{ children?: ReactNode }>
      if (element.props.children !== undefined) {
        return cloneElement(element, undefined, withCitationMarks(element.props.children))
      }
    }
    return child
  })
}

type MarkdownPartProps = ComponentProps

/**
 * p / li 级自定义渲染：仅做角标替换，不改变内容含义。
 * XMarkdown 专有 props（domNode/streamStatus 等）不透传到 DOM；markdown 生成的
 * p/li 本身不带属性，样式经容器 .x-markdown 的默认样式生效。
 */
function CitedParagraph({ children }: MarkdownPartProps) {
  return <p>{withCitationMarks(children)}</p>
}

function CitedListItem({ children }: MarkdownPartProps) {
  return <li>{withCitationMarks(children)}</li>
}

export function MessageList({
  messages,
  onRetry,
  selectedCount = 0,
  wikiCategoryIds,
}: {
  messages: readonly ChatMessageView[]
  onRetry: (question: string) => void
  /** 当前会话选中的知识库数（助手名称行「检索了 N 个知识库」用，裁决 2）。 */
  selectedCount?: number
  wikiCategoryIds?: readonly string[]
}) {
  const lastUserQuestion = () => {
    const lastUser = [...messages].reverse().find((m) => m.role === 'USER')
    return lastUser?.content ?? ''
  }
  return (
    <div className="kb-msg-list">
      {messages.map((message) => {
        if (message.role === 'USER') {
          return (
            <div key={message.id} className="kb-msg-user">
              <div className="kb-msg-user-bubble">{message.content}</div>
            </div>
          )
        }
        return (
          <div key={message.id} className="kb-msg-assistant" data-testid="assistant-bubble">
            <div className="kb-msg-assistant-head">
              <span className="kb-msg-avatar" aria-hidden="true">{MESSAGES.appBrandGlyph}</span>
              <span className="kb-msg-assistant-name">
                {MESSAGES.chat.assistantName} · {MESSAGES.chat.assistantScope.replace('{n}', String(selectedCount))}
              </span>
            </div>
            <div className="kb-msg-assistant-body" data-testid="assistant-content">
              <XMarkdown
                content={message.content}
                escapeRawHtml
                openLinksInNewTab
                dompurifyConfig={{ ALLOWED_URI_REGEXP: /^(?:https?:)/i }}
                components={{ p: CitedParagraph, li: CitedListItem }}
              />
            </div>
            {message.status === 'STREAMING' && (
              <div className="kb-msg-streaming">
                <span className="kb-msg-streaming-dots" aria-hidden="true"><i /><i /><i /></span>
                <Typography.Text type="secondary">{MESSAGES.chat.streaming}</Typography.Text>
              </div>
            )}
            {message.status === 'ERROR' && (
              <Alert
                type="error"
                showIcon
                title={message.errorMessage ?? MESSAGES.chat.streamFailed}
                data-testid="error-alert"
              />
            )}
            {message.status === 'ERROR' && (
              <Button size="small" onClick={() => onRetry(lastUserQuestion())} data-testid="retry-button">
                {MESSAGES.chat.retry}
              </Button>
            )}
            <CitationPanel citations={message.citations} timeFilter={message.timeFilter} />
            {wikiCategoryIds && message.status === 'COMPLETE' && message.citations.some(item => item.sourceType !== 'MEMO') &&
              <WikiCaptureAction message={message} categoryIds={wikiCategoryIds} />}
          </div>
        )
      })}
    </div>
  )
}
