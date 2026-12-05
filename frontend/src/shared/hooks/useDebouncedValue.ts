import { useEffect, useState } from 'react'

/**
 * 输入防抖：值变化后延迟 delayMs 才对外生效，用于关键字搜索。
 */
export function useDebouncedValue<T>(value: T, delayMs: number): T {
  const [debounced, setDebounced] = useState(value)
  useEffect(() => {
    const timer = setTimeout(() => setDebounced(value), delayMs)
    return () => clearTimeout(timer)
  }, [value, delayMs])
  return debounced
}
