/**
 * 设计变量（9.6 起点值）的 TS 侧单一来源，与 tokens.css 保持一致
 * （由 tokens.test.ts 核对）。
 */
export const DESIGN_TOKENS = {
  colorPrimary: '#4f46e5',
  colorBgLayout: '#f7f8fa',
  colorBgSidebar: '#ffffff',
  colorDivider: '#edeff2',
  colorText: '#1f2329',
  colorTextSecondary: '#646a73',
  borderRadiusCard: '10px',
  borderRadiusControl: '6px',
  fontFamily: '"Inter Variable", "PingFang SC", "Microsoft YaHei", "Noto Sans SC", system-ui, sans-serif',
} as const
