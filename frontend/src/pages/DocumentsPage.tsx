import { Typography } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 页面骨架：文档管理（具体功能在后续里程碑实现）。
 */
export default function DocumentsPage() {
  return (
    <div>
      <Typography.Title level={1}>{MESSAGES.pages.documents}</Typography.Title>
      <Typography.Text type="secondary">{MESSAGES.placeholders.documents}</Typography.Text>
    </div>
  )
}
