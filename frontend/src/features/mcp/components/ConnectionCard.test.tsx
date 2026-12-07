import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { MESSAGES } from '@/i18n/zh-CN'
import { ConnectionCard } from './ConnectionCard'

/** 连接区组件测试：解析失败在输入框报错且不发起连接；记住地址只存地址；令牌不持久化。 */
describe('ConnectionCard', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  function renderCard(onConnect = (): void => {}, status: 'idle' | 'connecting' | 'connected' | 'error' = 'idle') {
    return render(<ConnectionCard status={status} errorText={null} onConnect={onConnect} />)
  }

  it('rendersAddressTokenInputsAndTokenNote', () => {
    renderCard()
    expect(screen.getByTestId('mcp-address')).toBeInTheDocument()
    expect(screen.getByTestId('mcp-token')).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.mcp.tokenNote)).toBeInTheDocument()
  })

  it('invalidAddress_showsInlineError_withoutCallingConnect', async () => {
    const user = userEvent.setup()
    const onConnect = vi.fn()
    renderCard(onConnect)
    await user.type(screen.getByTestId('mcp-address'), 'bad host!!')
    await user.type(screen.getByTestId('mcp-token'), 'tok')
    await user.click(screen.getByRole('button', { name: /连\s*接/ }))
    expect(await screen.findByText(MESSAGES.mcp.addressInvalid)).toBeInTheDocument()
    expect(onConnect).not.toHaveBeenCalled()
  })

  it('validSubmit_parsesAndCallsOnConnect_savesAddressOnly', async () => {
    const user = userEvent.setup()
    const onConnect = vi.fn()
    renderCard(onConnect)
    await user.type(screen.getByTestId('mcp-address'), 'localhost:8789')
    await user.type(screen.getByTestId('mcp-token'), 'tok')
    await user.click(screen.getByRole('button', { name: /连\s*接/ }))
    expect(onConnect).toHaveBeenCalledTimes(1)
    expect(onConnect.mock.calls[0][0]).toEqual({
      endpointUrl: 'http://localhost:8789/mcp',
      logsUrl: 'http://localhost:8789/admin/logs',
      token: 'tok',
    })
    expect(localStorage.getItem('kb.mcpAdmin.lastAddress')).toBe('localhost:8789')
    expect(localStorage.length).toBe(1)
  })

  it('remembersLastAddress_prefillsOnRerender', () => {
    localStorage.setItem('kb.mcpAdmin.lastAddress', 'localhost:8789')
    renderCard()
    expect(screen.getByTestId('mcp-address')).toHaveValue('localhost:8789')
    expect(screen.getByText(MESSAGES.mcp.addressRemembered)).toBeInTheDocument()
  })

  it('connectingStatus_showsLoadingButtonWithConnectingText', () => {
    renderCard(undefined, 'connecting')
    const button = screen.getByRole('button', { name: /连\s*接/ })
    expect(button).toHaveClass('ant-btn-loading')
    expect(button).toHaveTextContent(MESSAGES.mcp.connecting)
  })

  it('errorStatus_showsReadableAlert', () => {
    render(<ConnectionCard status="error" errorText={MESSAGES.mcp.errTokenInvalid} onConnect={(): void => {}} />)
    expect(screen.getByRole('alert')).toHaveTextContent(MESSAGES.mcp.errTokenInvalid)
  })
})

/** 16.13.3：服务地址输入等宽（代码型片段）。 */
it('addressInput_usesMonoFont', () => {
  render(<ConnectionCard status="idle" errorText={null} onConnect={() => {}} />)
  const input = screen.getByTestId('mcp-address')
  expect(input.style.fontFamily).toContain('Consolas')
})
