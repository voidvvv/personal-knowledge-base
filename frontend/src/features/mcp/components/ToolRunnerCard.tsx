import { Alert, Button, Card, Form, Select, Space, Spin, Typography } from 'antd'
import { useCallback, useMemo, useState } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'
import type { McpToolCallResult, McpToolInfo } from '../client'
import { buildInitialValues, formValuesToArgs, toSchemaFields } from '../schemaForm'
import { FormField } from './FormField'

export interface ToolRunnerCardProps {
  tools: McpToolInfo[]
  onCall: (name: string, args: Record<string, unknown>) => Promise<McpToolCallResult>
}

type CallOutcome =
  | { kind: 'idle' }
  | { kind: 'calling' }
  | { kind: 'failed'; errorText: string }
  | { kind: 'done'; isError: boolean; display: string }

const EMPTY_OUTCOME: CallOutcome = { kind: 'idle' }

export function ToolRunnerCard({ tools, onCall }: ToolRunnerCardProps) {
  const [form] = Form.useForm()
  const [selectedName, setSelectedName] = useState('')
  const [outcome, setOutcome] = useState<CallOutcome>(EMPTY_OUTCOME)

  const selectedTool = useMemo(
    () => tools.find((tool) => tool.name === selectedName) ?? null,
    [tools, selectedName],
  )
  const fields = useMemo(
    () => (selectedTool === null ? [] : toSchemaFields(selectedTool.inputSchema)),
    [selectedTool],
  )

  const handleToolChange = useCallback((name: string) => {
    setSelectedName(name)
    setOutcome(EMPTY_OUTCOME)
    const tool = tools.find((item) => item.name === name)
    form.setFieldsValue(buildInitialValues(toSchemaFields(tool?.inputSchema)))
  }, [form, tools])

  const handleCall = useCallback(async () => {
    if (selectedTool === null) {
      return
    }
    try {
      const values = await form.validateFields()
      const args = formValuesToArgs(fields, values)
      setOutcome({ kind: 'calling' })
      const result = await onCall(selectedTool.name, args)
      setOutcome({ kind: 'done', isError: result.isError, display: toDisplayJson(result.text) })
    } catch (error) {
      if (error !== null && typeof error === 'object' && 'errorFields' in error) {
        return
      }
      setOutcome({ kind: 'failed', errorText: error instanceof Error ? error.message : String(error) }
      )
    }
  }, [fields, form, onCall, selectedTool])

  return (
    <Card title={MESSAGES.mcp.runnerTitle}>
      <Form form={form} layout="vertical">
        <Form.Item label={MESSAGES.mcp.runnerToolLabel}>
          <Select
            data-testid="mcp-runner-tool"
            value={selectedName === '' ? undefined : selectedName}
            placeholder={MESSAGES.mcp.runnerToolPlaceholder}
            style={{ width: 360, maxWidth: '100%' }}
            options={tools.map((tool) => ({ value: tool.name, label: tool.name }))}
            onChange={handleToolChange}
          />
        </Form.Item>

        {selectedTool !== null && (
          <>
            {fields.map((field) => (
              <FormField
                key={field.name}
                field={field}
              />
            ))}
            <Space>
              <Button
                type="primary"
                onClick={handleCall}
                loading={outcome.kind === 'calling'}
              >
                {MESSAGES.mcp.runnerCallButton}
              </Button>
            </Space>
          </>
        )}
      </Form>

      {outcome.kind === 'done' && (
        <Space direction="vertical" style={{ width: '100%' }} size={8}>
          <Typography.Text strong>{MESSAGES.mcp.runnerResultTitle}</Typography.Text>
          {outcome.isError && <Alert type="error" showIcon message={MESSAGES.mcp.runnerResultError} data-testid="mcp-runner-result-error" />}
          <pre
            data-testid="mcp-runner-result"
            className={outcome.isError ? 'mcp-result-pre mcp-result-pre-error' : 'mcp-result-pre'}
            style={{
              margin: 0, padding: 12, borderRadius: 10,
              background: 'var(--kb-color-bg)',
              border: '1px solid ' + (outcome.isError ? 'var(--kb-color-danger)' : 'var(--kb-color-border)'),
              maxHeight: 360, overflow: 'auto',
              fontSize: 13, whiteSpace: 'pre-wrap', wordBreak: 'break-all',
            }}
          >
            {outcome.display}
          </pre>
        </Space>
      )}
      {outcome.kind === 'failed' && (
        <Alert role="alert" type="error" showIcon message={MESSAGES.mcp.runnerCallFailed} description={outcome.errorText} style={{ marginTop: 16 }} />
      )}
      {outcome.kind === 'calling' && <Spin style={{ display: 'block', margin: '16px auto' }} />}
    </Card>
  )
}

/** 结果展示文本：可解析为 JSON 则美化输出，否则原样（16.12 JSON 美化展示）。 */
function toDisplayJson(text: string): string {
  try {
    return JSON.stringify(JSON.parse(text), null, 2)
  } catch {
    return text
  }
}
