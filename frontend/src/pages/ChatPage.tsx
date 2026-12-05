import { Typography } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 页面骨架：知识库测试（具体功能在后续里程碑实现）。
 */
export default function ChatPage() {
  return (
    <div>
      <Typography.Title level={1}>{MESSAGES.pages.chat}</Typography.Title>
      <Typography.Text type="secondary">{MESSAGES.placeholders.chat}</Typography.Text>
    </div>
  )
}
