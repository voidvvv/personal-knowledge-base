import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import { MESSAGES } from '@/i18n/zh-CN'
import type { McpToolInfo } from '../client'
import { ToolListCard } from './ToolListCard'

/** 工具清单组件测试：工具名/描述/入参字段表（名称、类型、必填、说明）、无参数。 */
describe('ToolListCard', () => {
  const TOOLS: McpToolInfo[] = [
    {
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
    },
    { name: 'list_knowledge_bases', description: '查询知识库清单', inputSchema: { type: 'object' } },
  ]

  it('rendersToolNamesAndDescriptions', () => {
    render(<ToolListCard tools={TOOLS} />)
    expect(screen.getByText('search_knowledge_base')).toBeInTheDocument()
    expect(screen.getByText('list_knowledge_bases')).toBeInTheDocument()
    expect(screen.getByText('检索文档片段')).toBeInTheDocument()
  })

  it('rendersFieldTable_requiredAndOptionalRows', () => {
    render(<ToolListCard tools={TOOLS} />)
    expect(screen.getByText('question')).toBeInTheDocument()
    expect(screen.getByText('limit')).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.mcp.fieldColRequired)).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.mcp.fieldTypeString)).toBeInTheDocument()
    expect(screen.getAllByText(MESSAGES.mcp.fieldRequiredYes).length).toBeGreaterThan(0)
    expect(screen.getAllByText(MESSAGES.mcp.fieldRequiredNo).length).toBeGreaterThan(0)
  })

  it('noParamTool_showsNoParamsHint', () => {
    render(<ToolListCard tools={TOOLS} />)
    expect(screen.getByText(MESSAGES.mcp.fieldNoParams)).toBeInTheDocument()
  })

  /** 16.13.6：入参字段名等宽（代码型片段）。 */
  it('fieldNameCells_useMonoFont', () => {
    render(<ToolListCard tools={TOOLS} />)
    const nameCell = screen.getByText('question').closest('td')
    expect(nameCell).not.toBeNull()
    expect(nameCell?.style.fontFamily).toContain('Consolas')
  })
})
