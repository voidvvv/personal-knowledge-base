import { Badge, Tag, Tooltip } from 'antd'
import { LoadingOutlined } from '@ant-design/icons'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 9.3 状态徽标：待处理(灰)/处理中(转圈)/完成(绿)/失败(红+原因 tooltip)。
 */
export function StatusBadge({ status, reason }: { status: string; reason?: string | null }) {
  if (status === 'PROCESSING') {
    return (
      <span>
        <LoadingOutlined spin data-testid='status-spin' /> {MESSAGES.documents.statusProcessing}
      </span>
    )
  }
  if (status === 'READY') {
    return <Badge status='success' text={MESSAGES.documents.statusReady} />
  }
  if (status === 'FAILED') {
    return (
      <Tooltip title={reason ?? undefined}>
        <Tag color='red'>{MESSAGES.documents.statusFailed}</Tag>
      </Tooltip>
    )
  }
  return <Badge status='default' text={MESSAGES.documents.statusPending} />
}
