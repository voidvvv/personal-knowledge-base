import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { contrastRatio, compositeOver, mixColors, parseCssColor, type Rgb } from '@/test/contrast'
import { DESIGN_TOKENS, type ThemePalette } from './tokens'

/**
 * Design token single-source checks (16.13.9 step 1 acceptance):
 * 1) tokens.css dual blocks match tokens.ts dual constants, value by value;
 * 2) alias relationships and the two spec-marginal replacement colors hold;
 * 3) script-computed WCAG contrast: all body-level combos >= 4.5 in both palettes
 *    (16.13.8 table combos; rgba softs composited over card color first).
 */

/** palette field -> css var name (mirrors tokens.css exactly). */
const CSS_VAR_BY_FIELD: Record<keyof ThemePalette, string> = {
  bg: '--kb-color-bg',
  surface: '--kb-color-surface',
  sidebar: '--kb-color-sidebar',
  elevated: '--kb-color-elevated',
  border: '--kb-color-border',
  borderStrong: '--kb-color-border-strong',
  heading: '--kb-color-heading',
  text: '--kb-color-text',
  secondary: '--kb-color-text-secondary',
  faint: '--kb-color-text-faint',
  disabled: '--kb-color-text-disabled',
  primary: '--kb-color-primary',
  primaryHover: '--kb-color-primary-hover',
  primary2: '--kb-color-primary-2',
  primarySoft: '--kb-color-primary-soft',
  link: '--kb-color-link',
  onAccent: '--kb-color-on-accent',
  success: '--kb-color-success',
  successSoft: '--kb-color-success-soft',
  warning: '--kb-color-warning',
  warningSoft: '--kb-color-warning-soft',
  danger: '--kb-color-danger',
  dangerSoft: '--kb-color-danger-soft',
  hoverBg: '--kb-color-hover-bg',
  selectedBg: '--kb-color-selected-bg',
  shadowCard: '--kb-shadow-card',
  shadowPop: '--kb-shadow-pop',
}

/** Extract the --kb-* variable map of one selector block from tokens.css. */
function extractBlock(css: string, selector: string): Map<string, string> {
  const start = css.indexOf(selector)
  if (start === -1) {
    throw new Error(`tokens.css missing selector block: ${selector}`)
  }
  const end = css.indexOf('\n}', start)
  if (end === -1) {
    throw new Error(`tokens.css selector block not closed: ${selector}`)
  }
  const vars = new Map<string, string>()
  for (const m of css.slice(start, end).matchAll(/^ {2}(--kb-[a-z0-9-]+):\s*(.+);$/gm)) {
    vars.set(m[1], m[2].trim())
  }
  return vars
}

function loadCssBlocks(): { light: Map<string, string>; dark: Map<string, string> } {
  const css = readFileSync('src/styles/tokens.css', 'utf-8')
  return {
    light: extractBlock(css, ':root {'),
    dark: extractBlock(css, ':root[data-theme="dark"] {'),
  }
}

/** Contrast combos of one palette (16.13.8 rows; softs composited over card). */
function paletteCombos(p: ThemePalette): Array<{ name: string; ratio: number }> {
  const surface = parseCssColor(p.surface)
  const onSoft = (soft: string): Rgb => compositeOver(parseCssColor(soft), surface)
  const gradientMid = mixColors(parseCssColor(p.primary), parseCssColor(p.primary2))
  return [
    { name: 'text/bg', ratio: ratio(parseCssColor(p.text), parseCssColor(p.bg)) },
    { name: 'text/surface', ratio: ratio(parseCssColor(p.text), surface) },
    { name: 'heading/surface', ratio: ratio(parseCssColor(p.heading), surface) },
    { name: 'secondary/surface', ratio: ratio(parseCssColor(p.secondary), surface) },
    { name: 'secondary/bg', ratio: ratio(parseCssColor(p.secondary), parseCssColor(p.bg)) },
    { name: 'link/surface', ratio: ratio(parseCssColor(p.link), surface) },
    { name: 'link/primarySoft', ratio: ratio(parseCssColor(p.link), onSoft(p.primarySoft)) },
    { name: 'onAccent/primary', ratio: ratio(parseCssColor(p.onAccent), parseCssColor(p.primary)) },
    { name: 'onAccent/primaryHover', ratio: ratio(parseCssColor(p.onAccent), parseCssColor(p.primaryHover)) },
    { name: 'onAccent/primary2', ratio: ratio(parseCssColor(p.onAccent), parseCssColor(p.primary2)) },
    { name: 'onAccent/gradientMid', ratio: ratio(parseCssColor(p.onAccent), gradientMid) },
    { name: 'success/surface', ratio: ratio(parseCssColor(p.success), surface) },
    { name: 'success/successSoft', ratio: ratio(parseCssColor(p.success), onSoft(p.successSoft)) },
    { name: 'warning/surface', ratio: ratio(parseCssColor(p.warning), surface) },
    { name: 'warning/warningSoft', ratio: ratio(parseCssColor(p.warning), onSoft(p.warningSoft)) },
    { name: 'danger/surface', ratio: ratio(parseCssColor(p.danger), surface) },
    { name: 'danger/dangerSoft', ratio: ratio(parseCssColor(p.danger), onSoft(p.dangerSoft)) },
    { name: 'text/primarySoft', ratio: ratio(parseCssColor(p.text), onSoft(p.primarySoft)) },
  ]
}

