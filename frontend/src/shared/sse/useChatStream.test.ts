import { describe, expect, it, vi } from 'vitest'
import { streamChat } from './useChatStream'

function sseResponse(events: string[]): Response {
  const stream = new ReadableStream({
    start(controller) {
      controller.enqueue(new TextEncoder().encode(events.join('')))
      controller.close()
    },
  })
  return new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } })
}

describe('streamChat', () => {
  it('dispatchesDeltaAndComplete', async () => {
    const deltas: string[] = []
    let isComplete = false
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(sseResponse([
      'event: delta\n',
      'data: 你好\n\n',
      'event: complete\n',
      'data: {}\n\n',
    ])))
    await streamChat(
      { sessionId: 's1', question: 'q1' },
      {
        onDelta: (d) => deltas.push(d),
        onComplete: () => {
          isComplete = true
        },
        onError: () => {
          throw new Error('不应出错')
        },
      },
      new AbortController().signal,
    )
    expect(deltas).toEqual(['你好'])
    expect(isComplete).toBe(true)
  })
})

describe('streamChat error paths', () => {
  it('nonOkResponse_rejectsWithError', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response(null, { status: 503 })))
    await expect(
      streamChat(
        { sessionId: 's1', question: 'q' },
        { onDelta: () => undefined, onComplete: () => undefined, onError: () => undefined },
        new AbortController().signal,
      ),
    ).rejects.toThrow('503')
    vi.unstubAllGlobals()
  })

  it('errorEvent_invokesOnError', async () => {
    const errors: string[] = []
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(
      sseResponse(['event: error\n', 'data: 上游错误\n\n']),
    ))
    await streamChat(
      { sessionId: 's1', question: 'q' },
      { onDelta: () => undefined, onComplete: () => undefined, onError: (m) => errors.push(m) },
      new AbortController().signal,
    )
    expect(errors).toEqual(['上游错误'])
    vi.unstubAllGlobals()
  })
})
