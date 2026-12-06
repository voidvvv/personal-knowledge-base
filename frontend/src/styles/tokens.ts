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
  bg: '#f4f4fb',
  surface: '#ffffff',
  sidebar: '#eef0fa',
  elevated: '#ffffff',
  border: '#e4e6f5',
  borderStrong: '#cdd0e8',
  heading: '#191627',
  text: '#2e2b3f',
  secondary: '#64617a',
  faint: '#8f8ca8',
  disabled: '#b6b3c9',
  primary: '#5b48e8',
  primaryHover: '#4c3ad1',
  primary2: '#7c4ef0',
  primarySoft: '#ebe8fd',
  link: '#5843d6',
  onAccent: '#ffffff',
  success: '#0f7b4f',
  successSoft: '#e2f5eb',
  warning: '#a34a08',
  warningSoft: '#fdf0dd',
  danger: '#c22f45',
  dangerSoft: '#fde8ec',
  hoverBg: '#f4f4fb',
  selectedBg: '#ebe8fd',
  shadowCard: '0 2px 10px rgba(80,70,180,.07)',
  shadowPop: '0 4px 14px rgba(80,70,180,.14)',
}

/** Dark palette (16.13.2 dark column; primaryHover uses the spec replacement #6a59f0). */
export const DARK_PALETTE: ThemePalette = {
  bg: '#131118',
  surface: '#1a1725',
  sidebar: '#171427',
  elevated: '#211d31',
  border: '#2a2740',
  borderStrong: '#3a3554',
  heading: '#f0eef8',
  text: '#d6d2e8',
  secondary: '#9c98b8',
  faint: '#8a86a4',
  disabled: '#565269',
  primary: '#6553e8',
  primaryHover: '#6a59f0',
  primary2: '#7c4ef0',
  primarySoft: 'rgba(124,108,255,.16)',
  link: '#b3a7ff',
  onAccent: '#ffffff',
  success: '#4cc38a',
  successSoft: 'rgba(76,195,138,.14)',
  warning: '#e5a56b',
  warningSoft: 'rgba(229,165,107,.14)',
  danger: '#f88080',
  dangerSoft: 'rgba(248,128,128,.13)',
  hoverBg: '#211d31',
  selectedBg: 'rgba(124,108,255,.16)',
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
  glowShadow: '0 3px 10px rgba(91,72,232,.3)',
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
