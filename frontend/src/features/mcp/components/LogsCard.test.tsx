import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { MESSAGES } from '@/i18n/zh-CN'
import type { McpLogRow } from '../client'
import { LogsCard } from './LogsCard'

/** 日志区组件测试：表格行、刷新、加载失败提示。 */
describe('LogsCard', () => {
  const ROW: McpLogRow = {
    id: '1', tokenLabel: 'm4-e2e', toolName: 'list_knowledge_bases', status: 'OK',
    durationMs: 12, errorCode: null, errorMessage: null, questionSnippet: null,
    createdAt: '2026-12-07T00:00:00Z',
  }

  function makeFetcher(rows: McpLogRow[]) {
    return vi.fn().mockResolvedValue(rows)
  }

  it('rendersRows_andRefreshReloads', async () => {
    const fetcher = makeFetcher([ROW])
    render(<LogsCard fetchLogs={fetcher} />)
    expect(await screen.findByText('m4-e2e')).toBeInTheDocument()
    expect(screen.getByText('list_knowledge_bases')).toBeInTheDocument()
    await userEvent.setup().click(screen.getByTestId('mcp-logs-refresh'))
    expect(fetcher).toHaveBeenCalledTimes(2)
  })

  it('failedStatus_rendersFailedTag_withErrorText', async () => {
    const failedRow: McpLogRow = { ...ROW, status: 'FAILED', errorCode: 'KB_NOT_FOUND', errorMessage: '知识库不存在：x' }
    render(<LogsCard fetchLogs={makeFetcher([failedRow])} />)
    expect(await screen.findByText('失败')).toBeInTheDocument()
    expect(screen.getByText(/KB_NOT_FOUND/)).toBeInTheDocument()
  })

  it('loadFailure_showsReadableAlert', async () => {
    const fetcher = vi.fn().mockRejectedValue(new Error(MESSAGES.mcp.errTokenInvalid))
    render(<LogsCard fetchLogs={fetcher} />)
    expect(await screen.findByRole('alert')).toHaveTextContent(MESSAGES.mcp.logsRefreshFailed)
    expect(screen.getByRole('alert')).toHaveTextContent(MESSAGES.mcp.errTokenInvalid)
  })
})
