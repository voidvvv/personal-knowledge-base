import { useEffect, useState } from 'react'
import { SHELL_NARROW_MEDIA_QUERY } from './shell'

/**
 * 监听窗口是否窄于外壳断点（D73 / 02·19.4）。断点数值与查询串取自 shell.ts 的唯一常量，
 * 跨过断点时经 matchMedia 的 change 事件实时切换外壳形态，不刷新页面。
 * 返回 true = 窄屏形态（抽屉导航）。依赖 window.matchMedia（jsdom 的全局桩默认返回桌面形态，
 * 组件测试按需覆写，见 AppLayout.test.tsx）。
 */
export function useNarrowScreen(): boolean {
  const [isNarrow, setIsNarrow] = useState<boolean>(
    () => window.matchMedia(SHELL_NARROW_MEDIA_QUERY).matches,
  )

  useEffect(() => {
    const mediaQueryList = window.matchMedia(SHELL_NARROW_MEDIA_QUERY)
    const handleNarrowChange = (event: MediaQueryListEvent): void => {
      setIsNarrow(!event.matches)
    }
    mediaQueryList.addEventListener('change', handleNarrowChange)
    return () => {
      mediaQueryList.removeEventListener('change', handleNarrowChange)
    }
  }, [])

  return isNarrow
}