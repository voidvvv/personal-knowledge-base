import { useEffect, useRef, useState } from 'react'
import type { RefObject } from 'react'

/**
 * 量一个元素的实际高度（窄屏把输入条改成 position:fixed 后，消息区要留出它的位置）。
 * enabled=false 时不量；ResizeObserver 不可用（含 jsdom 桩）时只量挂载/启用时的一次，
 * 输入框自动长高由 AutoSize 触发容器尺寸变化，浏览器里由 ResizeObserver 跟踪。
 */
export function useElementHeight<T extends HTMLElement>(enabled: boolean): {
  ref: RefObject<T | null>
  height: number
} {
  const ref = useRef<T>(null)
  const [height, setHeight] = useState(0)

  useEffect(() => {
    const element = ref.current
    if (!enabled || element === null) {
      setHeight(0)
      return
    }
    const measure = (): void => {
      setHeight(Math.ceil(element.getBoundingClientRect().height))
    }
    measure()
    if (typeof ResizeObserver === 'undefined') {
      return
    }
    const observer = new ResizeObserver(measure)
    observer.observe(element)
    return () => {
      observer.disconnect()
    }
  }, [enabled])

  return { ref, height }
}
