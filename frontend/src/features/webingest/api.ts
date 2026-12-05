import { request } from '@/shared/api/client'
import { webPageResultSchema } from './schemas'

/**
 * 7.6 网页采集 API：POST /api/v1/web-pages。200（未变化）/202（受理）统一形状。
 */
export async function submitWebPage(url: string, categoryId: string) {
  return request(webPageResultSchema, '/web-pages', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ url, categoryId }),
  })
}
