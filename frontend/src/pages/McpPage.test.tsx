import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { MESSAGES } from '@/i18n/zh-CN'
import { McpClientError } from '@/features/mcp/client'
import { McpPage } from './McpPage'

const mockCreateMcpClient = vi.fn()
const mockClient = {
  initialize: vi.fn(),
  notifyInitialized: vi.fn(),
  listTools: vi.fn(),
  connect: vi.fn(),
  callTool: vi.fn(),
  fetchLogs: vi.fn(),
}

vi.mock('@/features/mcp/client', async () => {
  const actual = await vi.importActual('@/features/mcp/client')
  return { ...(actual as object), createMcpClient: (...args: unknown[]) => mockCreateMcpClient(...args) }
})

/** MCP 管理页组件测试：连接流程状态（引导→连接中→成功/失败）。 */
describe('McpPage', () => {
  beforeEach(() => {
    localStorage.clear()
    mockCreateMcpClient.mockReset()
    mockClient.connect.mockReset()
    mockClient.fetchLogs.mockReset()
    mockClient.fetchLogs.mockResolvedValue([])
    mockCreateMcpClient.mockReturnValue(mockClient)
  })

  it('initial_showsGuide_andConnectionCard', () => {
    render(<McpPage />)
    expect(screen.getByText(MESSAGES.mcp.guideTitle)).toBeInTheDocument()
    expect(screen.getByTestId('mcp-address')).toBeInTheDocument()
  })

  it('connectSuccess_showsToolsRunnerAndLogs', async () => {
    const user = userEvent.setup()
    mockClient.connect.mockResolvedValue([
      { name: 'list_knowledge_bases', description: '查询清单', inputSchema: { type: 'object' } },
    ])
    render(<McpPage />)
    await user.type(screen.getByTestId('mcp-address'), 'localhost:8789')
    await user.type(screen.getByTestId('mcp-token'), 'tok')
    await user.click(screen.getByRole('button', { name: /连\s*接/ }))
    expect(await screen.findByText(MESSAGES.mcp.toolsTitle)).toBeInTheDocument()
    expect(screen.getByText('list_knowledge_bases')).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.mcp.runnerTitle)).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.mcp.logsTitle)).toBeInTheDocument()
    expect(mockCreateMcpClient).toHaveBeenCalledWith(
      { endpointUrl: 'http://localhost:8789/mcp', logsUrl: 'http://localhost:8789/admin/logs', token: 'tok' },
    )
    expect(screen.getByTestId('mcp-logs-table')).toBeInTheDocument()
  })

  it('connectFailure_showsAlert_keepsGuide', async () => {
    const user = userEvent.setup()
    mockClient.connect.mockRejectedValue(
      new McpClientError('http', MESSAGES.mcp.errTokenInvalid, 401),
    )
    render(<McpPage />)
    await user.type(screen.getByTestId('mcp-address'), 'localhost:8789')
    await user.type(screen.getByTestId('mcp-token'), 'bad-token')
    await user.click(screen.getByRole('button', { name: /连\s*接/ }))
    expect(await screen.findByRole('alert')).toHaveTextContent(MESSAGES.mcp.connectFailedTitle)
    expect(screen.getByRole('alert')).toHaveTextContent(MESSAGES.mcp.errTokenInvalid)
    expect(screen.getByText(MESSAGES.mcp.guideTitle)).toBeInTheDocument()
  })
})
