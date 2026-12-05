import { Typography } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 页面骨架：知识库管理（具体功能在后续里程碑实现）。
 */
export default function KbPage() {
  return (
    <div>
      <Typography.Title level={1}>{MESSAGES.pages.kb}</Typography.Title>
      <Typography.Text type="secondary">{MESSAGES.placeholders.kb}</Typography.Text>
    </div>
  )
}
