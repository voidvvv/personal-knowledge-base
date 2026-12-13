import { App, Alert, Button, Card, Typography } from 'antd'
import { DatabaseOutlined } from '@/shared/icons'
import { useMemo, useState } from 'react'
import type { CSSProperties } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'
import { CategorySelect } from '@/features/category/components/CategorySelect'
import { useChatStore } from '@/features/chat/chatStore'
import { useChatSession } from '@/features/chat/hooks'
import { MessageList } from '@/features/chat/components/MessageList'
import { ChatInput } from '@/features/chat/components/ChatInput'
import { MobileCategoryDrawer } from '@/features/chat/components/MobileCategoryDrawer'
import { useUiStore } from '@/stores/uiStore'
import { useChatAutoScroll } from '@/shared/hooks/useChatAutoScroll'
import { useCategories } from '@/features/category/hooks'
import { useNarrowScreen } from '@/app/layout/useNarrowScreen'
import { useKeyboardInset } from '@/shared/hooks/useKeyboardInset'
import { useElementHeight } from '@/shared/hooks/useElementHeight'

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

/** 底部输入条到卡片底边的间隙（与 global.css 的 fixed bottom 偏移一致）。 */
const MOBILE_INPUT_GAP_PX = 8

/**
 * 9.3/16.11 知识库测试页（16.13.6 测试页布局）。
 *
 * 桌面（≥768px）：左栏知识库多选卡（统计行）+ 右侧对话卡（消息流内部滚动 + 卡片内底部胶囊输入条）。
 * 窄屏（FR-N8 / 02·19.6）：左栏换成顶部的「选择知识库」触发按钮与底部 Drawer 多选面板；
 * 输入条 position: fixed 贴底，padding/bottom 用 env(safe-area-inset-bottom) 避开底部横条；
 * 键盘弹出时经 visualViewport.resize 更新 --kb-keyboard-inset 把输入条抬到键盘上沿（不用 window.resize）。
 * 会话只在当前窗口存在（FR-E6）；增删任何一个库都确认「将开启新会话」（FR-E1），窄屏同样。
 */
export default function ChatPage() {
  const { modal } = App.useApp()
  const selectedCategoryIds = useUiStore((s) => s.selectedCategoryIds)
  const setSelectedCategories = useUiStore((s) => s.setSelectedCategories)
  const chat = useChatStore()
  const { send, stop, clearSession } = useChatSession(selectedCategoryIds)
  const hasSelection = selectedCategoryIds.length > 0
  const statsText = useSelectedStats(selectedCategoryIds)
  const isNarrow = useNarrowScreen()
  const keyboardInset = useKeyboardInset(isNarrow)
  const { ref: inputZoneRef, height: inputZoneHeight } = useElementHeight<HTMLDivElement>(isNarrow)
  const [isCategoryPanelOpen, setIsCategoryPanelOpen] = useState(false)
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
          setIsCategoryPanelOpen(false)
          await clearSession()
          setSelectedCategories(value)
        },
      })
      return
    }
    setSelectedCategories(value)
  }

  const layoutStyle = isNarrow
    ? ({
      '--kb-keyboard-inset': `${keyboardInset}px`,
      ...(inputZoneHeight > 0
        ? { '--kb-chat-input-reserve': `${inputZoneHeight + MOBILE_INPUT_GAP_PX}px` }
        : {}),
    } as CSSProperties)
    : undefined

  return (
    <div className={isNarrow ? 'kb-chat-layout kb-chat-layout-narrow' : 'kb-chat-layout'} style={layoutStyle}>
      {!isNarrow && (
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
      )}
      <section className="kb-chat-main">
        {isNarrow && (
          <div className="kb-chat-narrow-bar">
            <Button
              className="kb-touch-target kb-chat-narrow-trigger"
              icon={<DatabaseOutlined aria-hidden="true" />}
              onClick={() => setIsCategoryPanelOpen(true)}
              aria-label={MESSAGES.chat.mobileSelectAria.replace('{n}', String(selectedCategoryIds.length))}
              data-testid="chat-category-trigger"
            >
              <span className="kb-chat-narrow-trigger-text">
                {MESSAGES.chat.mobileSelectTrigger.replace('{n}', String(selectedCategoryIds.length))}
              </span>
            </Button>
          </div>
        )}
        <div
          className={isNarrow ? 'kb-chat-scroll kb-chat-scroll-narrow' : 'kb-chat-scroll'}
          ref={containerRef}
        >
          {chat.messages.length === 0 && (
            <Alert
              type="info"
              className="folio-guide"
              description="回答中的引用可追溯到文档片段或备忘。"
              data-testid="chat-guide"
              title={hasSelection
                ? MESSAGES.chat.selectedGuide.replace('{n}', String(selectedCategoryIds.length))
                : MESSAGES.chat.selectGuide}
            />
          )}
          <MessageList messages={chat.messages} onRetry={send} selectedCount={selectedCategoryIds.length}
            wikiCategoryIds={selectedCategoryIds} />
        </div>
        <div
          className={isNarrow ? 'kb-chat-input-zone kb-chat-input-zone-mobile' : 'kb-chat-input-zone'}
          ref={inputZoneRef}
        >
          <ChatInput
            compact={isNarrow}
            disabled={!hasSelection}
            isStreaming={chat.isStreaming}
            onSend={send}
            onStop={stop}
          />
          <div className="kb-chat-input-hint">
            {isNarrow ? MESSAGES.chat.mobileHint : MESSAGES.chat.inputHint.replace('{n}', String(selectedCategoryIds.length))}
          </div>
        </div>
      </section>
      {isNarrow && (
        <MobileCategoryDrawer
          open={isCategoryPanelOpen}
          selectedIds={selectedCategoryIds}
          statsText={statsText}
          onChange={handleCategoriesChange}
          onClose={() => setIsCategoryPanelOpen(false)}
          onClear={() => {
            setIsCategoryPanelOpen(false)
            void clearSession()
          }}
        />
      )}
    </div>
  )
}
