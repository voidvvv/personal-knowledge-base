import { theme as antdThemeAlgorithm } from 'antd'
import type { ThemeConfig } from 'antd'
import { DESIGN_TOKENS, paletteOf } from '@/styles/tokens'
import type { ResolvedTheme } from '@/shared/theme/types'

/** 胶囊圆角数值（16.13.4 胶囊 999px 的 antd 令牌形态）。 */
const PILL_RADIUS = 999

/**
 * antd 6 主题配置（16.13.2 / 16.13.4 / 16.13.6）：算法按明暗切换（组件基调），
 * token 按 16.13.2 映射设计变量，组件级按 16.13.6 对应表。
 * 防复发（16.13 四条之 1/3）：只改 algorithm 与 token，不引入新的 antd/cssinjs
 * 依赖路径；切换经 ConfigProvider 的 theme props 更新，不卸载重挂载。
 */
export function buildAntdTheme(resolved: ResolvedTheme): ThemeConfig {
  const palette = paletteOf(resolved)
  return {
    algorithm: resolved === 'dark' ? antdThemeAlgorithm.darkAlgorithm : antdThemeAlgorithm.defaultAlgorithm,
    token: {
      // 16.13.2 色板 → antd 令牌（算法负责派生色，此处覆盖品牌与语义基准值）。
      colorPrimary: palette.primary,
      colorPrimaryHover: palette.primaryHover,
      colorPrimaryBg: palette.primarySoft,
      colorLink: palette.link,
      colorBgLayout: palette.bg,
      colorBgContainer: palette.surface,
      colorBgElevated: palette.elevated,
      colorBorderSecondary: palette.border,
      colorBorder: palette.borderStrong,
      colorTextHeading: palette.heading,
      colorText: palette.text,
      colorTextSecondary: palette.secondary,
      // M5A 评审 A1：antd 的 colorTextDescription 别名读 colorTextTertiary（Statistic
      // 标题等描述级文字），不映射会拿 antd 默认 rgba(0,0,0,.45)，明亮下 3.35:1 低于 AA。
      colorTextTertiary: palette.secondary,
      colorTextQuaternary: palette.faint,
      colorTextDisabled: palette.disabled,
      fontFamily: DESIGN_TOKENS.shared.fontFamily,
      // 16.13.4 圆角阶：控件 10 / 卡片弹层 16 / 小元件 6。
      borderRadius: 10,
      borderRadiusSM: 6,
      borderRadiusLG: 16,
      // 16.13.4 阴影阶：悬浮层 pop / 卡片 tertiary（Card 读该别名令牌）。
      boxShadow: palette.shadowPop,
      boxShadowTertiary: palette.shadowCard,
    },
    components: {
      // 16.13.6 侧边栏菜单：容器底 = 侧边栏色，选中 = 容器底 + 链接色，无活动条。
      Menu: {
        itemBg: palette.sidebar,
        itemColor: palette.text,
        itemHoverBg: palette.surface,
        itemActiveBg: palette.surface,
        itemSelectedBg: palette.surface,
        itemSelectedColor: palette.link,
        activeBarWidth: 0,
      },
      // 16.13.6 表格：无表头底色、表头文字次要色、行分隔弱边框、悬停行 = 主色浅底。
      Table: {
        headerBg: 'transparent',
        headerColor: palette.secondary,
        headerSplitColor: 'transparent',
        rowHoverBg: palette.primarySoft,
      },
      // 裁决 1（2026-12-07）：输入控件（输入框/搜索框/下拉选择）改胶囊 999——效果图口径，
      // 规格文档 16.13.4 的「控件 10px」已同步修订为「输入控件胶囊」。
      Input: {
        borderRadius: PILL_RADIUS,
      },
      Select: {
        borderRadius: PILL_RADIUS,
      },
      // 复核批次（2026-12-07）小项 1：默认卡头统一效果图口径 14px/700（review-m5b N2 / 29.9#7
      // 的收口）。字号走 Card 组件令牌 headerFontSize；字重 antd 6 无 Card 级令牌（卡头读全局
      // fontWeightStrong），组件级覆盖不波及其余组件（Modal/按钮等不受影响）。
      Card: {
        headerFontSize: 14,
        fontWeightStrong: 700,
      },
    },
  }
}
