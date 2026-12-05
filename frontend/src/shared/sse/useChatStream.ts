import { fetchEventSource } from '@microsoft/fetch-event-source'

/**
 * 9.5 SSE 客户端：POST 发送问题，按 7.7 事件名分发。
 * 提问是写操作，onerror 抛出异常阻止库自动重连；停止按钮通过 AbortController。
 */
export interface ChatStreamHandlers {
  onDelta: (delta: string) => void
  onComplete: () => void
  onError: (message: string) => void
}

export async function streamChat(
  body: { sessionId: string; question: string },
  handlers: ChatStreamHandlers,
  signal: AbortSignal,
): Promise<void> {

  const base = import.meta.env.VITE_API_BASE_URL ?? ''
  await fetchEventSource(`${base}/api/v1/chat/sessions/${body.sessionId}/messages`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
      'X-Request-Id': crypto.randomUUID(),
    },
    body: JSON.stringify(body),
    openWhenHidden: true,
    signal,
    async onopen(response) {
      if (!response.ok) {
        throw new Error(`请求失败（${response.status}）`)
      }
    },
    onmessage(event) {
      if (event.event === 'delta') {
        handlers.onDelta(event.data ?? '')
      } else if (event.event === 'complete') {
        handlers.onComplete()
      } else if (event.event === 'error') {
        handlers.onError(event.data ?? '对话失败')
      }
    },
    onerror(err) {
      throw err
    },
  })
}
