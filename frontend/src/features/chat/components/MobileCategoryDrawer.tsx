import { Button, Checkbox, Drawer } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { useCategories } from '@/features/category/hooks'
import { CATEGORY_MAX_COUNT } from '@/features/category/components/CategorySelect'

/**
 * 里程碑七（FR-N8 / 02·19.6）：窄屏「选知识库」底部面板。
 *
 * 桌面左栏的选择卡在窄屏改为 placement=bottom 的 Drawer：多选清单（每行 ≥44px）、
 * 已选合计、全选与清空会话；增删库照桌面语义回调 onChange（ChatPage 负责「将开启新会话」
 * 确认），「完成」收起面板。面板关掉后选中状态由 uiStore 保持，不随面板生命周期丢。
 */
export function MobileCategoryDrawer({
  open,
  selectedIds,
  statsText,
  onChange,
  onClose,
  onClear,
}: {
  open: boolean
  selectedIds: readonly string[]
  statsText: string
  onChange: (value: string[]) => void
  onClose: () => void
  onClear: () => void
}) {
  const query = useCategories({ page: 1, limit: 100 })
  const items = query.data?.items ?? []
  const atLimit = selectedIds.length >= CATEGORY_MAX_COUNT

  const toggle = (id: string): void => {
    if (selectedIds.includes(id)) {
      onChange(selectedIds.filter((selected) => selected !== id))
      return
    }
    if (!atLimit) {
      onChange([...selectedIds, id])
    }
  }

  const selectAll = (): void => {
    onChange(items.slice(0, CATEGORY_MAX_COUNT).map((category) => category.id))
  }

  return (
    <Drawer
      rootClassName="kb-chat-category-drawer"
      placement="bottom"
      open={open}
      onClose={onClose}
      title={MESSAGES.chat.sideTitle}
      aria-label={MESSAGES.chat.sideTitle}
      styles={{ body: { padding: '8px 16px 12px' } }}
      footer={(
        <div className="kb-chat-panel-footer">
          <Button
            className="kb-touch-target"
            onClick={onClear}
            data-testid="clear-session-button"
          >
            {MESSAGES.chat.clearSession}
          </Button>
          <Button
            type="primary"
            className="kb-touch-target kb-chat-panel-done"
            onClick={onClose}
            data-testid="mobile-category-done"
          >
            {MESSAGES.chat.mobileDone}
          </Button>
        </div>
      )}
    >
      <div className="kb-chat-panel-toolbar">
        <div className="kb-chat-side-stats">{statsText}</div>
        <Button
          size="small"
          className="kb-touch-target"
          onClick={selectAll}
          disabled={atLimit || items.length === 0}
          data-testid="mobile-select-all"
        >
          {MESSAGES.chat.selectAll}
        </Button>
      </div>
      <div
        className="kb-chat-category-list"
        role="group"
        aria-label={MESSAGES.chat.sideTitle}
        data-testid="mobile-category-list"
      >
        {items.length === 0 && (
          <div className="kb-chat-category-empty">{MESSAGES.chat.mobileCategoryEmpty}</div>
        )}
        {items.map((category) => {
          const checked = selectedIds.includes(category.id)
          return (
            <Checkbox
              key={category.id}
              className="kb-chat-category-row"
              checked={checked}
              disabled={!checked && atLimit}
              onChange={() => toggle(category.id)}
            >
              <span className="kb-chat-category-name">{category.name}</span>
              <span className="kb-chat-category-meta">
                {MESSAGES.chat.mobileCategoryMeta
                  .replace('{docs}', String(category.documentCount))
                  .replace('{chunks}', String(category.chunkCount))}
              </span>
            </Checkbox>
          )
        })}
      </div>
    </Drawer>
  )
}
