import { Alert, Button, Card, Table } from 'antd'
import { useEffect, useState } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { formatDateTime } from '@/shared/format/time'
import type { McpLogRow } from '../client'

interface LogRowView {
  key: string
  time: string
  tokenLabel: string
  toolName: string
  status: 'ok' | 'failed'
  statusText: string
  durationMs: number
  errorText: string
}

export interface LogsCardProps {
  fetchLogs: (limit?: number) => Promise<McpLogRow[]>
}

export function LogsCard({ fetchLogs }: LogsCardProps) {
  const [rows, setRows] = useState<LogRowView[]>([])
  const [loading, setLoading] = useState(true)
  const [errorText, setErrorText] = useState<string | null>(null)
  const [reloadTick, setReloadTick] = useState(0)

  useEffect(() => {
    let cancelled = false
    fetchLogs()
      .then((logs) => {
        if (cancelled) {
          return
        }
        setRows(logs.map(toRowView))
        setErrorText(null)
        setLoading(false)
      })
      .catch((error: unknown) => {
        if (cancelled) {
          return
        }
        setErrorText(error instanceof Error && error.message !== '' ? error.message : MESSAGES.mcp.logsRefreshFailed)
        setLoading(false)
      })
    return () => {
      cancelled = true
    }
  }, [fetchLogs, reloadTick])

  const columns = [
    { title: MESSAGES.mcp.logsColTime, dataIndex: 'time', key: 'time' },
    { title: MESSAGES.mcp.logsColToken, dataIndex: 'tokenLabel', key: 'tokenLabel' },
    { title: MESSAGES.mcp.logsColTool, dataIndex: 'toolName', key: 'toolName' },
    { title: MESSAGES.mcp.logsColStatus, dataIndex: 'statusText', key: 'statusText',
      render: (text: string, record: LogRowView) => (
        <SoftBadge tone={record.status === 'ok' ? 'success' : 'danger'} text={text} />
      ) },
    { title: MESSAGES.mcp.logsColDuration, dataIndex: 'durationMs', key: 'durationMs',
      render: (value: number) => `${value} ms` },
    { title: MESSAGES.mcp.logsColError, dataIndex: 'errorText', key: 'errorText' },
  ]

  return (
    <Card
      title={MESSAGES.mcp.logsTitle}
      extra={(
        <Button
          size="small"
          data-testid="mcp-logs-refresh"
          onClick={() => {
            setLoading(true)
            setErrorText(null)
            setReloadTick((tick) => tick + 1)
          }}
        >
          {MESSAGES.mcp.logsRefresh}
        </Button>
      )}
    >
      {errorText !== null && (
        <Alert role="alert" type="error" showIcon
          title={MESSAGES.mcp.logsRefreshFailed}
          description={errorText}
          style={{ marginBottom: 12 }}
        />
      )}
      <Table
        data-testid="mcp-logs-table"
        size="small"
        columns={columns}
        dataSource={rows}
        loading={loading}
        rowKey="key"
        locale={{ emptyText: MESSAGES.mcp.logsEmpty }}
        pagination={false}
        scroll={{ x: 720 }}
      />
    </Card>
  )
}

function toRowView(row: McpLogRow): LogRowView {
  const failed = row.status.toUpperCase() !== 'OK'
  return {
    key: row.id === '' ? `${row.createdAt}-${row.toolName}` : row.id,
    time: formatDateTime(row.createdAt),
    tokenLabel: row.tokenLabel,
    toolName: row.toolName,
    status: failed ? 'failed' : 'ok',
    statusText: failed ? MESSAGES.mcp.logStatusFailed : MESSAGES.mcp.logStatusOk,
    durationMs: row.durationMs,
    errorText: failed
      ? [row.errorCode, row.errorMessage].filter((part) => part !== null).join('：')
      : (row.questionSnippet ?? ''),
  }
}
