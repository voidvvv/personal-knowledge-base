import type { ReactNode } from 'react'

/**
 * 16.13.6 页头（效果图 page-head）：20px/700 页面标题 + 13px 次要色说明行 + 右侧动作区。
 * 评审 S3：页面标题统一 20px（antd Title level=1 默认 38px 偏离规格字号阶 16.13.3）。
 */
export function PageHeader(props: {
  title: string
  description?: string
  extra?: ReactNode
}) {
  return (
    <div className="kb-page-head">
      <div className="kb-page-head-main">
        <h1 className="kb-page-title">{props.title}</h1>
        {props.description !== undefined && (
          <div className="kb-page-desc">{props.description}</div>
        )}
      </div>
      {props.extra !== undefined && <div className="kb-page-head-extra">{props.extra}</div>}
    </div>
  )
}
