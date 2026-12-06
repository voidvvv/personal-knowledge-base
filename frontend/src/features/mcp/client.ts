import { MESSAGES } from '@/i18n/zh-CN'
import { describeHttpError, formatJsonRpcError } from './errors'

/**
 * 16.12 浏览器侧 MCP 客户端：每条 JSON-RPC 消息一个 POST，Accept 同时声明
 * application/json 与 text/event-stream；响应 JSON/SSE 双分支解析，通知的 202
 * 空响应按无内容处理；HTTP 状态与 JSON-RPC 错误转可读提示。
 */

export interface McpEndpoint {
  endpointUrl: string
  logsUrl: string
  token: string
}

export interface McpToolInfo {
  name: string
  description?: string
  inputSchema?: unknown
}

export interface McpLogRow {
  id: string
  tokenLabel: string
  toolName: string
  status: string
  durationMs: number
  errorCode: string | null
  errorMessage: string | null
  questionSnippet: string | null
  createdAt: string
}

export interface McpToolCallResult {
  isError: boolean
  text: string
}

export interface McpClientDeps {
  fetchImpl?: typeof fetch
}

export class McpClientError extends Error {
  readonly kind: 'network' | 'http' | 'protocol'
  readonly statusCode?: number

  constructor(kind: 'network' | 'http' | 'protocol', message: string, statusCode?: number) {
    super(message)
    this.name = 'McpClientError'
    this.kind = kind
    this.statusCode = statusCode
  }
}

const ACCEPT_HEADER = 'application/json, text/event-stream'

