import { useCallback, useEffect, useRef, useState } from 'react'

/** 02·19.7 第 5 项：确认后 5 秒才发 DELETE；5 秒是起点值。 */
export const DELETE_UNDO_MS = 5000

export interface UseDelayedDeleteOptions {
  /** 定时器到点才调用；页面在这之前卸载则不会调用。 */
  onDelete: (id: string) => void
  delayMs?: number
}

/**
 * 删除确认后的 5 秒撤销窗口（D67 / 19.7）。
 * - 确认只启动定时器，不发请求；点撤销清定时器；
 * - 到点才调用一次 onDelete；
 * - 组件卸载（关页面/换路由）清定时器，请求不发——错在“没删成”这一边，不丢数据。
 */
export function useDelayedDelete({ onDelete, delayMs = DELETE_UNDO_MS }: UseDelayedDeleteOptions) {
  const [pendingId, setPendingId] = useState<string | null>(null)
  const timerRef = useRef<number | null>(null)
  const onDeleteRef = useRef(onDelete)

  useEffect(() => {
    onDeleteRef.current = onDelete
  }, [onDelete])

  const clearTimer = useCallback(() => {
    if (timerRef.current !== null) {
      window.clearTimeout(timerRef.current)
      timerRef.current = null
    }
  }, [])

  // 卸载清理：5 秒窗口里页面被关掉时，删除请求不能发出去。
  useEffect(() => clearTimer, [clearTimer])

  const requestDelete = useCallback((id: string) => {
    clearTimer()
    setPendingId(id)
    timerRef.current = window.setTimeout(() => {
      timerRef.current = null
      setPendingId(null)
      onDeleteRef.current(id)
    }, delayMs)
  }, [clearTimer, delayMs])

  const undo = useCallback(() => {
    clearTimer()
    setPendingId(null)
  }, [clearTimer])

  return { pendingId, requestDelete, undo }
}
