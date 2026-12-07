import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import { StatusBadge } from './StatusBadge'

/** 16.13.6 徽标：语义色软底胶囊 + 圆点；失败带原因 Tooltip。 */
describe('StatusBadge M5B 结构', () => {
  it('states_useSemanticSoftPills', () => {
    render(
      <div>
        <StatusBadge status='PENDING' />
        <StatusBadge status='PROCESSING' />
        <StatusBadge status='READY' />
        <StatusBadge status='FAILED' reason='解析失败原因' />
      </div>,
    )
    expect(screen.getByText('待处理').closest('.kb-status-badge')).toHaveClass('kb-status-badge')
    expect(screen.getByText('处理中').closest('.kb-status-badge')).toHaveClass('kb-status-warning')
    expect(screen.getByTestId('status-spin')).toBeInTheDocument()
    expect(screen.getByText('完成').closest('.kb-status-badge')).toHaveClass('kb-status-success')
    expect(screen.getByText('失败').closest('.kb-status-badge')).toHaveClass('kb-status-danger')
  })
})