/** 创建客户端实例：闭包内维护 JSON-RPC 自增 id。 */
export function createMcpClient(endpoint: McpEndpoint, deps: McpClientDeps = {}): McpClient {
  const doFetch = deps.fetchImpl ?? fetch
  let nextId = 1

  async function sendRequest(method: string, params: unknown): Promise<unknown> {
    const id = nextId
    nextId += 1
    const response = await postRpc({ jsonrpc: '2.0', id, method, params })
    const parsed = await readRpcResponse(response, id)
    if (parsed === null || typeof parsed !== 'object') {
      return parsed
    }
    const record = parsed as { error?: { code: number; message: string } }
    if (record.error !== undefined) {
      throw new McpClientError('protocol', formatJsonRpcError(record.error.code, record.error.message), undefined)
    }
    const withResult = parsed as { result?: unknown }
    return withResult.result ?? null
  }

  async function postRpc(body: Record<string, unknown>): Promise<Response> {
    let response: Response
    try {
      response = await doFetch(endpoint.endpointUrl, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${endpoint.token}`,
          'Content-Type': 'application/json',
          Accept: ACCEPT_HEADER,
        },
        body: JSON.stringify(body),
      })
    } catch {
      throw new McpClientError('network', MESSAGES.mcp.errNetwork)
    }
    if (!response.ok) {
      throw new McpClientError('http', describeHttpError(response.status), response.status)
    }
    return response
  }

  async function notify(method: string): Promise<void> {
    await postRpc({ jsonrpc: '2.0', method })
    return
  }

  const client: McpClient = {
    initialize: () => sendRequest('initialize', INITIALIZE_PARAMS),
    notifyInitialized: () => notify('notifications/initialized'),
    listTools: async () => {
      const result = await sendRequest('tools/list', {})
      return toToolList(result)
    },
    callTool: async (name: string, args: Record<string, unknown>) => {
      const result = await sendRequest('tools/call', { name, arguments: args })
      return toCallResult(result)
    },
    fetchLogs: createLogsFetcher(endpoint, deps),
    connect: async () => {
      await client.initialize()
      await client.notifyInitialized()
      return client.listTools()
    },
  }
  return client
}

export interface McpClient {
  initialize(): Promise<unknown>
  notifyInitialized(): Promise<void>
  listTools(): Promise<McpToolInfo[]>
  connect(): Promise<McpToolInfo[]>
  callTool(name: string, args: Record<string, unknown>): Promise<McpToolCallResult>
  fetchLogs(limit?: number): Promise<McpLogRow[]>
}

const INITIALIZE_PARAMS = {
  protocolVersion: '2025-06-18',
  capabilities: {},
  clientInfo: { name: 'kb-mcp-admin', version: '0.1.0' },
}

/** 读响应体：SSE 分支取 data 行里的 JSON-RPC 响应；JSON 分支解析；202/空体按 null。 */
async function readRpcResponse(response: Response, id: number): Promise<unknown> {
  if (response.status === 202) {
    return null
  }
  const contentType = response.headers.get('content-type') ?? ''
  const bodyText = await response.text()
  if (bodyText === '') {
    return null
  }
  if (contentType.includes('text/event-stream')) {
    return extractSseRpcResponse(bodyText, id)
  }
  try {
    return JSON.parse(bodyText) as unknown
  } catch {
    throw new McpClientError('protocol', MESSAGES.mcp.errBadResponse)
  }
}

/** SSE 文本 → data 行 JSON → 找到匹配 id 的 JSON-RPC 响应。 */
export function extractSseRpcResponse(sseText: string, expectedId: number): unknown {
  const blocks = sseText.split(/\r?\n\r?\n/)
  const candidates: unknown[] = []
  for (const block of blocks) {
    const dataLines = block
      .split(/\r?\n/)
      .filter((line) => line.startsWith('data:'))
      .map((line) => line.slice(5).trim())
    if (dataLines.length === 0) {
      continue
    }
    try {
      candidates.push(JSON.parse(dataLines.join('\n')) as unknown)
    } catch {
      continue
    }
  }
  const matched = candidates.find((c) => isRpcResponseWithId(c, expectedId))
  if (matched === undefined) {
    throw new McpClientError('protocol', MESSAGES.mcp.errBadResponse)
  }
  return matched
}

function isRpcResponseWithId(candidate: unknown, expectedId: number): boolean {
  if (candidate === null || typeof candidate !== 'object') {
    return false
  }
  const record = candidate as { id?: unknown }
  return record.id === expectedId
}

function toToolList(result: unknown): McpToolInfo[] {
  if (result === null || typeof result !== 'object') {
    return []
  }
  const tools = (result as { tools?: unknown }).tools
  if (!Array.isArray(tools)) {
    return []
  }
  return tools.map((tool) => toToolInfo(tool))
}

function toToolInfo(tool: unknown): McpToolInfo {
  if (tool === null || typeof tool !== 'object') {
    return { name: '' }
  }
  const record = tool as Record<string, unknown>
  return {
    name: typeof record.name === 'string' ? record.name : '',
    description: typeof record.description === 'string' ? record.description : undefined,
    inputSchema: record.inputSchema,
  }
}

function toCallResult(result: unknown): McpToolCallResult {
  if (result === null || typeof result !== 'object') {
    return { isError: false, text: '' }
  }
  const record = result as { isError?: unknown; content?: unknown }
  return {
    isError: record.isError === true,
    text: extractContentText(record.content),
  }
}

function extractContentText(content: unknown): string {
  if (!Array.isArray(content)) {
    return ''
  }
  return content
    .filter((item): item is { text: string } =>
      item !== null && typeof item === 'object' && (item as { type?: unknown }).type === 'text')
    .map((item) => item.text)
    .join('\n')
}

export function createLogsFetcher(endpoint: McpEndpoint, deps: McpClientDeps = {}): (limit?: number) => Promise<McpLogRow[]> {
  const doFetch = deps.fetchImpl ?? fetch
  return async (limit = 100) => {
    let response: Response
    try {
      response = await doFetch(`${endpoint.logsUrl}?limit=${limit}`, {
        headers: { Authorization: `Bearer ${endpoint.token}`, Accept: 'application/json' },
      })
    } catch {
      throw new McpClientError('network', MESSAGES.mcp.errNetwork)
    }
    if (!response.ok) {
      throw new McpClientError('http', describeHttpError(response.status), response.status)
    }
    const bodyText = await response.text()
    if (bodyText === '') {
      throw new McpClientError('protocol', MESSAGES.mcp.errBadResponse)
    }
    let payload: unknown
    try {
      payload = JSON.parse(bodyText) as unknown
    } catch {
      throw new McpClientError('protocol', MESSAGES.mcp.errBadResponse)
    }
    return parseLogsPayload(payload)
  }
}

export function parseLogsPayload(payload: unknown): McpLogRow[] {
  if (payload === null || typeof payload !== 'object' || !Array.isArray((payload as { logs?: unknown }).logs)) {
    throw new McpClientError('protocol', MESSAGES.mcp.errBadResponse)
  }
  return (payload as { logs: unknown[] }).logs.map((row) => mapLogRow(row))
}

function mapLogRow(row: unknown): McpLogRow {
  const record = (row ?? {}) as Record<string, unknown>
  return {
    id: String(record.id ?? ''),
    tokenLabel: String(record.tokenLabel ?? ''),
    toolName: String(record.toolName ?? ''),
    status: String(record.status ?? ''),
    durationMs: Number(record.durationMs ?? 0),
    errorCode: record.errorCode === null || record.errorCode === undefined ? null : String(record.errorCode),
    errorMessage: record.errorMessage === null || record.errorMessage === undefined ? null : String(record.errorMessage),
    questionSnippet: record.questionSnippet === null || record.questionSnippet === undefined ? null : String(record.questionSnippet),
    createdAt: String(record.createdAt ?? ''),
  }
}
