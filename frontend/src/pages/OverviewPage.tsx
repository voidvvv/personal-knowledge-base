import { Typography } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 页面骨架：总览（具体功能在后续里程碑实现）。
 */
export default function OverviewPage() {
  return (
    <div>
      <Typography.Title level={1}>{MESSAGES.pages.overview}</Typography.Title>
      <Typography.Text type="secondary">{MESSAGES.placeholders.overview}</Typography.Text>
    </div>
  )
}
