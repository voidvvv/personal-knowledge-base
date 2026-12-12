/**
 * Design tokens, TS-side single source (firefly spec, 02 16.13.2-16.13.4).
 * Dual palettes share one set of field names; tokens.css mirrors them under
 * :root and :root[data-theme="dark"] (checked by tokens.test.ts).
 */

/** One theme's palette: colors + theme-dependent shadows (16.13.2 / 16.13.4). */
export interface ThemePalette {
  readonly bg: string
  readonly surface: string
  readonly sidebar: string
  readonly elevated: string
  readonly border: string
  readonly borderStrong: string
  readonly heading: string
  readonly text: string
  readonly secondary: string
  readonly faint: string
  readonly disabled: string
  readonly primary: string
  readonly primaryHover: string
  readonly primary2: string
  readonly primarySoft: string
  readonly link: string
  readonly onAccent: string
  readonly success: string
  readonly successSoft: string
  readonly warning: string
  readonly warningSoft: string
  readonly danger: string
  readonly dangerSoft: string
  readonly hoverBg: string
  readonly selectedBg: string
  readonly shadowCard: string
  readonly shadowPop: string
}

/** Theme-independent tokens (16.13.3 / 16.13.4): radius, spacing, font, glow. */
export interface SharedTokens {
  readonly radiusCard: string
  readonly radiusControl: string
  readonly radiusSmall: string
  readonly radiusPill: string
  readonly space: string
  readonly fontFamily: string
  readonly glowShadow: string
}

/** Light palette (16.13.2 bright column; warning uses the spec replacement #a34a08). */
export const LIGHT_PALETTE: ThemePalette = {
  bg: '#fafaf7',
  surface: '#ffffff',
  sidebar: '#f0f1eb',
  elevated: '#ffffff',
  border: '#e1e4dc',
  borderStrong: '#c6cdc4',
  heading: '#182e28',
  text: '#273a34',
  secondary: '#586b64',
  faint: '#64746e',
  disabled: '#a7b1ab',
  primary: '#166555',
  primaryHover: '#114d41',
  primary2: '#17594b',
  primarySoft: '#e0efe8',
  link: '#126050',
  onAccent: '#ffffff',
  success: '#0f7b4f',
  successSoft: '#e2f5eb',
  warning: '#a34a08',
  warningSoft: '#fdf0dd',
  danger: '#c22f45',
  dangerSoft: '#fde8ec',
  hoverBg: '#fafaf7',
  selectedBg: '#e0efe8',
  shadowCard: '0 2px 10px rgba(20,51,42,.07)',
  shadowPop: '0 4px 14px rgba(20,51,42,.14)',
}

/** Dark palette (16.13.2 dark column; primaryHover uses the spec replacement #217062). */
export const DARK_PALETTE: ThemePalette = {
  bg: '#101918',
  surface: '#182422',
  sidebar: '#13201e',
  elevated: '#1e302d',
  border: '#30413c',
  borderStrong: '#475e55',
  heading: '#eff6ef',
  text: '#dbeae4',
  secondary: '#b0c2bb',
  faint: '#99b2a8',
  disabled: '#586b64',
  primary: '#226e60',
  primaryHover: '#217062',
  primary2: '#17594b',
  primarySoft: 'rgba(85,196,155,.16)',
  link: '#85ddbe',
  onAccent: '#ffffff',
  success: '#4cc38a',
  successSoft: 'rgba(76,195,138,.14)',
  warning: '#e5a56b',
  warningSoft: 'rgba(229,165,107,.14)',
  danger: '#f88080',
  dangerSoft: 'rgba(248,128,128,.13)',
  hoverBg: '#1e302d',
  selectedBg: 'rgba(85,196,155,.16)',
  shadowCard: '0 2px 10px rgba(0,0,0,.30)',
  shadowPop: '0 4px 14px rgba(0,0,0,.40)',
}

/** Shared tokens (16.13.3/16.13.4): font stack per spec, radius ladder, 8px grid, glow. */
export const SHARED_TOKENS: SharedTokens = {
  radiusCard: '16px',
  radiusControl: '10px',
  radiusSmall: '6px',
  radiusPill: '999px',
  space: '8px',
  fontFamily:
    '"Inter Variable", "PingFang SC", "Microsoft YaHei UI", "Microsoft YaHei", "Noto Sans SC", system-ui, sans-serif',
  glowShadow: '0 3px 10px rgba(20,80,60,.3)',
}

/** Both palettes keyed by resolved theme (16.13.2). */
export const DESIGN_TOKENS = {
  light: LIGHT_PALETTE,
  dark: DARK_PALETTE,
  shared: SHARED_TOKENS,
} as const

/** Palette lookup by resolved theme name. */
export function paletteOf(resolved: 'light' | 'dark'): ThemePalette {
  return resolved === 'dark' ? DESIGN_TOKENS.dark : DESIGN_TOKENS.light
}
