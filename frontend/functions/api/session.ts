import { handleSession } from '../_lib/auth.ts'
import { configFromEnv } from '../_lib/config.ts'
import { clientIp } from '../_lib/http.ts'
import type { PagesContext } from '../_lib/types.ts'

/**
 * 同域登录会话端点：GET 状态 / POST 登录 / DELETE 退出。
 * Pages 只把本文件注册到精确路径 /api/session；其余 /api/* 由 [[path]].ts 返回 404。
 */
export async function onRequest(context: PagesContext): Promise<Response> {
  return handleSession(context.request, configFromEnv(context.env), clientIp(context.request))
}
