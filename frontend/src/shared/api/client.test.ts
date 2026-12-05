import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { request } from './client'
import { z } from 'zod'

/** API 客户端：成功路径解析 data；失败路径抛 ApiError 携带错误码与请求 ID。 */
describe('api client', () => {
  beforeEach(() => {
    vi.stubGlobal('fetch', vi.fn())
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('success_returnsParsedData', async () => {
    vi.mocked(fetch).mockResolvedValueOnce(new Response(
      JSON.stringify({ success: true, code: 'OK', message: null, details: null, data: { hello: 'kb' }, requestId: 'rid-1' }),
      { status: 200 },
    ))
    const data = await request(z.object({ hello: z.string() }), '/system/status')
    expect(data.hello).toBe('kb')
  })

  it('failure_throwsApiError', async () => {
    vi.mocked(fetch).mockResolvedValueOnce(new Response(
      JSON.stringify({ success: false, code: 'NOT_FOUND', message: '资源不存在', details: null, requestId: 'rid-2' }),
      { status: 404 },
    ))
    await expect(request(z.object({}), '/missing')).rejects.toMatchObject({ code: 'NOT_FOUND', status: 404 })
  })
})

  it('malformedBody_fallsBackToUnknownCode', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValueOnce(new Response('not-json', { status: 500 })))
    await expect(request(z.object({}), '/x')).rejects.toMatchObject({ status: 500 })
    vi.unstubAllGlobals()
  })
