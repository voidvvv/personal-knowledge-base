import { useCallback, useSyncExternalStore } from 'react'

/**
 * 手机键盘占去的高度（像素），用于把底部固定输入条抬到键盘上沿（FR-N8 / 02·19.6）。
 *
 * 口径：`window.innerHeight - (visualViewport.height + visualViewport.offsetTop)`，
 * 负数归零。只监听 `visualViewport` 的 `resize`（键盘弹/收）与 `scroll`（页面被顶起时
 * offsetTop 变化），**不用 `window.resize`**——后者不感知手机键盘（02·19.6 明写）。
 * 不支持 visualViewport 的环境（含 jsdom 默认桩）恒为 0；桌面形态不启用（enabled=false）。
 */
function readKeyboardInset(): number {
  const viewport = window.visualViewport
  if (viewport === undefined || viewport === null) {
    return 0
  }
  return Math.max(0, Math.round(window.innerHeight - (viewport.height + viewport.offsetTop)))
}

function subscribeKeyboardInset(enabled: boolean, onChange: () => void): () => void {
  if (!enabled) {
    return () => undefined
  }
  const viewport = window.visualViewport
  if (viewport === undefined || viewport === null) {
    return () => undefined
  }
  viewport.addEventListener('resize', onChange)
  viewport.addEventListener('scroll', onChange)
  return () => {
    viewport.removeEventListener('resize', onChange)
    viewport.removeEventListener('scroll', onChange)
  }
}

export function useKeyboardInset(enabled: boolean): number {
  const subscribe = useCallback(
    (onChange: () => void) => subscribeKeyboardInset(enabled, onChange),
    [enabled],
  )
  const getSnapshot = useCallback(() => (enabled ? readKeyboardInset() : 0), [enabled])
  return useSyncExternalStore(subscribe, getSnapshot, () => 0)
}