function ratio(a: Rgb, b: Rgb): number {
  return contrastRatio(a, b)
}

describe('design tokens', () => {
  it('cssDualBlocks_matchTsConstants', () => {
    const { light, dark } = loadCssBlocks()
    for (const [field, cssName] of Object.entries(CSS_VAR_BY_FIELD)) {
      expect(light.get(cssName), `light ${cssName}`).toBe(
        DESIGN_TOKENS.light[field as keyof ThemePalette],
      )
      expect(dark.get(cssName), `dark ${cssName}`).toBe(
        DESIGN_TOKENS.dark[field as keyof ThemePalette],
      )
    }
  })

  it('sharedValues_matchRootBlock', () => {
    const { light } = loadCssBlocks()
    expect(light.get('--kb-radius-card')).toBe(DESIGN_TOKENS.shared.radiusCard)
    expect(light.get('--kb-radius-control')).toBe(DESIGN_TOKENS.shared.radiusControl)
    expect(light.get('--kb-radius-small')).toBe(DESIGN_TOKENS.shared.radiusSmall)
    expect(light.get('--kb-radius-pill')).toBe(DESIGN_TOKENS.shared.radiusPill)
    expect(light.get('--kb-space')).toBe(DESIGN_TOKENS.shared.space)
    expect(light.get('--kb-font-family')).toBe(DESIGN_TOKENS.shared.fontFamily)
    expect(light.get('--kb-shadow-glow')).toBe(DESIGN_TOKENS.shared.glowShadow)
  })

  it('radiusUpgradePerSpec', () => {
    // 16.13.4: control 10 / card 16 / small 6 / pill 999 (was 6/10 before this batch).
    expect(DESIGN_TOKENS.shared.radiusControl).toBe('10px')
    expect(DESIGN_TOKENS.shared.radiusCard).toBe('16px')
    expect(DESIGN_TOKENS.shared.radiusSmall).toBe('6px')
    expect(DESIGN_TOKENS.shared.radiusPill).toBe('999px')
  })

  it('colorSchemeDeclarationsPresent', () => {
    const css = readFileSync('src/styles/tokens.css', 'utf-8')
    expect(css).toContain('color-scheme: light;')
    expect(css).toContain('color-scheme: dark;')
  })

  it('aliasRelationships_hold', () => {
    expect(DESIGN_TOKENS.light.hoverBg).toBe(DESIGN_TOKENS.light.bg)
    expect(DESIGN_TOKENS.dark.hoverBg).toBe(DESIGN_TOKENS.dark.elevated)
    expect(DESIGN_TOKENS.light.selectedBg).toBe(DESIGN_TOKENS.light.primarySoft)
    expect(DESIGN_TOKENS.dark.selectedBg).toBe(DESIGN_TOKENS.dark.primarySoft)
  })

  it('marginalCombos_useSpecReplacementColors', () => {
    // 16.13.8 note: light warning 4.47 -> #a34a08 (5.28); dark primaryHover 4.33 -> #6a59f0 (4.88).
    expect(DESIGN_TOKENS.light.warning).toBe('#a34a08')
    expect(DESIGN_TOKENS.dark.primaryHover).toBe('#6a59f0')
  })
})

describe('contrast (16.13.8, script-computed)', () => {
  it('lightPalette_bodyCombos_meetAA', () => {
    const ratios = paletteCombos(DESIGN_TOKENS.light)
    for (const { name, ratio: value } of ratios) {
      expect(value, `light ${name}`).toBeGreaterThanOrEqual(4.5)
    }
  })

  it('darkPalette_bodyCombos_meetAA', () => {
    const ratios = paletteCombos(DESIGN_TOKENS.dark)
    for (const { name, ratio: value } of ratios) {
      expect(value, `dark ${name}`).toBeGreaterThanOrEqual(4.5)
    }
  })

  it('matchesSpecAnchorValues', () => {
    // Spec table anchors: text/surface 13.69 (light) / 11.94 (dark);
    // onAccent/gradient end 4.99 both. Guards that palette stays the firefly spec.
    const light = paletteCombos(DESIGN_TOKENS.light)
    const dark = paletteCombos(DESIGN_TOKENS.dark)
    const find = (rows: ReturnType<typeof paletteCombos>, name: string): number => {
      const row = rows.find((r) => r.name === name)
      if (!row) {
        throw new Error(`combo not found: ${name}`)
      }
      return row.ratio
    }
    expect(find(light, 'text/surface')).toBeCloseTo(13.69, 1)
    expect(find(dark, 'text/surface')).toBeCloseTo(11.94, 1)
    expect(find(light, 'onAccent/primary2')).toBeCloseTo(4.99, 1)
    expect(find(dark, 'onAccent/primary2')).toBeCloseTo(4.99, 1)
  })

  it('minimumContrast_isAtLeast4_5_report', () => {
    const all = [...paletteCombos(DESIGN_TOKENS.light), ...paletteCombos(DESIGN_TOKENS.dark)]
    const min = Math.min(...all.map((c) => c.ratio))
    expect(min).toBeGreaterThanOrEqual(4.5)
  })
})
