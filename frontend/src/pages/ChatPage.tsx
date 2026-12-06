import { Alert, App, Button, Typography } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { CategorySelect } from '@/features/category/components/CategorySelect'
import { useChatStore } from '@/features/chat/chatStore'
import { useChatSession } from '@/features/chat/hooks'
import { MessageList } from '@/features/chat/components/MessageList'
import { ChatInput } from '@/features/chat/components/ChatInput'
import { useUiStore } from '@/stores/uiStore'

/**
 * 9.3/16.11 知识库测试页：左栏知识库多选器（文档/切片统计、上限 10、全选）、
 * 消息流、输入区。会话只在当前窗口存在（FR-E6）：刷新回引导态；
 * 增删任何一个库都确认「将开启新会话」（FR-E1）。
 */
export default function ChatPage() {
  const { modal } = App.useApp()
  const selectedCategoryIds = useUiStore((s) => s.selectedCategoryIds)
  const setSelectedCategories = useUiStore((s) => s.setSelectedCategories)
  const chat = useChatStore()
  const { send, stop, clearSession } = useChatSession(selectedCategoryIds)
  const hasSelection = selectedCategoryIds.length > 0

  const handleCategoriesChange = (value: string[]) => {
    if (chat.sessionId !== null || chat.messages.length > 0) {
      modal.confirm({
        title: MESSAGES.chat.switchConfirm,
        onOk: async () => {
          await clearSession()
          setSelectedCategories(value)
        },
      })
      return
    }
    setSelectedCategories(value)
  }

  return (
    <div className='flex h-full gap-4'>
      <aside className='w-64 shrink-0'>
        <Typography.Title level={5}>{MESSAGES.pages.chat}</Typography.Title>
        <CategorySelect
          value={selectedCategoryIds}
          onChange={(value) => handleCategoriesChange(value)}
        />
      </aside>
      <section className='flex min-w-0 flex-1 flex-col gap-3'>
        <div className='flex items-center justify-between'>
          <Typography.Text type='secondary'>
            {hasSelection ? '' : MESSAGES.chat.inputDisabled}
          </Typography.Text>
          <Button
            size='small'
            onClick={() => {
              void clearSession()
            }}
            data-testid='clear-session-button'
          >
            {MESSAGES.chat.clearSession}
          </Button>
        </div>
        {chat.messages.length === 0 && (
          <Alert
            type='info'
            showIcon
            data-testid='chat-guide'
            title={hasSelection
              ? MESSAGES.chat.selectedGuide.replace('{n}', String(selectedCategoryIds.length))
              : MESSAGES.chat.selectGuide}
          />
        )}
        <MessageList messages={chat.messages} onRetry={send} />
        <ChatInput
          disabled={!hasSelection}
          isStreaming={chat.isStreaming}
          onSend={send}
          onStop={stop}
        />
      </section>
    </div>
  )
}
