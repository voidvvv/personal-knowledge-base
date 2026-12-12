import type { ZodType } from 'zod'
import { generateId } from '@/shared/id/generateId'
import { notifyUnauthorized } from './auth-events'
import { responseBodySchema } from './schemas'

/**
 * 9.5 API 客户端：统一响应体、错误与请求 ID 处理。
 * 所有请求经过这里；响应在边界用 Zod 校验后返回 data。
 */
export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly details: ReadonlyArray<{ field: string; message: string }> | null
  readonly requestId: string | null

  constructor(
    status: number,
    code: string,
    message: string,
    details: ReadonlyArray<{ field: string; message: string }> | null,
    requestId: string | null,
  ) {
    super(message)
    this.status = status
    this.code = code
    this.details = details
    this.requestId = requestId
  }
}

const API_PREFIX = '/api/v1'

export async function request<T>(
  schema: ZodType<T>,
  path: string,
  init?: RequestInit,
): Promise<T> {
  const base = import.meta.env.VITE_API_BASE_URL ?? ''
  const isFormData = init?.body instanceof FormData
  const response = await fetch(`${base}${API_PREFIX}${path}`, {
    ...init,
    headers: {
      // FormData 时由浏览器自动生成 multipart 边界，不能手动设置 Content-Type
      ...(!isFormData ? { 'Content-Type': 'application/json' } : {}),
      'X-Request-Id': generateId(),
      // 同域会话代理要求写请求带自定义头（防 CSRF）；GET 也带上以便日志关联。
      'X-KB-Client': 'web',
      ...init?.headers,
    },
  })
  if (response.status === 401) {
    notifyUnauthorized()
  }
  let body: unknown = null
  try {
    body = await response.json()
  } catch {
    // 响应体不是 JSON：按空体处理，走统一错误分支
  }
  const parsed = responseBodySchema.safeParse(body)
  if (!response.ok || !parsed.success || !parsed.data.success) {
    const data = parsed.success ? parsed.data : null
    throw new ApiError(
      response.status,
      data?.code ?? 'UNKNOWN',
      data?.message ?? `请求失败（${response.status}）`,
      data?.details ?? null,
      data?.requestId ?? null,
    )
  }
  return schema.parse(parsed.data.data)
}
