import { fetchEventSource } from '@microsoft/fetch-event-source'
import { notifyUnauthorized } from '@/shared/api/auth-events'
import { generateId } from '@/shared/id/generateId'

/** 7.7 sources 事件里的引用来源对象。documentExists 仅消息引用携带（F2），实时流缺省视为存在。
 * 16.11：categoryName 为引用所属知识库名称（实时流必带；历史消息引用可能为 null）。
 * 17.6.6：sourceType（UPLOAD/WEB/MEMO，老引用为 null）与 recordedAt（ISO 字符串，老引用为 null），
 * 引用面板据此标出「文档/备忘」与时间（FR-N6），空值按文档处理、不显示时间。 */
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
  fileState?: string | null
  fileRevision?: number | null
  fileCategory?: string | null
  sourceType?: string | null
  recordedAt?: string | null
  /** docs/05 §8：事件发生时间；老数据为空。 */
  occurredAt?: string | null
  facts?: ChatFact[]
  /** docs/05 §3：消息查询里标出这条召回资料是否在回答中被实际引用（实时流不带）。 */
  referenced?: boolean
}

/** docs/05 §2.4：检索来源附带的可见事实（已确认，带有效区间与证据）。 */
export interface ChatFact {
  factId: string
  subjectKey: string
  attributeKey: string
  valueType: string
  valueText: string
  validFrom: string
  validUntil: string | null
  recordedAt: string
  sourceRevision: number
  evidenceStart: number
  evidenceEnd: number | null
  evidenceText: string | null
}

/** 17.6.6 sources 事件的可选字段 timeFilter：解析出的时间点/范围（换算成世界时后的 ISO 字符串）。
 * docs/05 §2.5：status=FAILED 表示命中了时间词但解析失败（与「没有时间意图」区分）；
 * field 写明按记录时间还是业务有效时间筛。 */
export interface ChatTimeFilter {
  type: 'point' | 'range' | 'none'
  at: string | null
  from: string | null
  to: string | null
  field?: 'recorded' | 'valid' | 'event' | 'unknown'
  status?: 'OK' | 'FAILED'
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
  onSources: (sources: readonly ChatCitation[], timeFilter: ChatTimeFilter | null) => void
  onDelta: (text: string, messageId: string | null) => void
  onDone: (usage: ChatUsage | null) => void
  onError: (message: string) => void
  onRevoked?: () => void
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
        sourceType: typeof record.sourceType === 'string' ? record.sourceType : null,
        recordedAt: typeof record.recordedAt === 'string' ? record.recordedAt : null,
        occurredAt: typeof record.occurredAt === 'string' ? record.occurredAt : null,
        facts: toFacts(record.facts),
      })
    }
  }
  return citations
}

/** docs/05 §2.4：来源事实的边界校验；字段不全的项直接丢弃，不影响正文引用。 */
function toFacts(value: unknown): ChatFact[] {
  if (!Array.isArray(value)) {
    return []
  }
  const facts: ChatFact[] = []
  for (const entry of value) {
    const record = asRecord(entry)
    if (record === null || typeof record.factId !== 'string' || typeof record.valueText !== 'string'
      || typeof record.validFrom !== 'string' || typeof record.recordedAt !== 'string') {
      continue
    }
    facts.push({
      factId: record.factId,
      subjectKey: String(record.subjectKey ?? ''),
      attributeKey: String(record.attributeKey ?? ''),
      valueType: String(record.valueType ?? 'TEXT'),
      valueText: record.valueText,
      validFrom: record.validFrom,
      validUntil: typeof record.validUntil === 'string' ? record.validUntil : null,
      recordedAt: record.recordedAt,
      sourceRevision: typeof record.sourceRevision === 'number' ? record.sourceRevision : 0,
      evidenceStart: typeof record.evidenceStart === 'number' ? record.evidenceStart : 0,
      evidenceEnd: typeof record.evidenceEnd === 'number' ? record.evidenceEnd : null,
      evidenceText: typeof record.evidenceText === 'string' ? record.evidenceText : null,
    })
  }
  return facts
}

function toUsage(value: unknown): ChatUsage | null {
  const record = asRecord(value)
  if (record === null || typeof record.promptTokens !== 'number' || typeof record.completionTokens !== 'number') {
    return null
  }
  return { promptTokens: record.promptTokens, completionTokens: record.completionTokens }
}

/** 17.6.6 / docs/05 §2.5：timeFilter 校验（type 与对应的时刻/起止均为字符串或 null），
 * 不过按无时间过滤处理；status=FAILED 时 type 可以是 none（解析失败提示）。 */
function toTimeFilter(value: unknown): ChatTimeFilter | null {
  const record = asRecord(value)
  if (record === null) {
    return null
  }
  const type = record.type === 'point' || record.type === 'range' || record.type === 'none'
    ? record.type
    : null
  if (type === null) {
    return null
  }
  const asIsoOrNull = (input: unknown): string | null =>
    typeof input === 'string' ? input : null
  const field = record.field === 'recorded' || record.field === 'valid'
    || record.field === 'event' || record.field === 'unknown'
    ? record.field
    : undefined
  const status = record.status === 'OK' || record.status === 'FAILED' ? record.status : undefined
  return {
    type,
    at: asIsoOrNull(record.at),
    from: asIsoOrNull(record.from),
    to: asIsoOrNull(record.to),
    field,
    status,
  }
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
      'X-KB-Client': 'web',
    },
    body: JSON.stringify(body),
    openWhenHidden: true,
    signal,
    async onopen(response) {
      if (response.status === 401) {
        notifyUnauthorized()
      }
      if (!response.ok) {
        throw new Error(`请求失败（${response.status}）`)
      }
    },
    onmessage(event) {
      const record = asRecord(parseEventJson(event.data))
      if (event.event === 'sources') {
        handlers.onSources(toCitations(record?.sources), toTimeFilter(record?.timeFilter))
      } else if (event.event === 'delta') {
        if (record !== null && typeof record.text === 'string') {
          const messageId = typeof record.messageId === 'string' ? record.messageId : null
          handlers.onDelta(record.text, messageId)
        }
      } else if (event.event === 'done') {
        handlers.onDone(toUsage(record?.usage))
      } else if (event.event === 'error') {
        if (record?.code === 'FILE_SOURCE_REVOKED') handlers.onRevoked?.()
        handlers.onError(typeof record?.message === 'string' ? record.message : '对话失败')
      }
    },
    onerror(err) {
      throw err
    },
  })
}
