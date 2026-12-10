import { App, Alert, Button, Card, Typography } from 'antd'
import { useMemo } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'
import { CategorySelect } from '@/features/category/components/CategorySelect'
import { useChatStore } from '@/features/chat/chatStore'
import { useChatSession } from '@/features/chat/hooks'
import { MessageList } from '@/features/chat/components/MessageList'
import { ChatInput } from '@/features/chat/components/ChatInput'
import { useUiStore } from '@/stores/uiStore'
import { useChatAutoScroll } from '@/shared/hooks/useChatAutoScroll'
import { useCategories } from '@/features/category/hooks'

/** 左栏统计行：已选 N 个知识库 · N 份文档 · N 条备忘 · N 切片（16.11 多选语义的只读展示；D33 口径）。 */
function useSelectedStats(selectedIds: readonly string[]) {
  const data = useCategories({ page: 1, limit: 100 }).data
  return useMemo(() => {
    const selected = (data?.items ?? []).filter((category) => selectedIds.includes(category.id))
    const docs = selected.reduce((sum, c) => sum + c.documentCount, 0)
    const memos = selected.reduce((sum, c) => sum + c.memoCount, 0)
    const chunks = selected.reduce((sum, c) => sum + c.chunkCount, 0)
    return MESSAGES.chat.selectedStats
      .replace('{n}', String(selected.length))
      .replace('{docs}', String(docs))
      .replace('{memos}', String(memos))
      .replace('{chunks}', String(chunks))
  }, [data, selectedIds])
}

/**
 * 9.3/16.11 知识库测试页（16.13.6 测试页布局）：左栏知识库多选卡（统计行）、
 * 右侧对话卡（消息流内部滚动 + 底部胶囊输入条）。会话只在当前窗口存在（FR-E6）；
 * 增删任何一个库都确认「将开启新会话」（FR-E1）。
 */
export default function ChatPage() {
  const { modal } = App.useApp()
  const selectedCategoryIds = useUiStore((s) => s.selectedCategoryIds)
  const setSelectedCategories = useUiStore((s) => s.setSelectedCategories)
  const chat = useChatStore()
  const { send, stop, clearSession } = useChatSession(selectedCategoryIds)
  const hasSelection = selectedCategoryIds.length > 0
  const statsText = useSelectedStats(selectedCategoryIds)
  const scrollKey = useMemo(
    () => `${chat.messages.length}-${chat.messages[chat.messages.length - 1]?.content.length ?? 0}`,
    [chat.messages],
  )
  const { containerRef } = useChatAutoScroll(scrollKey)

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
    <div className="kb-chat-layout">
      <aside className="kb-chat-side">
        <Card className="kb-chat-side-card" styles={{ body: { padding: 16, height: '100%', display: 'flex', flexDirection: 'column', gap: 10 } }}>
          <Typography.Text className="kb-chat-side-title">{MESSAGES.chat.sideTitle}</Typography.Text>
          <CategorySelect
            value={selectedCategoryIds}
            onChange={(value) => handleCategoriesChange(value)}
          />
          <div className="kb-chat-side-stats">{statsText}</div>
          <div className="kb-chat-side-spacer" />
          <Button
            size="small"
            className="kb-chat-side-clear"
            onClick={() => {
              void clearSession()
            }}
            data-testid="clear-session-button"
          >
            {MESSAGES.chat.clearSession}
          </Button>
        </Card>
      </aside>
      <section className="kb-chat-main">
        <div className="kb-chat-scroll" ref={containerRef}>
          {chat.messages.length === 0 && (
            <Alert
              type="info"
              showIcon
              data-testid="chat-guide"
              title={hasSelection
                ? MESSAGES.chat.selectedGuide.replace('{n}', String(selectedCategoryIds.length))
                : MESSAGES.chat.selectGuide}
            />
          )}
          <MessageList messages={chat.messages} onRetry={send} selectedCount={selectedCategoryIds.length} />
        </div>
        <div className="kb-chat-input-zone">
          <ChatInput
            disabled={!hasSelection}
            isStreaming={chat.isStreaming}
            onSend={send}
            onStop={stop}
          />
          <div className="kb-chat-input-hint">
            {MESSAGES.chat.inputHint.replace('{n}', String(selectedCategoryIds.length))}
          </div>
        </div>
      </section>
    </div>
  )
}
