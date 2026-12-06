import { describe, expect, it, vi } from 'vitest'
import { MESSAGES } from '@/i18n/zh-CN'
import { createMcpClient, McpClientError } from './client'

/** 16.12 协议客户端测试：JSON/SSE 双分支、202 通知、HTTP/JSON-RPC 错误 McpClientError。 */
describe('createMcpClient', () => {
  const ENDPOINT = {
    endpointUrl: 'http://localhost:8789/mcp',
    logsUrl: 'http://localhost:8789/admin/logs',
    token: 'token-under-test',
  }

  function fakeResponse(body: string, init: { status?: number; contentType?: string } = {}): Response {
    const status = init.status ?? 200
    const contentType = init.contentType ?? 'application/json'
    return {
      ok: status >= 200 && status < 300,
      status,
      headers: { get: (name: string) => (name.toLowerCase() === 'content-type' ? contentType : null) },
      text: async () => body,
    } as unknown as Response
  }

  function rpcResult(id: number, result: unknown): string {
    return JSON.stringify({ jsonrpc: '2.0', id, result })
  }

  function sseBody(id: number, result: unknown): string {
    return `event: message\r\ndata: ${rpcResult(id, result)}\r\n\r\n`
  }

  it('connect_jsonBranch_postsInitializeThenNotificationThenToolsList', async () => {
    const fetchImpl = vi.fn()
      .mockResolvedValueOnce(fakeResponse(rpcResult(1, { protocolVersion: '2025-06-18' })))
      .mockResolvedValueOnce(fakeResponse('', { status: 202 }))
      .mockResolvedValueOnce(fakeResponse(rpcResult(3, { tools: [{ name: 't1' }] })))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    const tools = await client.connect()
    expect(tools.map((tool) => tool.name)).toEqual(['t1'])
    const [initCall, notifyCall, listCall] = fetchImpl.mock.calls
    expect(initCall[0]).toBe('http://localhost:8789/mcp')
    expect(JSON.parse(String(initCall[1].body)).method).toBe('initialize')
    expect(JSON.parse(String(initCall[1].body)).params.protocolVersion).toBe('2025-06-18')
    expect(initCall[1].headers.Accept).toBe('application/json, text/event-stream')
    expect(initCall[1].headers.Authorization).toBe('Bearer token-under-test')
    expect(JSON.parse(String(notifyCall[1].body)).id).toBeUndefined()
    expect(JSON.parse(String(notifyCall[1].body)).method).toBe('notifications/initialized')
    expect(JSON.parse(String(listCall[1].body)).method).toBe('tools/list')
  })

  it('sseBranch_resolvesDataLinePayload', async () => {
    const fetchImpl = vi.fn()
      .mockResolvedValueOnce(fakeResponse(rpcResult(1, {})))
      .mockResolvedValueOnce(fakeResponse('', { status: 202 }))
      .mockResolvedValueOnce(fakeResponse(sseBody(2, { tools: [{ name: 'sse-tool' }] }), { contentType: 'text/event-stream' }))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    const tools = await client.connect()
    expect(tools.map((tool) => tool.name)).toEqual(['sse-tool'])
  })

  it('http401_mapsToReadableTokenMessage', async () => {
    const fetchImpl = vi.fn().mockResolvedValue(fakeResponse('{"error":"unauthorized"}', { status: 401 }))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    await expect(client.connect()).rejects.toThrow(MESSAGES.mcp.errTokenInvalid)
  })

  it('http403_mapsToReadableOriginMessage', async () => {
    const fetchImpl = vi.fn().mockResolvedValue(fakeResponse('', { status: 403 }))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    await expect(client.connect()).rejects.toThrow(MESSAGES.mcp.errOriginNotAllowed)
  })

  it('networkFailure_mapsToReadableNetworkMessage', async () => {
    const fetchImpl = vi.fn().mockRejectedValue(new TypeError('Failed to fetch'))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    await expect(client.connect()).rejects.toThrow(MESSAGES.mcp.errNetwork)
  })

  it('jsonRpcErrorResponse_throwsWithReadableMessage', async () => {
    const errorPayload = JSON.stringify({
      jsonrpc: '2.0', id: 1,
      error: { code: -32602, message: 'Input validation error: Invalid arguments for tool t: q: q 参数非法：必填' },
    })
    const fetchImpl = vi.fn().mockResolvedValue(fakeResponse(errorPayload))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    const error = await client.initialize().catch((e: unknown) => e)
    expect(error).toBeInstanceOf(McpClientError)
    expect((error as McpClientError).kind).toBe('protocol')
    expect((error as McpClientError).message).toContain('参数非法')
  })

  it('callTool_postsNameAndArguments_returnsResult', async () => {
    const resultPayload = {
      content: [{ type: 'text', text: '{"knowledgeBases":[],"count":0}' }],
      isError: false,
    }
    const fetchImpl = vi.fn().mockResolvedValue(fakeResponse(rpcResult(1, resultPayload)))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    const result = await client.callTool('list_knowledge_bases', {})
    expect(result.isError).toBe(false)
    expect(result.text).toContain('knowledgeBases')
    const call = fetchImpl.mock.calls[0]
    expect(call[0]).toBe('http://localhost:8789/mcp')
    const body = JSON.parse(String(call[1].body))
    expect(body.method).toBe('tools/call')
    expect(body.params.name).toBe('list_knowledge_bases')
  })

  it('fetchLogs_getsWithTokenAndMapsRows', async () => {
    const payload = {
      logs: [{
        id: '1', tokenLabel: 'm4-e2e', toolName: 'list_knowledge_bases', status: 'OK',
        durationMs: 12, errorCode: null, errorMessage: null, questionSnippet: null,
        createdAt: '2026-12-07T00:00:00Z',
      }],
      count: 1,
    }
    const fetchImpl = vi.fn().mockResolvedValue(fakeResponse(JSON.stringify(payload)))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    const rows = await client.fetchLogs(100)
    expect(rows).toHaveLength(1)
    expect(rows[0].tokenLabel).toBe('m4-e2e')
    expect(rows[0].durationMs).toBe(12)
    const call = fetchImpl.mock.calls[0]
    expect(call[0]).toBe('http://localhost:8789/admin/logs?limit=100')
    expect(call[1].headers.Authorization).toBe('Bearer token-under-test')
  })

  it('fetchLogs_httpFailure_mapsReadableMessage', async () => {
    const fetchImpl = vi.fn().mockResolvedValue(fakeResponse('', { status: 401 }))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    await expect(client.fetchLogs()).rejects.toThrow(MESSAGES.mcp.errTokenInvalid)
  })

  it('fetchLogs_malformedPayload_mapsReadableMessage', async () => {
    const fetchImpl = vi.fn().mockResolvedValue(fakeResponse('{"logs":"not-an-array"}'))
    const client = createMcpClient(ENDPOINT, { fetchImpl: fetchImpl as unknown as typeof fetch })
    await expect(client.fetchLogs()).rejects.toThrow(MESSAGES.mcp.errBadResponse)
  })
})
