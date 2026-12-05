import { Bubble } from '@ant-design/x'
import { XMarkdown } from '@ant-design/x-markdown'
import { Alert, Typography } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { CitationPanel } from './CitationPanel'
import type { ChatMessageView } from '../chatStore'

/**
 * 9.3 消息流：用户/助手气泡、流式 Markdown 渲染、错误与重试、引用折叠区。
 */
export function MessageList({
  messages,
  onRetry,
}: {
  messages: readonly ChatMessageView[]
  onRetry: (question: string) => void
}) {
  const lastUserQuestion = () => {
    const lastUser = [...messages].reverse().find((m) => m.role === "USER")
    return lastUser?.content ?? ""
  }
  return (
    <div className="flex flex-col gap-3">
      {messages.map((message) => {
        if (message.role === 'USER') {
          return (
            <div key={message.id} className='flex justify-end'>
              <Bubble placement='end' content={message.content} />
            </div>
          )
        }
        return (
          <div key={message.id} className='flex flex-col gap-1' data-testid='assistant-bubble'>
            <Bubble placement='start' variant='filled' content={
              <div data-testid='assistant-content'>
                <XMarkdown
                  content={message.content}
                  escapeRawHtml
                  openLinksInNewTab
                  dompurifyConfig={{ ALLOWED_URI_REGEXP: /^(?:https?:)/i }}
                />
              </div>
            } />
            {message.status === 'ERROR' && (
              <Alert
                type='error'
                showIcon
                message={message.errorMessage ?? MESSAGES.chat.streamFailed}
                data-testid='error-alert'
              />
            )}
            {message.status === 'ERROR' && (
              <button type='button' onClick={() => onRetry(lastUserQuestion())} data-testid='retry-button'>
                {MESSAGES.chat.retry}
              </button>
            )}
            {message.status === 'STREAMING' && (
              <Typography.Text type='secondary'>{MESSAGES.chat.streaming}</Typography.Text>
            )}
            <CitationPanel citations={message.citations} />
          </div>
        )
      })}
    </div>
  )
}
