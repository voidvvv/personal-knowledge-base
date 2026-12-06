/**
 * 主题机制（16.13 实现方案）：类型与纯逻辑。
 * 三态模式（明亮/黑暗/跟随系统）；跟随系统时由系统偏好解析出明暗。
 * 存储与系统偏好读写见 storage.ts / system.ts；防闪烁脚本（index.html）与此处逻辑同构。
 */

/** 用户选择的主题模式：明亮 / 黑暗 / 跟随系统。 */
export type ThemeMode = 'light' | 'dark' | 'system'

/** 实际生效的主题：明或暗。 */
export type ResolvedTheme = 'light' | 'dark'

/** localStorage 键（16.13 实现方案表）。 */
export const THEME_STORAGE_KEY = 'kb.theme'

/** 全部合法模式值（边界校验与防闪烁脚本共用此口径）。 */
export const THEME_MODES: readonly ThemeMode[] = ['light', 'dark', 'system']

/**
 * 解析外部存储的主题值：非字符串或不在三种模式内一律返回 null（边界校验，
 * 调用方决定回退值）。localStorage 可能被旧版本或手工写入污染，不能直接信任。
 */
export function parseStoredThemeMode(value: unknown): ThemeMode | null {
  if (typeof value !== 'string') {
    return null
  }
  return THEME_MODES.includes(value as ThemeMode) ? (value as ThemeMode) : null
}

/** 把模式与系统偏好解析成实际生效的主题。 */
export function resolveTheme(mode: ThemeMode, systemDark: boolean): ResolvedTheme {
  if (mode === 'light') {
    return 'light'
  }
  if (mode === 'dark') {
    return 'dark'
  }
  return systemDark ? 'dark' : 'light'
}
