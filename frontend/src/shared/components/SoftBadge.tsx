import type { ReactNode } from 'react'

/** 徽标语义色调（对应 global.css 的 kb-status-* 软底胶囊类）。 */
export type SoftBadgeTone = 'neutral' | 'warning' | 'success' | 'danger'

/**
 * 16.13.6 徽标（效果图 badge）：语义色软底胶囊 + 圆点。
 * 颜色一律走令牌类（--kb-*-soft / --kb-*），不用 antd Tag 预设色板——
 * 预设色板不随主题令牌（M5B 评审 M1 缺陷类，明亮主题对比度最低 2.21）。
 */
export function SoftBadge(props: {
  tone: SoftBadgeTone
  text: string
  children?: ReactNode
}) {
  return (
    <span className={`kb-status-badge kb-status-${props.tone}`}>
      {props.children}
      <span className="kb-status-dot" aria-hidden="true" />
      <span>{props.text}</span>
    </span>
  )
}
