import { useCallback, useEffect, useRef } from 'react'
import { createSession, deleteSession as apiDeleteSession } from './api'
import { useChatStore } from './chatStore'
import { streamChat } from '@/shared/sse/useChatStream'
import { generateId } from '@/shared/id/generateId'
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
    const assistantId = generateId()
    store.beginAssistant(assistantId)
    // done/error 事件已收尾的标记：aborted 的兜底收尾只在没有任何事件收尾时补位，
    // 不覆盖已落地的 usage / 错误状态
    let settled = false
    try {
      const existingSid = store.sessionId
      const sid = existingSid ?? (await createSession(selectedCategoryIds)).id
      if (existingSid === null) {
        store.startSession(sid)
      }
      await streamChat(
        { sessionId: sid, question },
        {
          onSources: (sources, timeFilter) => store.setSources(sources, timeFilter),
          onDelta: (text, messageId) => {
            const targetId = messageId ?? assistantId
            store.appendDelta(targetId, text)
          },
          onDone: (usage) => {
            settled = true
            store.finishAssistant(assistantId, usage)
          },
          onError: (message) => {
            settled = true
            store.failAssistant(assistantId, message)
          },
        },
        controller.signal,
      )
    } catch (error) {
      // 停止按钮触发的是主动断开：按完成收尾；其余错误在气泡内显示并提供重试
      if (controller.signal.aborted) {
        settled = true
        store.finishAssistant(assistantId, null)
      } else {
        const message = error instanceof ApiError ? error.message : MESSAGES.chat.streamFailed
        store.failAssistant(assistantId, message)
      }
    } finally {
      // recheck-m5 缺陷修复（2026-12-07）：@microsoft/fetch-event-source 对外部 abort 是
      // 「静默 resolve」而不是 reject（其 fetch.js 对 signal 的 abort 调 dispose(); resolve()），
      // await 在这里正常返回、catch 永不进入——「正在生成」状态没有任何路径复位，界面卡死。
      // 收尾兜底放到 finally：无论正常结束、出错还是被中断，这里都复位状态；
      // 被中断时按完成收尾（已生成的部分内容保留在气泡里，不标失败）。
      sendingRef.current = false
      if (controller.signal.aborted && !settled) {
        store.finishAssistant(assistantId, null)
      }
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
