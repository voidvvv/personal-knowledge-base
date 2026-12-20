import { z } from 'zod'
import { request } from '@/shared/api/client'

export const historySchema = z.array(
  z.object({
    revision: z.number(),
    generation: z.number(),
    fileName: z.string().nullable(),
    size: z.number(),
    digest: z.string().nullable(),
    current: z.boolean(),
  }),
)

const resultSchema = z.object({ documentId: z.uuid(), revision: z.number(), state: z.string() })
type Snapshot = z.infer<typeof historySchema>[number]

export function fetchHistory(id: string, categoryId: string) {
  return request(historySchema, `/documents/${id}/revisions?categoryId=${categoryId}`)
}

export function submitRevision(
  id: string,
  categoryId: string,
  current: Snapshot,
  operation: string,
  input: File | number,
) {
  const params = new URLSearchParams({
    categoryId,
    baseline: String(current.revision),
    generation: String(current.generation),
    operation,
  })
  const path = '/documents/' + id + '/revisions'
  const target = typeof input === 'number' ? path + '/' + input + '/restore' : path
  const form = new FormData()
  if (typeof input !== 'number') form.append('file', input)
  return request(resultSchema, target + '?' + params, { method: 'POST', body: form })
}

export function cancelRevision(id: string, categoryId: string, operation: string) {
  return request(z.unknown(), `/documents/${id}/revisions/pending/${operation}/cancel?categoryId=${categoryId}`, {
    method: 'POST',
  })
}

export function revisionNotice(result: z.infer<typeof resultSchema>) {
  switch (result.state) {
    case 'PUBLISHED':
      return `已切换至 V${result.revision}`
    case 'UNCHANGED':
      return '内容相同，未生成新版本'
    case 'CANCELLED':
      return '更新已取消，原版本仍可用'
    case 'FAILED':
      return '更新失败，原版本仍可用'
    default:
      return '更新状态待确认，请查看文档版本'
  }
}
