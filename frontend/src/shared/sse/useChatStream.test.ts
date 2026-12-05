import { afterEach, describe, expect, it, vi } from 'vitest'
import { streamChat } from './useChatStream'
import type { ChatUsage } from './useChatStream'

function sseResponse(events: string[]): Response {
  const stream = new ReadableStream({
    start(controller) {
      controller.enqueue(new TextEncoder().encode(events.join('')))
      controller.close()
    },
  })
  return new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } })
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('streamChat dispatches 7.7 events', () => {
  it('sources_delta_done_dispatchedInOrder', async () => {
    const calls: string[] = []
    let usage: ChatUsage | null = null
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(sseResponse([
      'event: sources\n',
      'data: {"sources":[{"rank":1,"chunkId":"c1","documentId":"d1","documentTitle":"入职指南","chunkIndex":3,"content":"切片正文","similarity":0.82}]}\n\n',
      'event: delta\n',
      'data: {"messageId":"m1","text":"根据入职指南"}\n\n',
      'event: delta\n',
      'data: {"messageId":"m1","text":"，试用期"}\n\n',
      'event: done\n',
      'data: {"messageId":"m1","finishReason":"stop","truncated":false,"usage":{"promptTokens":1834,"completionTokens":212}}\n\n',
    ])))
    await streamChat(
      { sessionId: 's1', question: 'q1' },
      {
        onSources: (sources) => calls.push(`sources:${sources.length}:${sources[0]?.documentTitle ?? ''}`),
        onDelta: (text) => calls.push(`delta:${text}`),
        onDone: (u) => {
          usage = u
          calls.push('done')
        },
        onError: () => calls.push('error'),
      },
      new AbortController().signal,
    )
    expect(calls).toEqual(['sources:1:入职指南', 'delta:根据入职指南', 'delta:，试用期', 'done'])
    expect(usage).toEqual({ promptTokens: 1834, completionTokens: 212 })
  })

  it('sourcesEvent_emptyArray_dispatchesEmptySources', async () => {
    const batches: number[] = []
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(sseResponse([
      'event: sources\n',
      'data: {"sources":[]}\n\n',
    ])))
    await streamChat(
      { sessionId: 's1', question: 'q' },
      {
        onSources: (sources) => batches.push(sources.length),
        onDelta: () => undefined,
        onDone: () => undefined,
        onError: () => undefined,
      },
      new AbortController().signal,
    )
    expect(batches).toEqual([0])
  })

  it('deltaEvent_malformedData_isIgnored', async () => {
    const deltas: string[] = []
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(sseResponse([
      'event: delta\n',
      'data: not-json\n\n',
    ])))
    await streamChat(
      { sessionId: 's1', question: 'q' },
      {
        onSources: () => undefined,
        onDelta: (text) => deltas.push(text),
        onDone: () => undefined,
        onError: () => undefined,
      },
      new AbortController().signal,
    )
    expect(deltas).toEqual([])
  })

  it('errorEvent_jsonMessage_invokesOnErrorWithMessage', async () => {
    const errors: string[] = []
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(sseResponse([
      'event: error\n',
      'data: {"code":"LLM_UPSTREAM_ERROR","message":"对话模型服务暂时不可用"}\n\n',
    ])))
    await streamChat(
      { sessionId: 's1', question: 'q' },
      {
        onSources: () => undefined,
        onDelta: () => undefined,
        onDone: () => undefined,
        onError: (message) => errors.push(message),
      },
      new AbortController().signal,
    )
    expect(errors).toEqual(['对话模型服务暂时不可用'])
  })

  it('errorEvent_nonJsonData_fallsBackToDefaultMessage', async () => {
    const errors: string[] = []
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(sseResponse([
      'event: error\n',
      'data: not-json\n\n',
    ])))
    await streamChat(
      { sessionId: 's1', question: 'q' },
      {
        onSources: () => undefined,
        onDelta: () => undefined,
        onDone: () => undefined,
        onError: (message) => errors.push(message),
      },
      new AbortController().signal,
    )
    expect(errors).toEqual(['对话失败'])
  })

  it('nonOkResponse_rejectsWithError', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(null, { status: 503 })))
    await expect(
      streamChat(
        { sessionId: 's1', question: 'q' },
        { onSources: () => undefined, onDelta: () => undefined, onDone: () => undefined, onError: () => undefined },
        new AbortController().signal,
      ),
    ).rejects.toThrow('503')
  })
})
