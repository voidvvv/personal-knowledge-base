import { Alert, App, Button, Typography } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { CategorySelect } from '@/features/category/components/CategorySelect'
import { useChatStore } from '@/features/chat/chatStore'
import { useChatSession } from '@/features/chat/hooks'
import { MessageList } from '@/features/chat/components/MessageList'
import { ChatInput } from '@/features/chat/components/ChatInput'
import { useUiStore } from '@/stores/uiStore'

/**
 * 9.3 知识库测试页：左栏知识库选择器（文档/切片统计）、消息流、输入区。
 * 会话只在当前窗口存在（FR-E6）：刷新回引导态；切换知识库需确认并清空会话。
 */
export default function ChatPage() {
  const { modal } = App.useApp()
  const selectedCategoryId = useUiStore((s) => s.selectedCategoryId)
  const setSelectedCategory = useUiStore((s) => s.setSelectedCategory)
  const chat = useChatStore()
  const { send, stop, clearSession } = useChatSession(selectedCategoryId)

  const handleCategoryChange = (value: string) => {
    if (chat.sessionId !== null || chat.messages.length > 0) {
      modal.confirm({
        title: MESSAGES.chat.switchConfirm,
        onOk: async () => {
          await clearSession()
          setSelectedCategory(value)
        },
      })
      return
    }
    setSelectedCategory(value)
  }

  return (
    <div className='flex h-full gap-4'>
      <aside className='w-64 shrink-0'>
        <Typography.Title level={5}>{MESSAGES.pages.chat}</Typography.Title>
        <CategorySelect
          value={selectedCategoryId ?? undefined}
          onChange={(value) => handleCategoryChange(value)}
        />
      </aside>
      <section className='flex min-w-0 flex-1 flex-col gap-3'>
        <div className='flex items-center justify-between'>
          <Typography.Text type='secondary'>{selectedCategoryId === null ? MESSAGES.chat.inputDisabled : ''}</Typography.Text>
          <Button
            size='small'
            onClick={() => {
              void clearSession()
            }}
            data-testid='clear-session-button'
          >
            {MESSAGES.chat.clearSession}
          </Button>
          <Alert type='info' style={{ display: 'none' }} />
        </div>
        {chat.messages.length === 0 && (
          <Alert
            type='info'
            showIcon
            data-testid='chat-guide'
            message={selectedCategoryId === null ? MESSAGES.chat.selectGuide : MESSAGES.chat.noDocsHint}
          />
        )}
        <MessageList messages={chat.messages} onRetry={send} />
        <ChatInput
          disabled={selectedCategoryId === null}
          isStreaming={chat.isStreaming}
          onSend={send}
          onStop={stop}
        />
      </section>
    </div>
  )
}
