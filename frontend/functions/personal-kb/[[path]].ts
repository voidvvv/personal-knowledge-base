import { configFromEnv } from '../_lib/config.ts'
import { clientIp } from '../_lib/http.ts'
import { handleProxy } from '../_lib/proxy.ts'
import type { PagesContext } from '../_lib/types.ts'

/**
 * 私有后端同域代理：/personal-kb/api/v1/* → https://zhaoruixi.com/personal-kb/api/v1/*。
 * 登录会话是唯一入口；上游 Basic 凭据由 Cloudflare Secret 服务端注入。
 */
export async function onRequest(context: PagesContext): Promise<Response> {
  return handleProxy(
    context.request,
    configFromEnv(context.env),
    clientIp(context.request),
  )
}
