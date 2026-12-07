import { Card, Space, Table, Typography } from 'antd'
import { useCallback } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'
import type { McpToolInfo } from '../client'
import { MONO_FONT_FAMILY } from '../mono'
import { toSchemaFields, type SchemaField } from '../schemaForm'

/** 16.13.6：工具名/服务地址用等宽字体（栈见 ../mono，评审 C-3 单一出处）；工具 chip 为令牌软底胶囊（M1 同口径，不用 antd Tag）。 */
const MONO_STYLE = { fontFamily: MONO_FONT_FAMILY } as const

const FIELD_TYPE_LABELS = {
  string: MESSAGES.mcp.fieldTypeString,
  number: MESSAGES.mcp.fieldTypeNumber,
  boolean: MESSAGES.mcp.fieldTypeBoolean,
  array: MESSAGES.mcp.fieldTypeArray,
  unsupported: MESSAGES.mcp.fieldTypeUnsupported,
} as const

interface FieldRow {
  key: string
  name: string
  typeLabel: string
  requiredText: string
  description: string
}

export function ToolListCard({ tools }: { tools: McpToolInfo[] }) {
  const toRows = useCallback((fields: SchemaField[]): FieldRow[] =>
    fields.map((field, index) => ({
      key: `${field.name}-${index}`,
      name: field.name,
      typeLabel: FIELD_TYPE_LABELS[field.type],
      requiredText: field.required ? MESSAGES.mcp.fieldRequiredYes : MESSAGES.mcp.fieldRequiredNo,
      description: field.description === '' ? '-' : field.description,
    })), [])

  const fieldColumns = [
    { title: MESSAGES.mcp.fieldColName, dataIndex: 'name', key: 'name', onCell: () => ({ style: MONO_STYLE }) },
    { title: MESSAGES.mcp.fieldColType, dataIndex: 'typeLabel', key: 'typeLabel' },
    { title: MESSAGES.mcp.fieldColRequired, dataIndex: 'requiredText', key: 'requiredText' },
    { title: MESSAGES.mcp.fieldColDesc, dataIndex: 'description', key: 'description' },
  ]

  return (
    <Card title={MESSAGES.mcp.toolsTitle}>
      {tools.length === 0 && <Typography.Text type="secondary">{MESSAGES.mcp.toolsEmpty}</Typography.Text>}
      {tools.map((tool) => (
        <div key={tool.name} style={{ marginBottom: 24 }}>
          <Space orientation="vertical" size={4} style={{ width: '100%' }}>
            <Space wrap>
              <span className="kb-tool-chip" style={MONO_STYLE}>{tool.name}</span>
            </Space>
            <Typography.Paragraph type="secondary" style={{ marginBottom: 8 }}>
              {tool.description ?? '-'}
            </Typography.Paragraph>
            <Typography.Text strong style={{ fontSize: 13 }}>{MESSAGES.mcp.fieldTableTitle}</Typography.Text>
            {(() => {
              const rows = toRows(toSchemaFields(tool.inputSchema))
              if (rows.length === 0) {
                return <Typography.Text type="secondary">{MESSAGES.mcp.fieldNoParams}</Typography.Text>
              }
              return (
                <Table
                  size="small"
                  columns={fieldColumns}
                  dataSource={rows}
                  pagination={false}
                  rowKey="key"
                />
              )
            })()}
          </Space>
        </div>
      ))}
    </Card>
  )
}
