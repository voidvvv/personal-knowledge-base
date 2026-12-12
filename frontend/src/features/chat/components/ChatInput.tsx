import { Button, Input } from 'antd'
import { SendOutlined } from '@/shared/icons'
import { useState, type KeyboardEvent } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 16.13.6 输入条：圆角 14 胶囊容器（聚焦主色描边+3px 光环），Enter 发送、
 * Shift+Enter 换行；生成中发送按钮变「停止」次按钮（P1，行为不变）。
 */
export function ChatInput({
  compact = false,
  disabled,
  isStreaming,
  onSend,
  onStop,
}: {
  compact?: boolean
  disabled: boolean
  isStreaming: boolean
  onSend: (question: string) => void
  onStop: () => void
}) {
  const [value, setValue] = useState('')
  const canSend = !disabled && !isStreaming && value.trim().length > 0

  const submit = () => {
    if (!canSend) {
      return
    }
    onSend(value.trim())
    setValue('')
  }

  const handleKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    if (event.nativeEvent.isComposing || event.keyCode === 229) return
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault()
      submit()
    }
  }

  return (
    <div className="kb-chat-input" data-testid="chat-input">
      <div className="kb-chat-input-box">
        <Input.TextArea
          value={value}
          variant="borderless"
          onChange={(event) => setValue(event.target.value)}
          placeholder={disabled ? MESSAGES.chat.inputDisabled : compact ? MESSAGES.chat.mobilePlaceholder : MESSAGES.chat.inputPlaceholder}
          aria-label={MESSAGES.chat.inputAria}
          disabled={disabled || isStreaming}
          autoSize={{ minRows: 1, maxRows: 4 }}
          onKeyDown={handleKeyDown}
        />
      </div>
      {isStreaming ? (
        <Button onClick={onStop} data-testid="stop-button">{MESSAGES.chat.stop}</Button>
      ) : (
        <Button
          type="primary"
          icon={<SendOutlined />}
          onClick={submit}
          disabled={!canSend}
          data-testid="send-button"
        >
          {MESSAGES.chat.send}
        </Button>
      )}
    </div>
  )
}
