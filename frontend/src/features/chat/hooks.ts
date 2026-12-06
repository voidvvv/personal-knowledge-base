import { useCallback, useEffect, useRef } from 'react'
import { createSession, deleteSession as apiDeleteSession } from './api'
import { useChatStore } from './chatStore'
import { streamChat } from '@/shared/sse/useChatStream'
import { ApiError } from '@/shared/api/client'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 9.3/16.11 会话流：首问以当前选中的知识库集合创建会话 → 发送 → 流式接收 →
 * 错误与重试 → 停止/清空。
 */
export function useChatSession(selectedCategoryIds: string[]) {
  const store = useChatStore()
  // F1（M4 评审）：controller 每次发送时新建——挂载时建一个、stop 后永不重建的写法
  // 会让后续发送一直带着已 abort 的 signal，全部立即失败
  const controllerRef = useRef<AbortController | null>(null)
  const sendingRef = useRef(false)

  const send = useCallback(async (question: string) => {
    if (selectedCategoryIds.length === 0 || store.isStreaming || sendingRef.current) {
      return
    }
    const controller = new AbortController()
    controllerRef.current = controller
    sendingRef.current = true
    store.setError(null)
    store.appendUserMessage(question)
    const assistantId = crypto.randomUUID()
    store.beginAssistant(assistantId)
    try {
      const existingSid = store.sessionId
      const sid = existingSid ?? (await createSession(selectedCategoryIds)).id
      if (existingSid === null) {
        store.startSession(sid)
      }
      await streamChat(
        { sessionId: sid, question },
        {
          onSources: (sources) => store.setSources(sources),
          onDelta: (text, messageId) => {
            const targetId = messageId ?? assistantId
            store.appendDelta(targetId, text)
          },
          onDone: (usage) => store.finishAssistant(assistantId, usage),
          onError: (message) => store.failAssistant(assistantId, message),
        },
        controller.signal,
      )
    } catch (error) {
      // 停止按钮触发的是主动断开：按完成收尾；其余错误在气泡内显示并提供重试
      if (controller.signal.aborted) {
        store.finishAssistant(assistantId, null)
      } else {
        const message = error instanceof ApiError ? error.message : MESSAGES.chat.streamFailed
        store.failAssistant(assistantId, message)
      }
    } finally {
      sendingRef.current = false
    }
  }, [selectedCategoryIds, store])

  const stop = useCallback(() => {
    controllerRef.current?.abort()
  }, [])

  const clearSession = useCallback(async () => {
    const sid = store.sessionId
    controllerRef.current?.abort()
    if (sid !== null) {
      try {
        await apiDeleteSession(sid)
      } catch {
        // 删除失败不影响继续使用（7.7）
      }
    }
    store.reset()
  }, [store])

  // F4（M4 评审）：组件卸载即中断进行中的流，不留悬挂的上游请求
  useEffect(() => () => controllerRef.current?.abort(), [])

  return { send, stop, clearSession }
}
