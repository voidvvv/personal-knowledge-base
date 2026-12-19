import { QueryClient } from '@tanstack/react-query'
import { expect, it } from 'vitest'
import { useChatStore } from '@/features/chat/chatStore'
import { evictFileData } from './evictFileData'

it('删除文件后清理当前回答、历史和迟到的块请求，保留无关文件', async () => {
  const cache = new QueryClient()
  const chat = useChatStore.getState()
  chat.reset()
  chat.beginAssistant('answer')
  chat.setSources([{
    documentId: 'file', documentTitle: '手册', chunkId: 'c', rank: 1, chunkIndex: 0, content: '引用', similarity: 1,
  }], null)
  chat.appendDelta('answer', '临时正文')
  cache.setQueryData(['document', 'other'], '无关文件')
  cache.setQueryData(['revisions', 'category', 'file'], '历史')
  let resolve!: (value: string) => void
  const late = cache.fetchQuery({
    queryKey: ['chunks', 'file'], queryFn: () => new Promise<string>(done => { resolve = done }),
  }).catch(() => undefined)
  evictFileData(cache, 'file')
  resolve('迟到块')
  await late
  expect(cache.getQueryData(['chunks', 'file'])).toBeUndefined()
  expect(cache.getQueryData(['revisions', 'category', 'file'])).toBeUndefined()
  expect(cache.getQueryData(['document', 'other'])).toBe('无关文件')
  expect(useChatStore.getState().messages).toEqual([])
  chat.reset()
})
