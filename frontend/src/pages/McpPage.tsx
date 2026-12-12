import { Card, Typography } from 'antd'
import { useCallback, useMemo, useState } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'
import { PageHeader } from '@/shared/components/PageHeader'
import { createMcpClient, type McpClient, type McpEndpoint, type McpToolCallResult, type McpToolInfo } from '@/features/mcp/client'
import { ConnectionCard } from '@/features/mcp/components/ConnectionCard'
import { LogsCard } from '@/features/mcp/components/LogsCard'
import { ToolListCard } from '@/features/mcp/components/ToolListCard'
import { ToolRunnerCard } from '@/features/mcp/components/ToolRunnerCard'

type PageStatus = 'idle' | 'connecting' | 'connected' | 'error'

export function McpPage() {
  const [status, setStatus] = useState<PageStatus>('idle')
  const [tools, setTools] = useState<McpToolInfo[]>([])
  const [errorText, setErrorText] = useState<string | null>(null)
  const [client, setClient] = useState<McpClient | null>(null)

  const handleConnect = useCallback((endpoint: McpEndpoint) => {
    setStatus('connecting')
    setErrorText(null)
    const nextClient = createMcpClient(endpoint)
    setClient(nextClient)
    void nextClient.connect()
      .then((list) => {
        setTools(list)
        setStatus('connected')
      })
      .catch((error: unknown) => {
        setClient(null)
        setErrorText(error instanceof Error && error.message !== '' ? error.message : MESSAGES.mcp.connectFailedTitle)
        setStatus('error')
      })
  }, [])

  const handleCall = useCallback((name: string, args: Record<string, unknown>): Promise<McpToolCallResult> => {
    if (client === null) {
      return Promise.reject(new Error(MESSAGES.mcp.connectFailedTitle))
    }
    return client.callTool(name, args)
  }, [client])

  const logsFetcher = useMemo(
    () => (client === null ? null : (limit?: number) => client.fetchLogs(limit)),
    [client],
  )

  return (
    <div>
      <PageHeader title={MESSAGES.pages.mcp} description={MESSAGES.mcp.pageDesc} />
      <div className="folio-connection">
      <ConnectionCard status={status} errorText={errorText} onConnect={handleConnect} />
      </div>
      {status === 'connected' && client !== null && (
        <>
          <div style={{ marginTop: 16 }}>
            <ToolListCard tools={tools} />
          </div>
          <div style={{ marginTop: 16 }}>
            <ToolRunnerCard tools={tools} onCall={handleCall} />
          </div>
          {logsFetcher !== null && (
            <div style={{ marginTop: 16 }}>
              <LogsCard fetchLogs={logsFetcher} />
            </div>
          )}
        </>
      )}
      {status !== 'connected' && (
        <Card style={{ marginTop: 16 }}>
          <Typography.Title level={5}>{MESSAGES.mcp.guideTitle}</Typography.Title>
          <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
            {MESSAGES.mcp.guideDesc}
          </Typography.Paragraph>
        </Card>
      )}
    </div>
  )
}

export default McpPage
