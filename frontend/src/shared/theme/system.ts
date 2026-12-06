/**
 * 操作系统深浅色偏好（16.13 实现方案）：跟随系统模式的唯一系统交互点。
 */
const DARK_SCHEME_QUERY = '(prefers-color-scheme: dark)'

/** 读当前系统是否深色。 */
export function systemPrefersDark(): boolean {
  return window.matchMedia(DARK_SCHEME_QUERY).matches
}

/**
 * 订阅系统深浅色变化（matchMedia change 事件）。返回退订函数；
 * 退订时移除监听（16.13：切出 system 时移除）。
 */
export function subscribeToSystemTheme(onChange: (systemDark: boolean) => void): () => void {
  const media = window.matchMedia(DARK_SCHEME_QUERY)
  const listener = (event: MediaQueryListEvent): void => {
    onChange(event.matches)
  }
  media.addEventListener('change', listener)
  return () => {
    media.removeEventListener('change', listener)
  }
}
