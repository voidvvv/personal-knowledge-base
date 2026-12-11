import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMock = vi.fn()
vi.mock('@/shared/api/client', () => ({
  ApiError: class ApiError extends Error {
    code = 'TEST'
  },
  request: (...args: unknown[]) => requestMock(...(args as [])),
}))

/** 7.7 会话 API 包装：路径、方法与请求体正确。 */
describe('chat api', () => {
  beforeEach(() => {
    requestMock.mockReset()
  })

  it('createSession_postsCategoryAndTitle', async () => {
    requestMock.mockResolvedValueOnce({ id: 's-1' })
    const { createSession } = await import('./api')
    await createSession(['cat-1'], '标题')
    expect(requestMock).toHaveBeenCalledWith(expect.anything(), '/chat/sessions', {
      method: 'POST',
      body: JSON.stringify({ categoryIds: ['cat-1'], title: '标题' }),
    })
  })

  it('createSession_omitsTitle_whenAbsent', async () => {
    requestMock.mockResolvedValueOnce({ id: 's-1' })
    const { createSession } = await import('./api')
    await createSession(['cat-1'])
    const call = requestMock.mock.calls[0]?.[2] as { body: string }
    expect(JSON.parse(call.body)).toEqual({ categoryIds: ['cat-1'] })
  })

  it('deleteSession_sendsDelete', async () => {
    const { deleteSession } = await import('./api')
    await deleteSession('s-1')
    expect(requestMock).toHaveBeenCalledWith(expect.anything(), '/chat/sessions/s-1', { method: 'DELETE' })
  })

  it('fetchMessages_buildsPaginationQuery', async () => {
    const { fetchMessages } = await import('./api')
    await fetchMessages('s-1', 2, 50)
    expect(requestMock).toHaveBeenCalledWith(expect.anything(), '/chat/sessions/s-1/messages?page=2&limit=50')
  })

  it('sendMessageNonStream_postsStreamFalse', async () => {
    const { sendMessageNonStream } = await import('./api')
    await sendMessageNonStream('s-1', '问题')
    expect(requestMock).toHaveBeenCalledWith(expect.anything(), '/chat/sessions/s-1/messages?stream=false', {
      method: 'POST',
      body: JSON.stringify({ question: '问题' }),
    })
  })

  it('fetchCitationImages_usesMinimalMemoImagesPath', async () => {
    requestMock.mockResolvedValueOnce([])
    const { fetchCitationImages } = await import('./api')
    const result = await fetchCitationImages('memo-1')
    expect(requestMock).toHaveBeenCalledWith(expect.anything(), '/memos/memo-1/images')
    expect(result).toEqual([])
  })
})
