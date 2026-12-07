import { LoadingOutlined } from '@ant-design/icons'
import { Tooltip } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { SoftBadge } from '@/shared/components/SoftBadge'

/**
 * 16.13.6 徽标（效果图 badge）：语义色软底胶囊 + 圆点（SoftBadge，令牌供色）。
 * 待处理=中性、处理中=警告+转动图标、完成=成功、失败=危险+原因 Tooltip。
 */

const STATUS_TEXT: Record<string, string> = {
  PENDING: MESSAGES.documents.statusPending,
  PROCESSING: MESSAGES.documents.statusProcessing,
  READY: MESSAGES.documents.statusReady,
  FAILED: MESSAGES.documents.statusFailed,
}

/** 9.3 状态徽标：待处理/处理中/完成/失败（失败带原因 tooltip）。 */
export function StatusBadge({ status, reason }: { status: string; reason?: string | null }) {
  if (status === 'PROCESSING') {
    return (
      <SoftBadge tone='warning' text={STATUS_TEXT.PROCESSING}>
        <LoadingOutlined spin data-testid='status-spin' />
      </SoftBadge>
    )
  }
  if (status === 'READY') {
    return <SoftBadge tone='success' text={STATUS_TEXT.READY} />
  }
  if (status === 'FAILED') {
    return (
      <Tooltip title={reason ?? undefined}>
        <SoftBadge tone='danger' text={STATUS_TEXT.FAILED} />
      </Tooltip>
    )
  }
  return <SoftBadge tone='neutral' text={STATUS_TEXT.PENDING} />
}
