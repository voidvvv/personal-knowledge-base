import { jsonResponse } from '../_lib/http.ts'
import type { PagesContext } from '../_lib/types.ts'

/** 未注册的 /api/* 一律 404，避免被 SPA 回退成首页或被误当成代理入口。 */
export async function onRequest(_context: PagesContext): Promise<Response> {
  void _context
  return jsonResponse(404, {
    success: false,
    code: 'NOT_FOUND',
    message: '接口不存在',
  })
}
