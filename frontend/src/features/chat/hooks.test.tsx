import { act, renderHook, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/shared/api/client'
import { useChatStore } from './chatStore'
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

/** useChatSession：发送门控、停止、清空会话与错误分支。 */
describe('useChatSession', () => {
  beforeEach(() => {
    streamMock.mockReset()
    deleteMock.mockClear()
    useChatStore.getState().reset()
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
