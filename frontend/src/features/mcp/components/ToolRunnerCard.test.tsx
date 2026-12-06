import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import type { McpToolInfo } from '../client'
import { ToolRunnerCard } from './ToolRunnerCard'

/** 试调区组件测试：动态表单四类型、调用状态、成功/错误两种结果展示。 */
describe('ToolRunnerCard', () => {
  const SEARCH_TOOL: McpToolInfo = {
    name: 'search_knowledge_base',
    description: '检索文档片段',
    inputSchema: {
      type: 'object',
      properties: {
        question: { type: 'string', description: '用户的原始问题' },
        limit: { type: 'integer', description: '返回条数上限' },
      },
      required: ['question'],
    },
  }

  const LIST_TOOL: McpToolInfo = {
    name: 'list_knowledge_bases', description: '查询知识库清单', inputSchema: { type: 'object' },
  }

  const onCall = vi.fn()

  function renderCard() {
    return render(<ToolRunnerCard tools={[SEARCH_TOOL, LIST_TOOL]} onCall={onCall} />)
  }

  it('rendersToolSelect_andDynamicFormFields', async () => {
    const user = userEvent.setup()
    onCall.mockReset()
    renderCard()
    await user.click(screen.getByTestId('mcp-runner-tool'))
    await user.click(screen.getByTitle('search_knowledge_base'))
    expect(screen.getByTestId('mcp-runner-arg-question')).toBeInTheDocument()
    expect(screen.getByTestId('mcp-runner-arg-limit')).toBeInTheDocument()
  })

  it('requiredValidation_blocksCall_withInlineError', async () => {
    const user = userEvent.setup()
    onCall.mockReset()
    renderCard()
    await user.click(screen.getByTestId('mcp-runner-tool'))
    await user.click(screen.getByTitle('search_knowledge_base'))
    await user.click(screen.getByRole('button', { name: /调\s*用/ }))
    expect(await screen.findByText(/请输入 question/)).toBeInTheDocument()
    expect(onCall).not.toHaveBeenCalled()
  })

  it('callSuccess_showsPrettyJsonResult', async () => {
    const user = userEvent.setup()
    onCall.mockReset()
    onCall.mockResolvedValue({ isError: false, text: '{"ok":true}' })
    renderCard()
    await user.click(screen.getByTestId('mcp-runner-tool'))
    await user.click(screen.getByTitle('search_knowledge_base'))
    await user.type(screen.getByTestId('mcp-runner-arg-question'), '会议室怎么订')
    await user.click(screen.getByRole('button', { name: /调\s*用/ }))
    const result = await screen.findByTestId('mcp-runner-result')
    await waitFor(() => expect(result).toHaveTextContent('"ok": true'))
  })

  it('callIsError_showsErrorStyling', async () => {
    const user = userEvent.setup()
    onCall.mockReset()
    onCall.mockResolvedValue({ isError: true, text: '{"message":"参数非法"}' })
    renderCard()
    await user.click(screen.getByTestId('mcp-runner-tool'))
    await user.click(screen.getByTitle('search_knowledge_base'))
    await user.type(screen.getByTestId('mcp-runner-arg-question'), 'q')
    await user.click(screen.getByRole('button', { name: /调\s*用/ }))
    expect(await screen.findByTestId('mcp-runner-result-error')).toBeInTheDocument()
  })

  it('callRejects_showsReadableErrorAlert', async () => {
    const user = userEvent.setup()
    onCall.mockReset()
    onCall.mockRejectedValue(new Error('无法连接到地址'))
    renderCard()
    await user.click(screen.getByTestId('mcp-runner-tool'))
    await user.click(screen.getByTitle('search_knowledge_base'))
    await user.type(screen.getByTestId('mcp-runner-arg-question'), 'q')
    await user.click(screen.getByRole('button', { name: /调\s*用/ }))
    expect(await screen.findByRole('alert')).toHaveTextContent('无法连接到地址')
  })
})
