import { fetchEventSource } from '@microsoft/fetch-event-source'
import { generateId } from '@/shared/id/generateId'

/** 7.7 sources 事件里的引用来源对象。documentExists 仅消息引用携带（F2），实时流缺省视为存在。
 * 16.11：categoryName 为引用所属知识库名称（实时流必带；历史消息引用可能为 null）。 */
export interface ChatCitation {
  rank: number
  chunkId: string
  documentId: string
  documentTitle: string
  categoryName?: string | null
  chunkIndex: number
  content: string
  similarity: number
  documentExists?: boolean
}

/** 7.7 done 事件里的用量。 */
export interface ChatUsage {
  promptTokens: number
  completionTokens: number
}

/**
 * 9.5 SSE 客户端：POST 发送问题，按 7.7 事件名分发（sources、delta、done、error）。
 * 提问是写操作，onerror 抛出异常阻止库自动重连；停止按钮通过 AbortController 中断。
 */
export interface ChatStreamHandlers {
  onSources: (sources: readonly ChatCitation[]) => void
  onDelta: (text: string, messageId: string | null) => void
  onDone: (usage: ChatUsage | null) => void
  onError: (message: string) => void
}

/** 事件 data 是单行 JSON；解析失败按 null 处理（协议容错，后续按分支忽略）。 */
function parseEventJson(raw: string | null | undefined): unknown {
  if (!raw) {
    return null
  }
  try {
    return JSON.parse(raw)
  } catch {
    return null
  }
}

function asRecord(value: unknown): Record<string, unknown> | null {
  return typeof value === 'object' && value !== null ? (value as Record<string, unknown>) : null
}

function toCitations(value: unknown): ChatCitation[] {
  if (!Array.isArray(value)) {
    return []
  }
  const citations: ChatCitation[] = []
  for (const entry of value) {
    const record = asRecord(entry)
    if (
      record !== null &&
      typeof record.rank === 'number' &&
      typeof record.chunkId === 'string' &&
      typeof record.documentId === 'string' &&
      typeof record.documentTitle === 'string' &&
      typeof record.chunkIndex === 'number' &&
      typeof record.content === 'string' &&
      typeof record.similarity === 'number'
    ) {
      citations.push({
        rank: record.rank,
        chunkId: record.chunkId,
        documentId: record.documentId,
        documentTitle: record.documentTitle,
        categoryName: typeof record.categoryName === 'string' ? record.categoryName : null,
        chunkIndex: record.chunkIndex,
        content: record.content,
        similarity: record.similarity,
        documentExists: record.documentExists !== false,
      })
    }
  }
  return citations
}

function toUsage(value: unknown): ChatUsage | null {
  const record = asRecord(value)
  if (record === null || typeof record.promptTokens !== 'number' || typeof record.completionTokens !== 'number') {
    return null
  }
  return { promptTokens: record.promptTokens, completionTokens: record.completionTokens }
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
      'X-Request-Id': generateId(),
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
      const record = asRecord(parseEventJson(event.data))
      if (event.event === 'sources') {
        handlers.onSources(toCitations(record?.sources))
      } else if (event.event === 'delta') {
        if (record !== null && typeof record.text === 'string') {
          const messageId = typeof record.messageId === 'string' ? record.messageId : null
          handlers.onDelta(record.text, messageId)
        }
      } else if (event.event === 'done') {
        handlers.onDone(toUsage(record?.usage))
      } else if (event.event === 'error') {
        handlers.onError(typeof record?.message === 'string' ? record.message : '对话失败')
      }
    },
    onerror(err) {
      throw err
    },
  })
}
