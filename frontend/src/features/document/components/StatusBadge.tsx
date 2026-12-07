import { LoadingOutlined } from '@ant-design/icons'
import { Tooltip } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 16.13.6 徽标（效果图 badge）：语义色软底胶囊 + 圆点。
 * 待处理=中性、处理中=警告+转动图标、完成=成功、失败=危险+原因 Tooltip。
 */

type BadgeTone = 'neutral' | 'warning' | 'success' | 'danger'

const STATUS_TEXT: Record<string, string> = {
  PENDING: MESSAGES.documents.statusPending,
  PROCESSING: MESSAGES.documents.statusProcessing,
  READY: MESSAGES.documents.statusReady,
  FAILED: MESSAGES.documents.statusFailed,
}

function Badge(props: { tone: BadgeTone; text: string; children?: React.ReactNode }) {
  return (
    <span className={`kb-status-badge kb-status-${props.tone}`}>
      {props.children}
      <span className="kb-status-dot" aria-hidden="true" />
      <span>{props.text}</span>
    </span>
  )
}

/** 9.3 状态徽标：待处理/处理中/完成/失败（失败带原因 tooltip）。 */
export function StatusBadge({ status, reason }: { status: string; reason?: string | null }) {
  if (status === 'PROCESSING') {
    return (
      <Badge tone='warning' text={STATUS_TEXT.PROCESSING}>
        <LoadingOutlined spin data-testid='status-spin' />
      </Badge>
    )
  }
  if (status === 'READY') {
    return <Badge tone='success' text={STATUS_TEXT.READY} />
  }
  if (status === 'FAILED') {
    return (
      <Tooltip title={reason ?? undefined}>
        <Badge tone='danger' text={STATUS_TEXT.FAILED} />
      </Tooltip>
    )
  }
  return <Badge tone='neutral' text={STATUS_TEXT.PENDING} />
}
