import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * M5B 评审修改批次的 CSS 结构锁：纯样式规则没有组件 DOM 可断言（分页当前页渐变、
 * 头像方块、胶囊输入控件等），用「global.css 必须包含关键规则」的文本锁补位——
 * 规则被误删时此用例红。组件结构已由各组件测试锁定，这里只锁样式规则存在性。
 */
describe('评审修改批次 CSS 结构锁（global.css）', () => {
  const css = readFileSync(join(process.cwd(), 'src', 'styles', 'global.css'), 'utf-8')

  const mustContain: Array<{ why: string; snippet: string }> = [
    { why: 'S5 分页当前页渐变底白字', snippet: '.ant-pagination .ant-pagination-item-active' },
    { why: 'S5 当前页白字', snippet: '.ant-pagination .ant-pagination-item-active a' },
    { why: 'S3 页面标题 20px/700', snippet: '.kb-page-title' },
    { why: '裁决 2 页面说明行', snippet: '.kb-page-desc' },
    { why: 'S1 输入条 hint 行', snippet: '.kb-chat-input-hint' },
    { why: 'S2 清空会话小按钮', snippet: '.kb-chat-side-clear' },
    { why: '裁决 2 助手头像', snippet: '.kb-msg-avatar' },
    { why: 'M2 常用入口卡标题副文案堆叠', snippet: '.kb-quick-main' },
    { why: 'M1 工具 chip 令牌胶囊', snippet: '.kb-tool-chip' },
    { why: '裁决 2 工作区分组标签', snippet: '.kb-side-nav-label' },
    { why: '裁决 2 侧栏版本脚注', snippet: '.kb-side-foot' },
    { why: 'N1 最近上传行内边距对齐效果图', snippet: 'padding: 12px 20px' },
    // 里程碑七（FR-N8 / 02·19.6）：手机对话页的固定输入、安全区、visualViewport 键盘偏移与底部面板。
    { why: 'M7 窄屏对话布局', snippet: '.kb-chat-layout-narrow' },
    { why: 'M7 底部输入条 fixed 贴底', snippet: '.kb-chat-input-zone-mobile' },
    { why: 'M7 固定输入条 position:fixed', snippet: 'position: fixed' },
    { why: 'M7 底部横条安全区', snippet: 'env(safe-area-inset-bottom' },
    { why: 'M7 visualViewport 键盘偏移', snippet: 'var(--kb-keyboard-inset' },
    { why: 'M7 底部选库面板', snippet: '.kb-chat-category-drawer' },
    { why: 'M7 窄屏消息气泡宽度', snippet: 'max-width: min(640px, 84vw)' },
  ]

  it('keepsReviewBatchCssRules', () => {
    const missing = mustContain
      .filter((rule) => !css.includes(rule.snippet))
      .map((rule) => rule.why)
    expect(missing).toEqual([])
  })
})
