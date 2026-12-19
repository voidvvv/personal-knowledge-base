import { useCallback, useEffect, useRef } from 'react'
import { createSession, deleteSession as apiDeleteSession } from './api'
import { useChatStore } from './chatStore'
import { streamChat } from '@/shared/sse/useChatStream'
import { generateId } from '@/shared/id/generateId'
import { ApiError } from '@/shared/api/client'
import { MESSAGES } from '@/i18n/zh-CN'

// 清理不阻塞换库，完成或失败时都不再改动本地会话。
async function discardSession(id: string) {
  try {
    await apiDeleteSession(id)
  } catch {
    // 删除失败不影响继续使用（7.7）
  }
}

/**
 * 9.3/16.11 会话流：首问以当前选中的知识库集合创建会话 → 发送 → 流式接收 →
 * 错误与重试 → 停止/清空。
 */
export function useChatSession(selectedCategoryIds: string[]) {
  const store = useChatStore()
  // F1（M4 评审）：controller 每次发送时新建——挂载时建一个、stop 后永不重建的写法
  // 会让后续发送一直带着已 abort 的 signal，全部立即失败
  const controllerRef = useRef<AbortController | null>(null)

  const send = useCallback(async (question: string) => {
    if (selectedCategoryIds.length === 0 || useChatStore.getState().isStreaming || controllerRef.current) {
      return
    }
    const controller = new AbortController()
    controllerRef.current = controller
    store.setError(null)
    store.appendUserMessage(question)
    const assistantId = generateId()
    store.beginAssistant(assistantId)
    try {
      const existingSid = useChatStore.getState().sessionId
      const sid = existingSid ?? (await createSession(selectedCategoryIds)).id
      if (controller.signal.aborted) {
        if (existingSid === null) void discardSession(sid)
        return
      }
      if (existingSid === null) {
        store.startSession(sid)
      }
      await streamChat(
        { sessionId: sid, question },
        {
          onSources: (sources, timeFilter) => { if (!controller.signal.aborted) store.setSources(sources, timeFilter) },
          onDelta: (text, messageId) => {
            if (controller.signal.aborted) return
            const targetId = messageId ?? assistantId
            store.appendDelta(targetId, text)
          },
          onDone: (usage) => {
            if (controller.signal.aborted) return
            store.finishAssistant(assistantId, usage)
          },
          onRevoked: () => {
            if (controller.signal.aborted) return
            controller.abort()
            store.reset()
            store.setError('文件引用已失效，已清除临时回答')
          },
          onError: (message) => {
            if (controller.signal.aborted) return
            store.failAssistant(assistantId, message)
          },
        },
        controller.signal,
      )
    } catch (error) {
      // 停止按钮触发的是主动断开：按完成收尾；其余错误在气泡内显示并提供重试
      if (!controller.signal.aborted) {
        const message = error instanceof ApiError ? error.message : MESSAGES.chat.streamFailed
        store.failAssistant(assistantId, message)
      }
    } finally {
      // 停止后可立即重发，旧请求的 finally 只能释放自己的发送锁。
      if (controllerRef.current === controller) controllerRef.current = null
    }
  }, [selectedCategoryIds, store])

  // 建会话可能仍在等待响应。同步释放发送锁和气泡，迟到的会话只做删除。
  const stop = useCallback(() => {
    const controller = controllerRef.current
    if (!controller) return
    controllerRef.current = null
    controller.abort()
    const chat = useChatStore.getState()
    const pending = chat.messages.find(item => item.status === 'STREAMING')
    if (pending) chat.finishAssistant(pending.id, null)
  }, [])

  const clearSession = useCallback(() => {
    const chat = useChatStore.getState()
    stop()
    chat.reset()
    if (chat.sessionId !== null) void discardSession(chat.sessionId)
  }, [stop])

  useEffect(() => stop, [stop])

  return { send, stop, clearSession }
}
