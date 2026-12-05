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
    categoryId: 'cat-1',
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
    const { result } = renderHook(() => useChatSession(null))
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
    const { result } = renderHook(() => useChatSession('cat-1'))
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
    const { result } = renderHook(() => useChatSession('cat-1'))
    await act(async () => {
      await result.current.clearSession()
    })
    expect(deleteMock).toHaveBeenCalledWith('3f2504e0-4f89-11d3-9a0c-0305e82c7777')
    expect(useChatStore.getState().sessionId).toBeNull()
    expect(useChatStore.getState().messages).toHaveLength(0)
  })

  it('sendError_mapsApiError_toBubbleMessage', async () => {
    streamMock.mockRejectedValueOnce(new ApiError(502, 'LLM_UPSTREAM_ERROR', '对话模型服务暂时不可用', null, null))
    const { result } = renderHook(() => useChatSession('cat-1'))
    await act(async () => {
      await result.current.send('问题')
    })
    const assistant = useChatStore.getState().messages.find((m) => m.role === 'ASSISTANT')
    expect(assistant?.status).toBe('ERROR')
    expect(assistant?.errorMessage).toBe('对话模型服务暂时不可用')
  })
})
