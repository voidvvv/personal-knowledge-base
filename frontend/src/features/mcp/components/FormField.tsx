import { Form, Input, InputNumber, Select, Switch, Typography } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { MONO_FONT_FAMILY } from '../mono'
import type { SchemaField } from '../schemaForm'

/** 按入参 schema 类型动态渲染控件：string/number/boolean/array(tags)；unsupported 只读提示。 */
export function FormField({ field }: { field: SchemaField }) {
  const testId = `mcp-runner-arg-${field.name}`
  const rules = field.required ? requiredRuleFor(field) : []
  const hint = field.description === '' ? undefined : field.description
  if (field.type === 'unsupported') {
    return (
      <FormSlot field={field}>
        <Typography.Text type="secondary">{MESSAGES.mcp.fieldUnsupported}</Typography.Text>
      </FormSlot>
    )
  }
  return (
    <FormSlot field={field} rules={rules}>
      {field.type === 'string' && <Input data-testid={testId} placeholder={hint} />}
      {field.type === 'number' && (
        <InputNumber data-testid={testId} style={{ width: 240 }} placeholder={hint} />
      )}
      {field.type === 'boolean' && <Switch data-testid={testId} />}
      {field.type === 'array' && (
        <Select
          data-testid={testId}
          mode="tags"
          open={false}
          tokenSeparators={[',']}
          placeholder={hint}
          style={{ width: '100%', maxWidth: 560 }}
        />
      )}
    </FormSlot>
  )
}

function FormSlot({ field, rules, children }: {
  field: SchemaField
  rules?: Array<Record<string, unknown>>
  children: React.ReactNode
}) {
  const hint = field.description === '' ? undefined : field.description
  return (
    <Form.Item
      name={field.type === 'unsupported' ? undefined : field.name}
      label={<MonoLabel text={field.name} />}
      extra={hint}
      rules={rules}
      valuePropName={field.type === 'boolean' ? 'checked' : 'value'}
      data-testid={`slot-${field.name}`}
    >
      {children}
    </Form.Item>
  )
}

function requiredRuleFor(field: SchemaField): Array<{ validator: (rule: unknown, value: unknown) => Promise<void> }> {
  return [{
    validator: (_rule: unknown, value: unknown): Promise<void> => {
      if (isRequiredValuePresent(field.type, value)) {
        return Promise.resolve()
      }
      return Promise.reject(new Error(requiredMessageFor(field)))
    },
  }]
}

function isRequiredValuePresent(type: SchemaField['type'], value: unknown): boolean {
  if (type === 'string') {
    return typeof value === 'string' && value.trim() !== ''
  }
  if (type === 'number') {
    return typeof value === 'number' && Number.isFinite(value)
  }
  if (type === 'array') {
    return Array.isArray(value) && value.length > 0
  }
  if (type === 'boolean') {
    return value === true
  }
  return false
}

function requiredMessageFor(field: SchemaField): string {
  if (field.type === 'string') {
    return MESSAGES.mcp.runnerArgRequiredString.replace('{name}', field.name)
  }
  if (field.type === 'number') {
    return MESSAGES.mcp.runnerArgRequiredNumber.replace('{name}', field.name)
  }
  if (field.type === 'array') {
    return MESSAGES.mcp.runnerArgRequiredArray.replace('{name}', field.name)
  }
  return MESSAGES.mcp.runnerArgRequiredString.replace('{name}', field.name)
}

function MonoLabel({ text }: { text: string }) {
  return <span style={{ fontFamily: MONO_FONT_FAMILY }}>{text}</span>
}
