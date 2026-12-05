import type { ThemeConfig } from 'antd'
import { DESIGN_TOKENS } from '@/styles/tokens'

/**
 * antd 6 主题令牌引用设计变量（9.6）：同一组值驱动 CSS 变量与 antd。
 */
export const antdTheme: ThemeConfig = {
  token: {
    colorPrimary: DESIGN_TOKENS.colorPrimary,
    colorBgLayout: DESIGN_TOKENS.colorBgLayout,
    colorText: DESIGN_TOKENS.colorText,
    colorTextSecondary: DESIGN_TOKENS.colorTextSecondary,
    borderRadius: 6,
    fontFamily: DESIGN_TOKENS.fontFamily,
  },
  components: {
    Card: { borderRadiusLG: 10 },
    Modal: { borderRadiusLG: 10 },
    Popover: { borderRadiusLG: 10 },
  },
}
