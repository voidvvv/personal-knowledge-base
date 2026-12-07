import { useEffect, useRef } from 'react'
import type { RefObject } from 'react'

/**
 * 聊天自动滚动（任务 6 口径）：
 * - 内容不高过可视区时不滚动；
 * - 溢出且用户停在底部（离底小于阈值）时跟随新内容滚到底部；
 * - 用户往上翻过（离底达到或超过阈值）后停止跟随，不抢滚动；
 * - 用户翻回底部附近恢复跟随。
 */
const BOTTOM_PIN_THRESHOLD_PX = 48

/** 跟随内容变化滚动；contentKey 是内容签名，内容增长即变化（如 条数-长度 拼接）。 */
export function useChatAutoScroll(contentKey: string): { containerRef: RefObject<HTMLDivElement | null> } {
  const containerRef = useRef<HTMLDivElement>(null)
  const pinnedRef = useRef(true)

  useEffect(() => {
    const el = containerRef.current
    if (el === null) {
      return
    }
    const onScroll = () => {
      const distance = el.scrollHeight - el.scrollTop - el.clientHeight
      pinnedRef.current = distance < BOTTOM_PIN_THRESHOLD_PX
    }
    el.addEventListener('scroll', onScroll, { passive: true })
    return () => el.removeEventListener('scroll', onScroll)
  }, [])

  useEffect(() => {
    const el = containerRef.current
    if (el === null || !pinnedRef.current) {
      return
    }
    if (el.scrollHeight <= el.clientHeight) {
      return
    }
    el.scrollTop = el.scrollHeight
  }, [contentKey])

  return { containerRef }
}
