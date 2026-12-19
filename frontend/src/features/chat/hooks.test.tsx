import { act, renderHook, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/shared/api/client'
import { useChatStore } from './chatStore'
import { createSession } from './api'
import { useChatSession } from './hooks'

const streamMock = vi.fn()
const deleteMock = vi.fn(async () => undefined)

vi.mock('./api', () => ({
  createSession: vi.fn(async () => ({
    id: '3f2504e0-4f89-11d3-9a0c-0305e82c7777',
    categoryIds: ['cat-1'],
    title: '',
    createdAt: '',
    updatedAt: '',
  })),
  deleteSession: (...args: unknown[]) => deleteMock(...(args as [])),
}))

vi.mock('@/shared/sse/useChatStream', () => ({
  streamChat: (...args: unknown[]) => streamMock(...(args as [])),
}))

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason: Error) => void
  const promise = new Promise<T>((done, fail) => { resolve = done; reject = fail })
  return { promise, resolve, reject }
}

/** useChatSession：发送门控、停止、清空会话与错误分支。 */
describe('useChatSession', () => {
  beforeEach(() => {
    streamMock.mockReset()
    deleteMock.mockClear()
    useChatStore.getState().reset()
  })

  it('撤权清除本地回答和来源并阻止迟到片段', async () => {
    streamMock.mockImplementationOnce(async (_, handlers) => {
      handlers.onSources([{ documentId: 'doc', content: '原文' }], null)
      handlers.onDelta('敏感片段', 'answer')
      handlers.onRevoked()
      handlers.onDelta('迟到片段', 'answer')
      handlers.onError('其他错误')
    })
    const { result } = renderHook(() => useChatSession(['A']))
    await act(async () => { await result.current.send('问题') })
    expect(useChatStore.getState().messages).toEqual([])
    expect(useChatStore.getState().error).toContain('已失效')
    expect(useChatStore.getState().isStreaming).toBe(false)
  })

  it.each(['迟到成功', '迟到失败', '删除失败'])('停止建会话后立即重发，%s不影响新流', async outcome => {
    const old = deferred<Awaited<ReturnType<typeof createSession>>>()
    const cleanup = deferred<undefined>()
    const next = deferred<void>()
    const session = { id: 'new', categoryIds: ['A'], title: '', createdAt: '', updatedAt: '' }
    vi.mocked(createSession).mockReturnValueOnce(old.promise).mockResolvedValueOnce(session)
    streamMock.mockReturnValueOnce(next.promise)
    const { result } = renderHook(() => useChatSession(['A']))
    let first!: Promise<void>
    let second!: Promise<void>
    act(() => {
      first = result.current.send('旧问题')
      result.current.stop()
      expect(useChatStore.getState().isStreaming).toBe(false)
      second = result.current.send('新问题')
    })
    await waitFor(() => expect(streamMock).toHaveBeenCalledTimes(1))
    const [, handlers, signal] = streamMock.mock.calls[0]
    act(() => handlers.onDelta('部分', 'server-id'))
    const before = useChatStore.getState()
    expect(before.sessionId).toBe('new')
    expect(before.isStreaming).toBe(true)
    await act(async () => {
      if (outcome === '迟到失败') {
        old.reject(new Error('旧请求失败'))
      } else {
        deleteMock.mockReturnValueOnce(cleanup.promise)
        old.resolve({ ...session, id: 'old' })
      }
      await first
      if (outcome === '删除失败') cleanup.reject(new Error('旧会话已过期'))
      else cleanup.resolve(undefined)
    })
    if (outcome === '迟到失败') expect(deleteMock).not.toHaveBeenCalled()
    else expect(deleteMock).toHaveBeenCalledExactlyOnceWith('old')
    expect(useChatStore.getState()).toBe(before)
    expect(signal.aborted).toBe(false)
    expect(streamMock).toHaveBeenCalledTimes(1)
    expect(streamMock.mock.calls[0][0]).toEqual({ sessionId: 'new', question: '新问题' })
    act(() => result.current.stop())
    expect(signal.aborted).toBe(true)
    expect(useChatStore.getState().isStreaming).toBe(false)
    expect(useChatStore.getState().messages.at(-1)?.content).toBe('部分')
    next.resolve()
    await second
  })

  it('切库后旧会话清理和旧流回调不能改写新回答', async () => {
    const cleanup = deferred<undefined>()
    const old = deferred<void>()
    const next = deferred<void>()
    deleteMock.mockReturnValueOnce(cleanup.promise)
    streamMock.mockReturnValueOnce(old.promise).mockReturnValueOnce(next.promise)
    useChatStore.getState().startSession('A')
    const { result, rerender } = renderHook(id => useChatSession([id]), { initialProps: 'A' })
    let first!: Promise<void>
    let second!: Promise<void>
    act(() => { first = result.current.send('甲'); result.current.clearSession() })
    expect(deleteMock).toHaveBeenCalledWith('A')
    rerender('B')
    act(() => { second = result.current.send('乙') })
    await waitFor(() => expect(streamMock).toHaveBeenCalledTimes(2))
    const before = useChatStore.getState()
    const [, stale] = streamMock.mock.calls[0]
    await act(async () => {
      stale.onSources([], null)
      stale.onDelta('过期', null)
      stale.onError('过期')
      stale.onDone(null)
      cleanup.resolve(undefined)
      old.reject(new Error('已停止'))
      await first
    })
    expect(useChatStore.getState()).toBe(before)
    expect(before.isStreaming).toBe(true)
    await act(async () => {
      const [, current] = streamMock.mock.calls[1]
      current.onDelta('乙库回答', null)
      current.onDone(null)
      next.resolve()
      await second
    })
    expect(useChatStore.getState().messages.map(item => item.content)).toEqual(['乙', '乙库回答'])
    expect(useChatStore.getState().isStreaming).toBe(false)
  })

  it('离开后延迟创建的旧会话不能覆盖新会话或结束新流', async () => {
    let resolve!: (value: Awaited<ReturnType<typeof createSession>>) => void
    const promise = new Promise<Awaited<ReturnType<typeof createSession>>>(done => { resolve = done })
    vi.mocked(createSession).mockReturnValueOnce(promise)
    const old = renderHook(() => useChatSession(['A']))
    let send!: Promise<void>
    act(() => { send = old.result.current.send('甲库') })
    old.unmount()
    const chat = useChatStore.getState()
    expect(useChatStore.getState().isStreaming).toBe(false)
    chat.reset()
    chat.startSession('B')
    chat.appendUserMessage('乙库')
    chat.beginAssistant('new')
    resolve({ id: 'late', categoryIds: ['A'], title: '', createdAt: '', updatedAt: '' })
    await send
    expect(deleteMock).toHaveBeenCalledWith('late')
    expect(streamMock).not.toHaveBeenCalled()
    expect(useChatStore.getState().sessionId).toBe('B')
    expect(useChatStore.getState().isStreaming).toBe(true)
  })

  it('send_guardsAgainstReentrancyAndEmptyCategory', async () => {
    const { result } = renderHook(() => useChatSession([]))
    await act(async () => {
      await result.current.send('问题')
    })
    expect(streamMock).not.toHaveBeenCalled()
    expect(useChatStore.getState().messages).toHaveLength(0)
  })

  it('stop_finishesStreamingAssistant', async () => {
    streamMock.mockImplementation(async () => {
      await new Promise((_, reject) => {
        setTimeout(() => reject(new DOMException('aborted', 'AbortError')), 50)
      })
    })
    const { result } = renderHook(() => useChatSession(['cat-1']))
    act(() => {
      void result.current.send('问题')
    })
    await waitFor(() => expect(useChatStore.getState().isStreaming).toBe(true))
    act(() => {
      result.current.stop()
    })
    await waitFor(() => expect(useChatStore.getState().isStreaming).toBe(false))
    const assistant = useChatStore.getState().messages.find((m) => m.role === 'ASSISTANT')
    expect(assistant?.status).toBe('COMPLETE')
  })

  it('stop_midStreamSilentResolve_resetsStreamingAndKeepsPartial', async () => {
    // 复核缺陷（recheck-m5.md 第三节）的单元锁：@microsoft/fetch-event-source 对外部 abort
    // 是「静默 resolve」而非 reject（库源码 dispose(); resolve()）——修复前 await 正常返回、
    // catch 永不进入，isStreaming 没有任何路径复位，界面卡在生成态。
    // mock 按真库语义：先流出部分内容，stop() 触发 abort 后静默 resolve（不回调 onDone/onError）。
    streamMock.mockImplementation((...args: unknown[]) => {
      const signal = args[2] as AbortSignal
      const handlers = args[1] as { onDelta: (text: string, messageId: string | null) => void }
      return new Promise<void>((resolve) => {
        handlers.onDelta('部分回答', null)
        signal.addEventListener('abort', () => resolve())
      })
    })
    const { result } = renderHook(() => useChatSession(['cat-1']))
    act(() => {
      void result.current.send('第一问')
    })
    await waitFor(() => expect(useChatStore.getState().isStreaming).toBe(true))
    await waitFor(() => {
      const assistant = useChatStore.getState().messages.find((m) => m.role === 'ASSISTANT')
      expect(assistant?.content).toBe('部分回答')
    })
    act(() => {
      result.current.stop()
    })
    // 状态复位：停止后 isStreaming 必须回到 false（修复前永远卡 true）
    await waitFor(() => expect(useChatStore.getState().isStreaming).toBe(false))
    const assistant = useChatStore.getState().messages.find((m) => m.role === 'ASSISTANT')
    // 已生成的部分内容保留，按完成收尾（不标失败、无错误信息）
    expect(assistant?.status).toBe('COMPLETE')
    expect(assistant?.content).toBe('部分回答')
    expect(assistant?.errorMessage).toBeNull()

    // 停止后可以再次发送：新问题走完整流式（流式内容 + done），signal 是新的未中止的
    streamMock.mockImplementation((...args: unknown[]) => {
      const handlers = args[1] as {
        onDelta: (text: string, messageId: string | null) => void
        onDone: (usage: { promptTokens: number; completionTokens: number } | null) => void
      }
      return new Promise<void>((resolve) => {
        setTimeout(() => {
          handlers.onDelta('第二问回答', null)
          handlers.onDone({ promptTokens: 3, completionTokens: 2 })
          resolve()
        }, 10)
      })
    })
    await act(async () => {
      await result.current.send('第二问')
    })
    expect(streamMock).toHaveBeenCalledTimes(2)
    expect((streamMock.mock.calls[1][2] as AbortSignal).aborted).toBe(false)
    const assistants = useChatStore.getState().messages.filter((m) => m.role === 'ASSISTANT')
    expect(assistants).toHaveLength(2)
    expect(assistants[1].content).toBe('第二问回答')
    expect(assistants[1].status).toBe('COMPLETE')
    expect(useChatStore.getState().isStreaming).toBe(false)
  })

  it('clearSession_deletesSessionAndResetsStore', async () => {
    useChatStore.setState({ sessionId: '3f2504e0-4f89-11d3-9a0c-0305e82c7777' })
    const { result } = renderHook(() => useChatSession(['cat-1']))
    await act(async () => {
      await result.current.clearSession()
    })
    expect(deleteMock).toHaveBeenCalledWith('3f2504e0-4f89-11d3-9a0c-0305e82c7777')
    expect(useChatStore.getState().sessionId).toBeNull()
    expect(useChatStore.getState().messages).toHaveLength(0)
  })

  it('sendError_mapsApiError_toBubbleMessage', async () => {
    streamMock.mockRejectedValueOnce(new ApiError(502, 'LLM_UPSTREAM_ERROR', '对话模型服务暂时不可用', null, null))
    const { result } = renderHook(() => useChatSession(['cat-1']))
    await act(async () => {
      await result.current.send('问题')
    })
    const assistant = useChatStore.getState().messages.find((m) => m.role === 'ASSISTANT')
    expect(assistant?.status).toBe('ERROR')
    expect(assistant?.errorMessage).toBe('对话模型服务暂时不可用')
  })

  it('stop_thenResend_streamsNormally', async () => {
    // F1：停止后 controller 必须重建，否则后续每次发送都带着已 abort 的 signal
    streamMock.mockImplementation(() => {
      if (streamMock.mock.calls.length === 1) {
        return new Promise<void>((_, reject) => {
          setTimeout(() => reject(new DOMException('aborted', 'AbortError')), 20)
        })
      }
      return new Promise<void>((resolve) => {
        setTimeout(() => {
          const handlers = streamMock.mock.calls[1][1]
          handlers.onDelta('流式内容', null)
          handlers.onDone({ promptTokens: 10, completionTokens: 5 })
          resolve()
        }, 20)
      })
    })
    const { result } = renderHook(() => useChatSession(['cat-1']))
    act(() => {
      void result.current.send('第一问')
    })
    await waitFor(() => expect(useChatStore.getState().isStreaming).toBe(true))
    act(() => {
      result.current.stop()
    })
    await waitFor(() => expect(useChatStore.getState().isStreaming).toBe(false))
    act(() => {
      void result.current.send('第二问')
    })
    await waitFor(() => expect(useChatStore.getState().isStreaming).toBe(false))
    // 第二次发送的 signal 必须是新的、未中止的
    expect(streamMock).toHaveBeenCalledTimes(2)
    const secondSignal = streamMock.mock.calls[1][2] as AbortSignal
    expect(secondSignal.aborted).toBe(false)
    const assistants = useChatStore.getState().messages.filter((m) => m.role === 'ASSISTANT')
    expect(assistants).toHaveLength(2)
    expect(assistants[1].content).toBe('流式内容')
    expect(assistants[1].status).toBe('COMPLETE')
  })

  it('unmount_abortsActiveStream', async () => {
    // F4：组件卸载时中断进行中的流
    const signals: AbortSignal[] = []
    streamMock.mockImplementation((...args: unknown[]) => {
      const signal = args[2] as AbortSignal
      signals.push(signal)
      return new Promise<void>((_, reject) => {
        signal.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')))
      })
    })
    const { result, unmount } = renderHook(() => useChatSession(['cat-1']))
    act(() => {
      void result.current.send('问题')
    })
    await waitFor(() => expect(useChatStore.getState().isStreaming).toBe(true))
    unmount()
    await waitFor(() => expect(useChatStore.getState().isStreaming).toBe(false))
    expect(signals[0].aborted).toBe(true)
    const assistant = useChatStore.getState().messages.find((m) => m.role === 'ASSISTANT')
    expect(assistant?.status).toBe('COMPLETE')
  })
})
