import { z } from 'zod'
import { request } from '@/shared/api/client'
import {
  chatSessionSchema,
  chatMessagePageSchema,
  chatMessageSchema,
  memoImageSummarySchema,
} from './schemas'

/**
 * 7.7/16.11 会话 API：categoryIds 为 1-10 个知识库 id 的数组。
 */
export async function createSession(categoryIds: string[], title?: string) {
  return request(chatSessionSchema, '/chat/sessions', {
    method: 'POST',
    body: JSON.stringify({ categoryIds, ...(title ? { title } : {}) }),
  })
}

export async function deleteSession(id: string): Promise<void> {
  await request(z.unknown(), `/chat/sessions/${id}`, { method: 'DELETE' })
}

/** 7.7 消息分页（供排障；界面刷新后不加载）。 */
export async function fetchMessages(sessionId: string, page = 1, limit = 20) {
  return request(chatMessagePageSchema, `/chat/sessions/${sessionId}/messages?page=${page}&limit=${limit}`)
}

/** 7.7 非流式入口（8.5 排障）。 */
export async function sendMessageNonStream(sessionId: string, question: string) {
  return request(chatMessageSchema, `/chat/sessions/${sessionId}/messages?stream=false`, {
    method: 'POST',
    body: JSON.stringify({ question }),
  })
}

/** FR-N6：只对 citation 里现存 MEMO id 懒加载的最小图片发现；已删备忘后端 404。 */
export async function fetchCitationImages(memoId: string) {
  return request(z.array(memoImageSummarySchema), `/memos/${memoId}/images`)
}

export interface SessionMessages {
  sessionId: string
}
