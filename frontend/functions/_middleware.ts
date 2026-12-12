import type { PagesContext } from './_lib/types.ts'

/**
 * 全站安全响应头：所有页面与 API 都经过这里。
 * CSP 只加在 HTML 文档上（API/图片/下载不需要也不要套文档策略）。
 * script-src 保持 'self'：首帧主题脚本已外置为 /theme-init.js，不放开 inline。
 */
const CONTENT_SECURITY_POLICY = [
  "default-src 'self'",
  "base-uri 'self'",
  "object-src 'none'",
  "frame-ancestors 'none'",
  "form-action 'self'",
  "script-src 'self'",
  "style-src 'self' 'unsafe-inline'",
  "img-src 'self' data: blob:",
  "font-src 'self'",
  "connect-src 'self'",
  "manifest-src 'self'",
  "worker-src 'self'",
  "media-src 'self' blob:",
].join('; ')

const PERMISSIONS_POLICY = [
  'camera=()',
  'microphone=()',
  'geolocation=()',
  'payment=()',
  'usb=()',
  'serial=()',
].join(', ')

export async function onRequest(context: PagesContext): Promise<Response> {
  const response = await context.next()
  const headers = new Headers(response.headers)
  headers.set('X-Content-Type-Options', 'nosniff')
  headers.set('Referrer-Policy', 'no-referrer')
  headers.set('X-Frame-Options', 'DENY')
  headers.set('Permissions-Policy', PERMISSIONS_POLICY)
  headers.set('Cross-Origin-Opener-Policy', 'same-origin')
  headers.set('Cross-Origin-Resource-Policy', 'same-origin')
  headers.set('X-Robots-Tag', 'noindex, nofollow')
  headers.set('Strict-Transport-Security', 'max-age=31536000; includeSubDomains')
  const contentType = headers.get('Content-Type') ?? ''
  if (contentType.toLowerCase().includes('text/html')) {
    headers.set('Content-Security-Policy', CONTENT_SECURITY_POLICY)
  }
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers,
  })
}
