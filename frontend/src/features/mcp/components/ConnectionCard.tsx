import { Alert, Button, Card, Form, Input } from 'antd'
import { useCallback, useState } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { LAST_ADDRESS_STORAGE_KEY, parseMcpAddress, type ParsedMcpAddress } from '../address'
import type { McpEndpoint } from '../client'
import { MONO_FONT_FAMILY } from '../mono'

/** 16.12 记住地址：只存地址（令牌不持久化）。 */
const MAX_SAVED_ADDRESS_LENGTH = 2000

export interface ConnectionCardProps {
  status: 'idle' | 'connecting' | 'connected' | 'error'
  errorText: string | null
  onConnect: (endpoint: McpEndpoint) => void
}

export function ConnectionCard({ status, errorText, onConnect }: ConnectionCardProps) {
  const [form] = Form.useForm()
  const [savedAddress] = useState(loadSavedAddress)

  const handleFinish = useCallback((values: { address?: string; token?: string }) => {
    const address = String(values.address ?? '').trim()
    const token = String(values.token ?? '')
    const parsed = parseMcpAddress(address)
    if (!parsed.ok) {
      return
    }
    window.localStorage.setItem(LAST_ADDRESS_STORAGE_KEY, address.slice(0, MAX_SAVED_ADDRESS_LENGTH))
    onConnect({ endpointUrl: parsed.endpointUrl, logsUrl: parsed.logsUrl, token })
  }, [onConnect])

  const addressValidator = useCallback((_rule: unknown, value: unknown): Promise<void> => {
    const parsed: ParsedMcpAddress = parseMcpAddress(String(value ?? ''))
    return parsed.ok
      ? Promise.resolve()
      : Promise.reject(new Error(parsed.errorText))
  }, [])

  return (
    <Card title={MESSAGES.mcp.connectCardTitle}>
      <Form
        form={form}
        layout="vertical"
        initialValues={{ address: savedAddress, token: '' }}
        onFinish={handleFinish}
      >
        <Form.Item
          name="address"
          label={MESSAGES.mcp.addressLabel}
          extra={savedAddress !== '' ? MESSAGES.mcp.addressRemembered : undefined}
          rules={[
            { required: true, whitespace: true, message: MESSAGES.mcp.addressEmpty },
            { validator: addressValidator },
          ]}
        >
          <Input data-testid="mcp-address" placeholder={MESSAGES.mcp.addressPlaceholder} style={{ fontFamily: MONO_FONT_FAMILY }} />
        </Form.Item>

        <Form.Item
          name="token"
          label={MESSAGES.mcp.tokenLabel}
          extra={MESSAGES.mcp.tokenNote}
          rules={[{ required: true, whitespace: true, message: MESSAGES.mcp.tokenRequired }]}
        >
          <Input.Password data-testid="mcp-token" placeholder={MESSAGES.mcp.tokenPlaceholder} />
        </Form.Item>

        <Button type="primary" htmlType="submit" loading={status === 'connecting'}>
          {status === 'connecting'
            ? MESSAGES.mcp.connecting
            : status === 'connected'
              ? MESSAGES.mcp.reconnectButton
              : MESSAGES.mcp.connectButton}
        </Button>
        {status === 'connected' && (
          <span style={{ marginLeft: 12 }}>
            <SoftBadge tone='success' text={MESSAGES.mcp.connectedTag} />
          </span>
        )}
      </Form>
      {status === 'error' && errorText !== null && (
        <Alert
          role="alert"
          type="error"
          showIcon
          title={MESSAGES.mcp.connectFailedTitle}
          description={errorText}
          style={{ marginTop: 16 }}
        />
      )}
    </Card>
  )
}

/** 16.12 记住地址：挂载时同步读一次 localStorage；坏值/超长忽略。 */
function loadSavedAddress(): string {
  const stored = window.localStorage.getItem(LAST_ADDRESS_STORAGE_KEY)
  if (stored === null) {
    return ''
  }
  return stored.slice(0, MAX_SAVED_ADDRESS_LENGTH)
}
