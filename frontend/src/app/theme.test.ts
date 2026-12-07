import { theme as antdThemeAlgorithm } from 'antd'
import { describe, expect, it } from 'vitest'
import { buildAntdTheme } from './theme'
import { DESIGN_TOKENS } from '@/styles/tokens'

/**
 * 主题配置与设计变量一致（16.13.9 步骤 1 验收：两处关键色值一致），
 * 算法随明暗切换（16.13 实现方案）。
 */
describe('antd theme config', () => {
  it('lightAndDark_useTheirPalettes', () => {
    const light = buildAntdTheme('light')
    const dark = buildAntdTheme('dark')
    expect(light.token?.colorPrimary).toBe(DESIGN_TOKENS.light.primary)
    expect(dark.token?.colorPrimary).toBe(DESIGN_TOKENS.dark.primary)
    expect(light.token?.colorBgLayout).toBe(DESIGN_TOKENS.light.bg)
    expect(dark.token?.colorBgLayout).toBe(DESIGN_TOKENS.dark.bg)
    expect(light.token?.colorBgContainer).toBe(DESIGN_TOKENS.light.surface)
    expect(dark.token?.colorBgContainer).toBe(DESIGN_TOKENS.dark.surface)
    expect(light.token?.colorText).toBe(DESIGN_TOKENS.light.text)
    expect(dark.token?.colorText).toBe(DESIGN_TOKENS.dark.text)
    // M5A review A1: colorTextTertiary must follow the spec secondary text color
    // (antd colorTextDescription alias reads it; Statistic titles need >= 4.5:1).
    expect(light.token?.colorTextTertiary).toBe(DESIGN_TOKENS.light.secondary)
    expect(dark.token?.colorTextTertiary).toBe(DESIGN_TOKENS.dark.secondary)
    expect(light.token?.colorBorder).toBe(DESIGN_TOKENS.light.borderStrong)
    expect(dark.token?.colorBorder).toBe(DESIGN_TOKENS.dark.borderStrong)
  })

  it('algorithm_switchesWithResolvedTheme', () => {
    expect(buildAntdTheme('dark').algorithm).toBe(antdThemeAlgorithm.darkAlgorithm)
    expect(buildAntdTheme('light').algorithm).toBe(antdThemeAlgorithm.defaultAlgorithm)
  })

  it('radiusPerSpec', () => {
    // 16.13.4: control 10 / small 6 / card & overlay 16.
    for (const resolved of ['light', 'dark'] as const) {
      const config = buildAntdTheme(resolved)
      expect(config.token?.borderRadius).toBe(10)
      expect(config.token?.borderRadiusSM).toBe(6)
      expect(config.token?.borderRadiusLG).toBe(16)
    }
  })

  it('shadowsPerPalette', () => {
    expect(buildAntdTheme('light').token?.boxShadow).toBe(DESIGN_TOKENS.light.shadowPop)
    expect(buildAntdTheme('dark').token?.boxShadow).toBe(DESIGN_TOKENS.dark.shadowPop)
    expect(buildAntdTheme('light').token?.boxShadowTertiary).toBe(DESIGN_TOKENS.light.shadowCard)
    expect(buildAntdTheme('dark').token?.boxShadowTertiary).toBe(DESIGN_TOKENS.dark.shadowCard)
  })

  it('menuTokensPerSpec', () => {
    // 16.13.6: menu container = sidebar bg; selected = surface + link color; no active bar.
    for (const resolved of ['light', 'dark'] as const) {
      const menu = buildAntdTheme(resolved).components?.Menu
      const palette = resolved === 'dark' ? DESIGN_TOKENS.dark : DESIGN_TOKENS.light
      expect(menu?.itemBg).toBe(palette.sidebar)
      expect(menu?.itemSelectedBg).toBe(palette.surface)
      expect(menu?.itemSelectedColor).toBe(palette.link)
      expect(menu?.activeBarWidth).toBe(0)
    }
  })

  it('fontFamilyFromSharedTokens', () => {
    expect(buildAntdTheme('light').token?.fontFamily).toBe(DESIGN_TOKENS.shared.fontFamily)
    expect(buildAntdTheme('dark').token?.fontFamily).toBe(DESIGN_TOKENS.shared.fontFamily)
  })
})

describe('buildAntdTheme M5B additions (16.13.6)', () => {
  it('tableTokensPerSpec', () => {
    // 表头无底色、表头文字次要色、行悬停 = 主色浅底（16.13.6 表格行）。
    for (const resolved of ['light', 'dark'] as const) {
      const table = buildAntdTheme(resolved).components?.Table
      const palette = resolved === 'dark' ? DESIGN_TOKENS.dark : DESIGN_TOKENS.light
      expect(table?.headerBg).toBe('transparent')
      expect(table?.headerColor).toBe(palette.secondary)
      expect(table?.headerSplitColor).toBe('transparent')
      expect(table?.rowHoverBg).toBe(palette.primarySoft)
    }
  })

  it('primarySoftExposedAsColorPrimaryBg', () => {
    // 16.13.2 主色浅底 → colorPrimaryBg（多选标签、悬停行等选底色由令牌统一供值）。
    for (const resolved of ['light', 'dark'] as const) {
      const config = buildAntdTheme(resolved)
      const palette = resolved === 'dark' ? DESIGN_TOKENS.dark : DESIGN_TOKENS.light
      expect(config.token?.colorPrimaryBg).toBe(palette.primarySoft)
    }
  })
})

describe('buildAntdTheme M5B 评审裁决（2026-12-07 第二批）', () => {
  it('inputControls_pillRadius_ruling1', () => {
    // 裁决 1：输入框/搜索框/下拉选择改胶囊 999（效果图口径，16.13.4 已同步修订）。
    // 按钮/标签/分页等其余控件维持全局 borderRadius 10 + 既有胶囊 CSS。
    for (const resolved of ['light', 'dark'] as const) {
      const components = buildAntdTheme(resolved).components
      expect(components?.Input?.borderRadius).toBe(999)
      expect(components?.Select?.borderRadius).toBe(999)
      expect(buildAntdTheme(resolved).token?.borderRadius).toBe(10)
    }
  })

  it('cardHeader_14pxBold_perMockup', () => {
    // 复核批次（2026-12-07）小项 1：默认卡头统一 14px/700（效果图 .card-title 口径）。
    // 字号走 antd 6 Card 组件令牌 headerFontSize（原默认 fontSizeLG=16）；
    // 字重 antd 6 无 Card 级字重令牌，卡头读全局 fontWeightStrong，
    // 组件级覆盖（components.Card.fontWeightStrong）不波及其余组件。
    for (const resolved of ['light', 'dark'] as const) {
      const card = buildAntdTheme(resolved).components?.Card
      expect(card?.headerFontSize).toBe(14)
      expect(card?.fontWeightStrong).toBe(700)
    }
  })
})
