import { Button, Input } from 'antd'
import { SendOutlined } from '@ant-design/icons'
import { useState, type KeyboardEvent } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 9.3 底部输入区：Enter 发送、Shift+Enter 换行；生成中发送按钮变停止（P1）。
 */
export function ChatInput({
  disabled,
  isStreaming,
  onSend,
  onStop,
}: {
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
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault()
      submit()
    }
  }

  return (
    <div className='flex items-end gap-2' data-testid='chat-input'>
      <Input.TextArea
        value={value}
        onChange={(event) => setValue(event.target.value)}
        placeholder={disabled ? MESSAGES.chat.inputDisabled : MESSAGES.chat.inputPlaceholder}
        disabled={disabled || isStreaming}
        autoSize={{ minRows: 1, maxRows: 4 }}
        onKeyDown={handleKeyDown}
      />
      {isStreaming ? (
        <Button onClick={onStop} data-testid='stop-button'>{MESSAGES.chat.stop}</Button>
      ) : (
        <Button
          type='primary'
          icon={<SendOutlined />}
          onClick={submit}
          disabled={!canSend}
          data-testid='send-button'
        >
          {MESSAGES.chat.send}
        </Button>
      )}
    </div>
  )
}
